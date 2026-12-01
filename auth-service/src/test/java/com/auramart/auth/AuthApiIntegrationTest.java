package com.auramart.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auramart.auth.web.RefreshCookies;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockCookie;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Phase 5 auth flows over real HTTP, MySQL and Redis (Testcontainers). */
@SpringBootTest(properties = {
        "spring.datasource.password=unused-by-testcontainers",
        "auth.bootstrap-admin.email=admin@auramart.test",
        "auth.bootstrap-admin.password=Admin-Password-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthApiIntegrationTest {

    private static final String AUTH = "/api/v1/auth";
    private static final String PROBLEMS = "https://auramart.dev/problems/";
    private static final String PASSWORD = "Password-123";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Test
    void registerSignsTheShopperInAndMeReturnsTheAccount() throws Exception {
        String email = uniqueEmail();
        MvcResult result = mvc.perform(post(AUTH + "/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody(email.toUpperCase(), PASSWORD, "Asha Verma")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.roles").value(containsInAnyOrder("shopper")))
                .andReturn();

        int expiresIn = JsonPath.read(result.getResponse().getContentAsString(), "$.expiresIn");
        assertThat(expiresIn).isBetween(890, 900);   // 15 minutes

        MockCookie cookie = (MockCookie) result.getResponse().getCookie(RefreshCookies.NAME);
        assertThat(cookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
        assertThat(cookie.getPath()).isEqualTo("/api/v1/auth");
        assertThat(cookie.getMaxAge()).isBetween(7 * 24 * 3600 - 60, 7 * 24 * 3600);

        mvc.perform(get(AUTH + "/me").header(HttpHeaders.AUTHORIZATION, bearer(accessToken(result))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.displayName").value("Asha Verma"));
    }

    @Test
    void passwordsAreStoredOnlyAsBcryptHashes() throws Exception {
        String email = uniqueEmail();
        register(email);

        String stored = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertThat(stored).startsWith("{bcrypt}$2").doesNotContain(PASSWORD);
    }

    @Test
    void anEmailCanHaveOnlyOneAccountWhateverItsCase() throws Exception {
        String email = uniqueEmail();
        register(email);

        mvc.perform(post(AUTH + "/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody(" " + email.toUpperCase() + " ", PASSWORD, "Twin")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(PROBLEMS + "email-taken"));
    }

    @Test
    void anInvalidSignUpIsAValidationError() throws Exception {
        mvc.perform(post(AUTH + "/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody("not-an-email", "short", "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(PROBLEMS + "validation-error"))
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.password").exists())
                .andExpect(jsonPath("$.errors.displayName").exists());
    }

    @Test
    void aWrongPasswordAndAnUnknownEmailGetTheSameAnswer() throws Exception {
        String email = uniqueEmail();
        register(email);

        String wrongPassword = mvc.perform(post(AUTH + "/login").contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(email, "Wrong-Password-1")))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        String unknownEmail = mvc.perform(post(AUTH + "/login").contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(uniqueEmail(), "Wrong-Password-1")))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<String>read(wrongPassword, "$.type")).isEqualTo(PROBLEMS + "invalid-credentials");
        assertThat(JsonPath.<String>read(unknownEmail, "$.type")).isEqualTo(JsonPath.read(wrongPassword, "$.type"));
        assertThat(JsonPath.<String>read(unknownEmail, "$.detail")).isEqualTo(JsonPath.read(wrongPassword, "$.detail"));
    }

    @Test
    void refreshRotatesTheTokenAndReusingAnOldOneEndsTheWholeSignIn() throws Exception {
        String email = uniqueEmail();
        register(email);
        Cookie first = refreshCookie(login(email));

        MvcResult refreshed = mvc.perform(post(AUTH + "/refresh").cookie(first))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").exists())
                .andReturn();
        Cookie second = refreshCookie(refreshed);
        assertThat(second.getValue()).isNotEqualTo(first.getValue());

        // The first token again: someone has a copy. The whole sign-in is ended...
        mvc.perform(post(AUTH + "/refresh").cookie(first))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value(PROBLEMS + "refresh-token-reused"));
        // ...so even the newest token no longer works.
        mvc.perform(post(AUTH + "/refresh").cookie(second))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value(PROBLEMS + "invalid-refresh-token"));
    }

    @Test
    void logoutEndsBothTheRefreshTokenAndTheAccessToken() throws Exception {
        String email = uniqueEmail();
        register(email);
        MvcResult signedIn = login(email);
        String access = accessToken(signedIn);
        Cookie refresh = refreshCookie(signedIn);

        MvcResult loggedOut = mvc.perform(post(AUTH + "/logout").cookie(refresh)
                        .header(HttpHeaders.AUTHORIZATION, bearer(access)))
                .andExpect(status().isNoContent())
                .andReturn();
        assertThat(loggedOut.getResponse().getCookie(RefreshCookies.NAME).getMaxAge()).isZero();

        mvc.perform(post(AUTH + "/refresh").cookie(refresh)).andExpect(status().isUnauthorized());
        mvc.perform(get(AUTH + "/me").header(HttpHeaders.AUTHORIZATION, bearer(access)))
                .andExpect(status().isUnauthorized());

        String jti = SignedJWT.parse(access).getJWTClaimsSet().getJWTID();
        Long ttl = redis.getExpire("auth:revoked-jti:" + jti);
        assertThat(ttl).isBetween(1L, 900L);   // kept only until the token would have expired
    }

    @Test
    void withoutATokenTheAnswerIsAnUnauthenticatedProblem() throws Exception {
        mvc.perform(get(AUTH + "/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.type").value(PROBLEMS + "unauthenticated"));
    }

    @Test
    void anOldTokenLeftInTheClientDoesNotBlockSignIn() throws Exception {
        String email = uniqueEmail();
        register(email);

        mvc.perform(post(AUTH + "/login").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer an.expired.token")
                        .content(loginBody(email, PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void onlyAdminsMayListUsers() throws Exception {
        String email = uniqueEmail();
        String shopperToken = accessToken(register(email));
        mvc.perform(get(AUTH + "/users").header(HttpHeaders.AUTHORIZATION, bearer(shopperToken)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(PROBLEMS + "forbidden"));

        // The bootstrap admin, created on startup from auth.bootstrap-admin.*
        MvcResult admin = mvc.perform(post(AUTH + "/login").contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("admin@auramart.test", "Admin-Password-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.roles").value(containsInAnyOrder("admin", "shopper")))
                .andReturn();
        mvc.perform(get(AUTH + "/users").param("size", "100")
                        .header(HttpHeaders.AUTHORIZATION, bearer(accessToken(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].email").value(hasItem("admin@auramart.test")));
    }

    @Test
    void theJwksPublishesOnlyThePublicKeyThatSignsTheTokens() throws Exception {
        String token = accessToken(register(uniqueEmail()));
        String jwks = mvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        RSAKey published = JWKSet.parse(jwks).getKeys().getFirst().toRSAKey();
        SignedJWT jwt = SignedJWT.parse(token);
        assertThat(published.isPrivate()).isFalse();
        assertThat(jwt.getHeader().getKeyID()).isEqualTo(published.getKeyID());
        assertThat(jwt.verify(new RSASSAVerifier(published))).isTrue();
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly("auramart");
        assertThat(Set.copyOf(jwt.getJWTClaimsSet().getStringListClaim("roles"))).containsExactly("shopper");
    }

    private MvcResult register(String email) throws Exception {
        return mvc.perform(post(AUTH + "/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody(email, PASSWORD, "Test Shopper")))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private MvcResult login(String email) throws Exception {
        return mvc.perform(post(AUTH + "/login").contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(email, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn();
    }

    private static String accessToken(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    private static Cookie refreshCookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie(RefreshCookies.NAME);
        return new Cookie(cookie.getName(), cookie.getValue());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private static String registerBody(String email, String password, String displayName) {
        return """
                {"email":"%s","password":"%s","displayName":"%s"}""".formatted(email, password, displayName);
    }

    private static String loginBody(String email, String password) {
        return """
                {"email":"%s","password":"%s"}""".formatted(email, password);
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }
}
