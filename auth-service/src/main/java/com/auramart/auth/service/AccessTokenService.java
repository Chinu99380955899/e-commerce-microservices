package com.auramart.auth.service;

import com.auramart.auth.config.AuthProperties;
import com.auramart.auth.domain.Role;
import com.auramart.auth.domain.User;
import com.nimbusds.jose.jwk.RSAKey;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Step 5.2: the access token, a JWT signed with RS256, valid 15 minutes.
 *
 * Claims: sub = user id (the customer id every service uses), roles, name, plus the standard iss, aud,
 * iat, exp and jti (a unique id, so one token can be ended by logout). No email or other personal data:
 * a JWT is only signed, not encrypted, and anyone holding it can read it.
 */
@Service
@RequiredArgsConstructor
public class AccessTokenService {

    private final JwtEncoder encoder;
    private final RSAKey signingKey;
    private final AuthProperties props;
    private final Clock clock;

    public IssuedToken issue(User user) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(props.jwt().accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(props.jwt().issuer())
                .audience(List.of(props.jwt().audience()))
                .subject(user.getId().toString())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString())
                .claim("roles", user.getRoles().stream().map(Role::claim).sorted().toList())
                .claim("name", user.getDisplayName())
                .build();
        // "kid" tells a verifier which public key from the JWKS to use, so keys can be rotated.
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(signingKey.getKeyID()).build();
        return new IssuedToken(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), expiresAt);
    }

    public record IssuedToken(String value, Instant expiresAt) {
    }
}
