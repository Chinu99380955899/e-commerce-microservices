package com.auramart.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.RSAKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PemKeysTest {

    @Test
    void loadsAPkcs8PemAndDerivesThePublicKeyAndAStableKeyId(@TempDir Path dir) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        Path file = Files.writeString(dir.resolve("auth-private.pem"), pem);

        RSAKey first = PemKeys.load(file);
        RSAKey second = PemKeys.load(file);

        assertThat(first.isPrivate()).isTrue();
        assertThat(first.toRSAPublicKey()).isEqualTo(pair.getPublic());
        assertThat(first.getKeyID()).isNotBlank().isEqualTo(second.getKeyID());   // the thumbprint
    }

    @Test
    void generatedKeysAreFreshEveryTime() throws Exception {
        assertThat(PemKeys.generate().getKeyID()).isNotEqualTo(PemKeys.generate().getKeyID());
    }
}
