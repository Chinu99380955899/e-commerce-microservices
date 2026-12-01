package com.auramart.auth.service;

import com.auramart.auth.config.AuthProperties;
import com.auramart.auth.domain.RefreshToken;
import com.auramart.auth.repository.RefreshTokenRepository;
import com.auramart.common.error.BusinessException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Step 5.4: refresh tokens with rotation and reuse detection.
 *
 * <ul>
 *   <li>A token is 32 random bytes; only its SHA-256 hash is stored.</li>
 *   <li>Each refresh marks the token used and hands out the next one in the same family.</li>
 *   <li>A used token presented again means it was copied (or an old copy was replayed): the whole
 *       family is revoked, so neither the thief nor the user can continue that sign-in.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefreshTokenRepository repository;
    private final AuthProperties props;
    private final Clock clock;

    /** A new sign-in: a new family. */
    @Transactional
    public IssuedRefreshToken startFamily(UUID userId) {
        return issue(userId, UUID.randomUUID());
    }

    /**
     * Exchanges a token for the next one. noRollbackFor: when reuse is detected, the family is revoked
     * AND an error is thrown; the revocation must still be saved.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public Rotation rotate(String rawToken) {
        RefreshToken token = repository.findForUpdateByTokenHash(hash(rawToken))
                .orElseThrow(AuthErrors::invalidRefreshToken);
        Instant now = clock.instant();
        if (token.getRevokedAt() != null) {
            throw AuthErrors.invalidRefreshToken();
        }
        if (token.getUsedAt() != null) {
            repository.revokeFamily(token.getFamilyId(), now);
            throw AuthErrors.refreshTokenReused();
        }
        if (!token.getExpiresAt().isAfter(now)) {
            throw AuthErrors.invalidRefreshToken();
        }
        token.setUsedAt(now);
        return new Rotation(token.getUserId(), issue(token.getUserId(), token.getFamilyId()));
    }

    /** Logout: every token of this sign-in stops working. Unknown tokens are ignored. */
    @Transactional
    public void revokeFamilyOf(String rawToken) {
        repository.findByTokenHash(hash(rawToken))
                .ifPresent(token -> repository.revokeFamily(token.getFamilyId(), clock.instant()));
    }

    private IssuedRefreshToken issue(UUID userId, UUID familyId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();

        RefreshToken token = new RefreshToken();
        token.setId(UUID.randomUUID());
        token.setUserId(userId);
        token.setFamilyId(familyId);
        token.setTokenHash(hash(raw));
        token.setCreatedAt(now);
        token.setExpiresAt(now.plus(props.jwt().refreshTokenTtl()));
        repository.save(token);
        return new IssuedRefreshToken(raw, token.getExpiresAt());
    }

    /** SHA-256 is enough here (no salt, no BCrypt): the input is 256 random bits, not a guessable password. */
    static String hash(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is always available in the JDK", ex);
        }
    }

    public record IssuedRefreshToken(String value, Instant expiresAt) {
    }

    public record Rotation(UUID userId, IssuedRefreshToken next) {
    }
}
