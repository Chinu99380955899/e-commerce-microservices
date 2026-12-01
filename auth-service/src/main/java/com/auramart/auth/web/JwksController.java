package com.auramart.auth.web;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Step 5.9: the public signing key as a JSON Web Key Set. The gateway (and any service) fetches it to
 * verify tokens; it reveals nothing secret. toPublicJWK() drops every private part of the key.
 */
@RestController
@RequiredArgsConstructor
public class JwksController {

    private final RSAKey signingKey;

    @GetMapping(value = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> jwks() {
        return new JWKSet(signingKey.toPublicJWK()).toJSONObject();
    }
}
