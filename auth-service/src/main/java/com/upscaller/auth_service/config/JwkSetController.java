package com.upscaller.auth_service.config;

import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class JwkSetController {

    private final JWKSource<SecurityContext> jwkSource;

    public JwkSetController(JWKSource<SecurityContext> jwkSource) {
        this.jwkSource = jwkSource;
    }

    @GetMapping("/oauth2/jwks")
    public Map<String, Object> keys() throws Exception {
        JWKSelector selector = new JWKSelector(new JWKMatcher.Builder().build());
        return new JWKSet(jwkSource.get(selector, null)).toPublicJWKSet().toJSONObject();
    }
}