package com.amilenafrica.icca.source;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

/** Small parsing helpers shared by connectors. */
final class Values {
    private Values() {}

    static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() || v.isContainer() ? null : v.asString();
    }

    /** ISO time with or without offset (assumed UTC); null when absent or unreadable. */
    static OffsetDateTime time(String s) {
        if (s == null || s.isBlank()) return null;
        try { return OffsetDateTime.parse(s); }
        catch (DateTimeParseException e) {
            try { return LocalDateTime.parse(s).atOffset(ZoneOffset.UTC); }
            catch (DateTimeParseException ignored) { return null; }
        }
    }

    static OffsetDateTime submitted(String s) {
        OffsetDateTime t = time(s);
        return t != null ? t : OffsetDateTime.now(ZoneOffset.UTC);
    }

    static OffsetDateTime epochMillis(JsonNode v) {
        return v != null && v.isNumber() ? Instant.ofEpochMilli(v.asLong()).atOffset(ZoneOffset.UTC) : null;
    }
}
