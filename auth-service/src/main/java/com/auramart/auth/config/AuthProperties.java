package com.auramart.auth.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings bound from auth.* in application.properties. */
@ConfigurationProperties(prefix = "auth")
public record AuthProperties(Jwt jwt, Cookie cookie, BootstrapAdmin bootstrapAdmin) {

    /**
     * @param issuer             the "iss" claim; the gateway checks it
     * @param audience           the "aud" claim: tokens are for AuraMart's APIs only
     * @param accessTokenTtl     how long an access token works (short: it cannot be called back)
     * @param refreshTokenTtl    how long a sign-in lasts without activity
     * @param privateKeyLocation PEM file (PKCS#8) with the RSA signing key; empty means a temporary key
     */
    public record Jwt(String issuer, String audience, Duration accessTokenTtl, Duration refreshTokenTtl,
            String privateKeyLocation) {
    }

    /** @param secure send the refresh cookie over HTTPS only (true everywhere except local http) */
    public record Cookie(boolean secure) {
    }

    /** The first admin account, created on startup when no admin exists. */
    public record BootstrapAdmin(String email, String password) {
    }
}
