package com.auramart.auth.config;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/**
 * Step 5.9: the RSA key pair that signs access tokens (RS256).
 *
 * Asymmetric on purpose: only auth-service holds the private key; the gateway and the services verify
 * tokens with the public key, published at /.well-known/jwks.json. A shared secret (HS256) would let
 * every service that can verify a token also forge one.
 */
final class PemKeys {

    private PemKeys() {
    }

    /** Reads a PKCS#8 PEM private key ("BEGIN PRIVATE KEY", as made by openssl genpkey). */
    static RSAKey load(Path pem) throws IOException, GeneralSecurityException, JOSEException {
        String base64 = Files.readString(pem)
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        KeyFactory factory = KeyFactory.getInstance("RSA");
        RSAPrivateCrtKey privateKey = (RSAPrivateCrtKey) factory.generatePrivate(
                new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
        // The public key is part of the private key's numbers: modulus and public exponent.
        RSAPublicKey publicKey = (RSAPublicKey) factory.generatePublic(
                new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
        return toJwk(publicKey, privateKey);
    }

    /** A new 2048-bit key pair, for tests and local work when no key file is configured. */
    static RSAKey generate() throws GeneralSecurityException, JOSEException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        return toJwk((RSAPublicKey) pair.getPublic(), (RSAPrivateKey) pair.getPrivate());
    }

    /** The key id ("kid") is the key's thumbprint: the same key always gets the same id. */
    private static RSAKey toJwk(RSAPublicKey publicKey, RSAPrivateKey privateKey) throws JOSEException {
        RSAKey key = new RSAKey.Builder(publicKey)
                .privateKey(privateKey)
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .build();
        return new RSAKey.Builder(key).keyID(key.computeThumbprint().toString()).build();
    }
}
