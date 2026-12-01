package com.auramart.auth.config;

import com.auramart.auth.service.AccessTokenBlocklist;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.util.StringUtils;

/** Steps 5.2 and 5.9: the signing key, the token encoder, and the decoder that checks our own tokens. */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
public class JwtKeyConfig {

    @Bean
    RSAKey signingKey(AuthProperties props) throws Exception {
        String location = props.jwt().privateKeyLocation();
        if (StringUtils.hasText(location)) {
            RSAKey key = PemKeys.load(Path.of(location));
            log.info("JWT signing key {} loaded from {}", key.getKeyID(), location);
            return key;
        }
        RSAKey key = PemKeys.generate();
        log.warn("No auth.jwt.private-key-location set: generated a temporary signing key {}. Every token stops "
                + "working when this service restarts. Fine for tests and quick local runs, never for production.",
                key.getKeyID());
        return key;
    }

    @Bean
    JWKSource<SecurityContext> jwkSource(RSAKey signingKey) {
        return new ImmutableJWKSet<>(new JWKSet(signingKey));
    }

    @Bean
    JwtEncoder jwtEncoder(JWKSource<SecurityContext> jwkSource) {
        return new NimbusJwtEncoder(jwkSource);
    }

    /**
     * Checks a token the way the gateway will: our signature, not expired, our issuer, our audience,
     * and not ended by a logout (the Redis blocklist).
     */
    @Bean
    JwtDecoder jwtDecoder(RSAKey signingKey, AuthProperties props, AccessTokenBlocklist blocklist) throws Exception {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(signingKey.toRSAPublicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(props.jwt().issuer()),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
                        audience -> audience != null && audience.contains(props.jwt().audience())),
                blocklist.validator()));
        return decoder;
    }

    /** One clock for every time decision, so tests can reason about expiry. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
