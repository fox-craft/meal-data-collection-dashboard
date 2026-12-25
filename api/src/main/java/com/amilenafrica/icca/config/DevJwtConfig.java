package com.amilenafrica.icca.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

/**
 * Development only: accepts HS256 tokens signed with app.security.dev-hmac-secret, so the UI and API can be run
 * without Keycloak. Never enable the 'dev' profile in production.
 */
@Configuration
@Profile("dev")
public class DevJwtConfig {
    private static final Logger log = LoggerFactory.getLogger(DevJwtConfig.class);

    @Bean
    JwtDecoder devJwtDecoder(AppProperties app) {
        String secret = app.security() == null ? null : app.security().devHmacSecret();
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException("app.security.dev-hmac-secret must be at least 32 characters in the dev profile");
        }
        log.warn("DEV PROFILE: accepting HS256 development tokens. Do not use in production.");
        SecretKeySpec key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        return NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    }
}
