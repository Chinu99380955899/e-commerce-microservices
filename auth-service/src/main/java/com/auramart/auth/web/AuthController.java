package com.auramart.auth.web;

import com.auramart.auth.dto.AuthResponse;
import com.auramart.auth.dto.LoginRequest;
import com.auramart.auth.dto.RegisterRequest;
import com.auramart.auth.dto.UserResponse;
import com.auramart.auth.service.AuthService;
import com.auramart.auth.service.AuthService.SignedIn;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Steps 5.2 and 5.4: /api/v1/auth. HTTP only; the rules live in AuthService. */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String BEARER = "Bearer ";

    private final AuthService auth;
    private final RefreshCookies cookies;
    private final JwtDecoder jwtDecoder;
    private final Clock clock;

    /** Creates a shopper account and signs it in: 201, access token in the body, refresh token in a cookie. */
    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        return signedIn(HttpStatus.CREATED, auth.register(request));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        return signedIn(HttpStatus.OK, auth.login(request));
    }

    /** Uses the refresh cookie (no body): a new access token, and a new refresh cookie replacing the old one. */
    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @CookieValue(name = RefreshCookies.NAME, required = false) String refreshToken) {
        return signedIn(HttpStatus.OK, auth.refresh(refreshToken));
    }

    /**
     * Ends the sign-in. Always 204, even without a cookie or with an expired access token, so a client can
     * always clean up. A valid access token sent along is blocklisted until it expires.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = RefreshCookies.NAME, required = false) String refreshToken,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        auth.logout(refreshToken, decodeQuietly(authorization));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear().toString()).build();
    }

    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        return auth.me(UUID.fromString(jwt.getSubject()));
    }

    private ResponseEntity<AuthResponse> signedIn(HttpStatus status, SignedIn signedIn) {
        long expiresIn = Duration.between(clock.instant(), signedIn.access().expiresAt()).toSeconds();
        AuthResponse body = new AuthResponse(signedIn.access().value(), "Bearer", expiresIn,
                UserResponse.from(signedIn.user()));
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, cookies.issue(signedIn.refresh()).toString())
                .body(body);
    }

    /** The access token, if one was sent and it is still valid; otherwise null (nothing to blocklist). */
    private Jwt decodeQuietly(String authorization) {
        if (authorization == null || !authorization.startsWith(BEARER)) {
            return null;
        }
        try {
            return jwtDecoder.decode(authorization.substring(BEARER.length()));
        } catch (JwtException ex) {
            return null;
        }
    }
}
