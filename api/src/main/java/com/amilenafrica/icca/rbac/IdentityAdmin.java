package com.amilenafrica.icca.rbac;

import com.amilenafrica.icca.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Creates logins in Keycloak through a service account that may manage users of the realm. */
@Component
public class IdentityAdmin {

    private static final Logger log = LoggerFactory.getLogger(IdentityAdmin.class);
    private final AppProperties.Identity cfg;
    private final RestClient http;

    public IdentityAdmin(AppProperties app, RestClient.Builder builder) {
        this.cfg = app.identity();
        this.http = builder.build();
    }

    public boolean available() {
        return cfg != null && cfg.adminUrl() != null && !cfg.adminUrl().isBlank()
                && cfg.clientSecret() != null && !cfg.clientSecret().isBlank();
    }

    /**
     * Creates a login with a password that must be changed at first sign-in.
     *
     * @return the new user's subject, or empty when the username or email is already taken
     */
    public Optional<String> createUser(String username, String email, String fullName, String temporaryPassword) {
        String name = fullName == null ? username : fullName.trim();
        int space = name.indexOf(' ');
        String base = cfg.adminUrl().replaceAll("/+$", "");
        try {
            var form = new LinkedMultiValueMap<String, String>();
            form.add("grant_type", "client_credentials");
            form.add("client_id", cfg.clientId());
            form.add("client_secret", cfg.clientSecret());
            JsonNode token = http.post().uri(base + "/realms/" + cfg.realm() + "/protocol/openid-connect/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(JsonNode.class);
            Map<String, Object> user = new java.util.LinkedHashMap<>();
            user.put("username", username);
            user.put("enabled", true);
            user.put("firstName", space < 0 ? name : name.substring(0, space));
            user.put("lastName", space < 0 ? "-" : name.substring(space + 1));
            if (email != null && !email.isBlank()) { user.put("email", email); user.put("emailVerified", true); }
            user.put("requiredActions", List.of("UPDATE_PASSWORD"));
            user.put("credentials", List.of(Map.of("type", "password", "value", temporaryPassword, "temporary", true)));
            URI location = http.post().uri(base + "/admin/realms/" + cfg.realm() + "/users")
                    .header("Authorization", "Bearer " + token.path("access_token").asString())
                    .contentType(MediaType.APPLICATION_JSON).body(user).retrieve().toBodilessEntity().getHeaders().getLocation();
            if (location == null) throw new IllegalStateException("Keycloak did not return the new user's address");
            String path = location.getPath();
            return Optional.of(path.substring(path.lastIndexOf('/') + 1));
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 409) return Optional.empty();
            if (e.getStatusCode().value() == 400) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keycloak rejected the account; check the password meets the policy "
                        + "(10 characters or more, an upper case letter and a digit)");
            }
            log.error("Keycloak user creation failed with HTTP {}", e.getStatusCode().value());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Keycloak refused to create the account");
        } catch (RestClientException e) {
            log.error("Keycloak is not reachable", e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Keycloak is not reachable");
        }
    }
}
