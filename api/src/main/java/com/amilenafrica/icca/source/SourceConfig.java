package com.amilenafrica.icca.source;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * One configured connection. {@code secret} is the decrypted API token or password and must never be logged.
 */
public record SourceConfig(long id, long entityId, String type, String baseUrl, String secret, Map<String, String> settings) {

    public String setting(String key) {
        String v = settings.get(key);
        return v == null || v.isBlank() ? null : v.trim();
    }

    /** Comma separated setting as a set; empty when not set. */
    public Set<String> list(String key) {
        Set<String> out = new LinkedHashSet<>();
        String v = setting(key);
        if (v != null) Arrays.stream(v.split(",")).map(String::trim).filter(s -> !s.isEmpty()).forEach(out::add);
        return out;
    }

    public String base() { return baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", ""); }

    @Override
    public String toString() { return "SourceConfig[id=" + id + ", type=" + type + ", baseUrl=" + baseUrl + "]"; }
}
