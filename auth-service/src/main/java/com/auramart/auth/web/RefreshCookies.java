package com.auramart.auth.web;

import com.auramart.auth.config.AuthProperties;
import com.auramart.auth.service.RefreshTokenService.IssuedRefreshToken;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The refresh token's cookie.
 *
 * <ul>
 *   <li>HttpOnly: page scripts cannot read it, so an XSS bug cannot steal a long-lived sign-in.</li>
 *   <li>SameSite=Strict: the browser never sends it with a request started by another site (CSRF).</li>
 *   <li>Path=/api/v1/auth: it goes only to refresh and logout, not with every API call.</li>
 *   <li>Secure: HTTPS only, everywhere except local http (auth.cookie.secure).</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class RefreshCookies {

    public static final String NAME = "auramart_refresh";
    static final String PATH = "/api/v1/auth";

    private final AuthProperties props;
    private final Clock clock;

    ResponseCookie issue(IssuedRefreshToken token) {
        return base(token.value()).maxAge(Duration.between(clock.instant(), token.expiresAt())).build();
    }

    /** Max-Age=0 tells the browser to delete the cookie. */
    ResponseCookie clear() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(props.cookie().secure())
                .sameSite("Strict")
                .path(PATH);
    }
}
