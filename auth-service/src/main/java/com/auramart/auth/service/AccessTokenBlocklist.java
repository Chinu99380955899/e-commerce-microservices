package com.auramart.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Step 5.4: access tokens ended by a logout before they expire.
 *
 * A signed token cannot be "called back": it stays valid until its exp. So logout writes the token's
 * id (jti) to Redis, for exactly the time the token has left, and every check looks it up. The gateway
 * reads the same keys. The list stays tiny: entries vanish when the token would have expired anyway.
 *
 * If Redis is down, the check lets the token through (fails open): a logged-out token then works for
 * at most 15 more minutes, which is better than refusing every request.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccessTokenBlocklist {

    /** The gateway reads the same keys. */
    public static final String KEY_PREFIX = "auth:revoked-jti:";

    private final StringRedisTemplate redis;
    private final Clock clock;

    public void revoke(String jti, Instant expiresAt) {
        Duration left = Duration.between(clock.instant(), expiresAt);
        if (jti == null || left.isNegative() || left.isZero()) {
            return;
        }
        try {
            redis.opsForValue().set(KEY_PREFIX + jti, "1", left);
        } catch (RuntimeException ex) {
            log.warn("Could not record the logout of token {}; it stays valid until it expires: {}", jti, ex.getMessage());
        }
    }

    public boolean isRevoked(String jti) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(KEY_PREFIX + jti));
        } catch (RuntimeException ex) {
            log.warn("Could not check the logout list, letting token {} through: {}", jti, ex.getMessage());
            return false;
        }
    }

    /** Plugged into the JWT decoder, so a logged-out token is refused like an expired one. */
    public OAuth2TokenValidator<Jwt> validator() {
        return jwt -> jwt.getId() != null && isRevoked(jwt.getId())
                ? OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "This token was ended by a logout", null))
                : OAuth2TokenValidatorResult.success();
    }
}
