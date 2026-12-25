package com.amilenafrica.icca.sync;

import com.amilenafrica.icca.source.CanonicalSubmission;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns a {@link CanonicalSubmission} into a stored row. Group paths are removed from keys ("where/ward"
 * becomes "ward"; XLSForm names are unique within a form) and repeat groups become arrays of flattened objects.
 * Location, date, unit and consent are pulled out for filtering and the map.
 */
@Component
public class SubmissionMapper {

    /** Fields that hold the date the record is about, in order of preference. */
    static final List<String> EVENT_DATE_FIELDS = List.of(
            "start_date", "incident_date", "visit_date", "obs_time", "assess_date", "report_date", "date", "today", "start");

    private final ObjectMapper mapper;
    private final ZoneId zone;

    public SubmissionMapper(ObjectMapper mapper, ZoneId appZone) {
        this.mapper = mapper;
        this.zone = appZone;
    }

    public MappedSubmission map(SurveyContext survey, CanonicalSubmission s) {
        if (s.externalId() == null || s.externalId().isBlank()) throw new IllegalArgumentException("Submission without an id");
        ObjectNode flat = flatten(s.values());
        LocalDate eventDate = eventDate(flat, s.submittedAt());

        Double lat = s.latitude(), lon = s.longitude();
        if (lat == null || lon == null) {
            lat = null; lon = null;
            for (String f : survey.geopointFields()) {
                double[] p = parsePoint(text(flat, f));
                if (p != null) { lat = p[0]; lon = p[1]; break; }
            }
        }
        if (lat == null) {
            for (String f : survey.geoshapeFields()) {
                double[] p = centroid(text(flat, f));
                if (p != null) { lat = p[0]; lon = p[1]; break; }
            }
        }
        if (lat != null && (Math.abs(lat) > 90 || Math.abs(lon) > 180 || (lat == 0 && lon == 0))) { lat = null; lon = null; }

        boolean sensitive = survey.restricted() || survey.sensitiveRules().entrySet().stream()
                .anyMatch(r -> r.getValue().contains(String.valueOf(text(flat, r.getKey()))));
        String consent = survey.consentField() == null ? null : Consent.status(text(flat, survey.consentField()));
        String unit = text(flat, survey.unitField());

        return new MappedSubmission(s.externalId(), s.uuid(), s.submittedAt(), eventDate, s.submittedBy(),
                unit == null || unit.isBlank() ? null : unit.toLowerCase(Locale.ROOT), text(flat, "ward"), text(flat, "subcounty"),
                lat, lon, sensitive, s.validationStatus(), consent, flat);
    }

    ObjectNode flatten(JsonNode raw) {
        ObjectNode out = mapper.createObjectNode();
        for (Map.Entry<String, JsonNode> e : raw.properties()) {
            String key = e.getKey();
            String shortKey = key.substring(key.lastIndexOf('/') + 1);
            JsonNode v = e.getValue();
            if (v.isArray() && !v.isEmpty() && v.get(0).isObject()) {
                ArrayNode arr = mapper.createArrayNode();
                v.forEach(item -> arr.add(flatten(item)));
                out.set(shortKey, arr);
            } else if (v.isObject()) {
                flatten(v).properties().forEach(c -> { if (!out.has(c.getKey())) out.set(c.getKey(), c.getValue()); });
            } else if (!out.has(shortKey)) {
                out.set(shortKey, v);
            }
        }
        return out;
    }

    LocalDate eventDate(ObjectNode flat, OffsetDateTime submittedAt) {
        for (String f : EVENT_DATE_FIELDS) {
            String s = text(flat, f);
            if (s != null && s.length() >= 10) {
                try { return LocalDate.parse(s.substring(0, 10)); } catch (DateTimeParseException ignored) { }
            }
        }
        return submittedAt.atZoneSameInstant(zone).toLocalDate();
    }

    /** "lat lon alt accuracy" */
    static double[] parsePoint(String s) {
        if (s == null || s.isBlank()) return null;
        String[] p = s.trim().split("\\s+");
        if (p.length < 2) return null;
        try { return new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1])}; }
        catch (NumberFormatException e) { return null; }
    }

    /** Mean of the vertices of "lat lon alt acc;lat lon alt acc;..." */
    static double[] centroid(String s) {
        if (s == null || s.isBlank()) return null;
        double la = 0, lo = 0; int n = 0;
        for (String part : s.split(";")) {
            double[] p = parsePoint(part);
            if (p != null) { la += p[0]; lo += p[1]; n++; }
        }
        return n == 0 ? null : new double[]{la / n, lo / n};
    }

    private static String text(ObjectNode n, String field) {
        JsonNode v = field == null ? null : n.get(field);
        return v == null || v.isNull() || v.isContainer() ? null : v.asString();
    }
}
