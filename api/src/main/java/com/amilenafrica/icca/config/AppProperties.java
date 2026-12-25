package com.amilenafrica.icca.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Locale;

@ConfigurationProperties(prefix = "app")
public record AppProperties(String timezone, Sync sync, DefaultSource defaultSource, Security security, Cors cors,
                            Bootstrap bootstrap, Identity identity) {

    /**
     * @param allowPrivateHosts let survey sources live on private or local addresses and use plain http
     * @param mockSubmissions   approximate submissions generated per survey by the demo source
     */
    public record Sync(boolean onStartup, boolean allowPrivateHosts, int mockSubmissions) {}

    /** The source created for the parent entity on first start. {@code type}: kobo (or live), mock, odk_central, survey123. */
    public record DefaultSource(String type, String url, String token, String includeIds) {
        public String normalisedType() {
            String t = type == null || type.isBlank() ? "live" : type.trim().toUpperCase(Locale.ROOT);
            return "LIVE".equals(t) ? "KOBO" : t;
        }
    }

    /**
     * @param audience      expected 'aud' claim (Keycloak audience mapper); blank = not checked
     * @param devHmacSecret dev profile only: accept HS256 tokens signed with this secret
     * @param secretKey     encrypts survey platform credentials stored in the database
     */
    public record Security(String audience, String clientId, String devHmacSecret, String secretKey) {}

    public record Cors(List<String> allowedOrigins) {}

    public record Bootstrap(String rootEntityName, String superAdminUsername, String superAdminEmail, String superAdminPassword) {}

    /** Keycloak service account used to create logins; blank secret = logins are created in Keycloak by hand. */
    public record Identity(String adminUrl, String realm, String clientId, String clientSecret) {}
}
