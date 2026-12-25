package com.amilenafrica.icca.stats;

import com.amilenafrica.icca.access.AccessRules.Grant;
import com.amilenafrica.icca.access.Audit;
import com.amilenafrica.icca.access.SurveyAccess;
import com.amilenafrica.icca.security.CurrentUser;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

/**
 * Reads of individual submissions: list, detail and map points. Personal information is masked here, on the
 * server, unless the user's grant for the survey allows it.
 */
@Service
public class SubmissionQueries {

    static final String MASK = "Hidden: personal information";
    private static final double GRID = 0.05;                // generalised locations: about 5 km
    private static final Set<String> NOT_ANSWERS = Set.of("note", "begin_group", "end_group", "end_repeat", "begin_repeat");
    private static final String PERSONAL_LOCATION =
            "EXISTS (SELECT 1 FROM survey_field g WHERE g.survey_id = s.id AND g.type IN ('geopoint', 'geotrace', 'geoshape') AND g.pii)";

    private final NamedParameterJdbcTemplate jdbc;
    private final SurveyAccess access;
    private final DashboardQueries dashboards;
    private final Audit audit;
    private final ObjectMapper json;

    public SubmissionQueries(NamedParameterJdbcTemplate jdbc, SurveyAccess access, DashboardQueries dashboards,
                             Audit audit, ObjectMapper json) {
        this.jdbc = jdbc;
        this.access = access;
        this.dashboards = dashboards;
        this.audit = audit;
        this.json = json;
    }

    private Grant rawGrant(CurrentUser u, String uid) {
        Grant g = access.grant(u, uid).orElseThrow(() -> new NoSuchElementException("Survey not found"));
        if (!g.raw()) throw new AccessDeniedException("You can only see aggregated figures for this survey");
        return g;
    }

    public Map<String, Object> list(CurrentUser u, String uid, DashboardQueries.Filter f, boolean noConsentOnly, int page, int size) {
        Grant g = rawGrant(u, uid);
        var p = new MapSqlParameterSource("sid", g.surveyId()).addValue("f", f.fromDay()).addValue("t", f.toDay())
                .addValue("unit", f.unit()).addValue("noConsent", noConsentOnly)
                .addValue("limit", size).addValue("offset", (long) page * size);
        String where = """
                FROM submission x JOIN survey s ON s.id = x.survey_id
                LEFT JOIN unit n ON n.entity_id = s.entity_id AND n.code = x.unit
                WHERE x.survey_id = :sid AND NOT x.excluded AND x.event_date BETWEEN CAST(:f AS date) AND CAST(:t AS date)
                  AND (CAST(:unit AS varchar) IS NULL OR x.unit = :unit) AND (NOT :noConsent OR x.consent IN ('NO', 'MISSING'))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + where, p, Long.class);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT x.id, x.external_id AS ref, x.submitted_at AS "submittedAt", x.event_date AS "eventDate",
                       x.submitted_by AS "submittedBy", x.unit, n.name AS "unitName", x.ward, x.consent,
                       (x.latitude IS NOT NULL) AS "hasLocation", x.validation_status AS "validationStatus",
                       (x.missing_since IS NOT NULL) AS "missingAtSource"
                """ + where + " ORDER BY x.submitted_at DESC, x.id DESC LIMIT :limit OFFSET :offset", p);
        if (!g.pii()) rows.forEach(r -> r.put("submittedBy", r.get("submittedBy") == null ? null : MASK));
        return Map.of("total", total == null ? 0 : total, "page", page, "size", size, "items", rows, "masked", !g.pii());
    }

    private record Field(String name, String path, String type, String label, String list, boolean pii) {}

    /** One submission with every answer, masked as required. Viewing unmasked personal information is audited. */
    public Map<String, Object> detail(CurrentUser u, String uid, long id) {
        Grant g = rawGrant(u, uid);
        var p = new MapSqlParameterSource("sid", g.surveyId()).addValue("id", id).addValue("unit", u.unitScope());
        List<Map<String, Object>> found = jdbc.queryForList("""
                SELECT x.external_id AS ref, x.submitted_at AS "submittedAt", x.event_date AS "eventDate", x.submitted_by AS "submittedBy",
                       x.unit, n.name AS "unitName", x.consent, x.validation_status AS "validationStatus",
                       x.latitude, x.longitude, x.sensitive, x.data::text AS data, (x.missing_since IS NOT NULL) AS "missingAtSource",
                       %s AS personal_location
                FROM submission x JOIN survey s ON s.id = x.survey_id
                LEFT JOIN unit n ON n.entity_id = s.entity_id AND n.code = x.unit
                WHERE x.id = :id AND x.survey_id = :sid AND NOT x.excluded AND (CAST(:unit AS varchar) IS NULL OR x.unit = :unit)
                """.formatted(PERSONAL_LOCATION), p);
        if (found.isEmpty()) throw new NoSuchElementException("Submission not found");
        Map<String, Object> row = new LinkedHashMap<>(found.get(0));

        List<Field> fields = jdbc.query("""
                SELECT name, xpath, type, label, list_name, pii FROM survey_field WHERE survey_id = :sid ORDER BY position
                """, p, (rs, i) -> new Field(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getBoolean(6)));
        JsonNode data = json.readTree((String) row.remove("data"));
        Map<String, Map<String, String>> labels = dashboards.choiceLabels(g.surveyId());

        boolean personalLocation = Boolean.TRUE.equals(row.remove("personal_location"));
        boolean sensitive = Boolean.TRUE.equals(row.remove("sensitive"));
        Object lat = row.remove("latitude"), lon = row.remove("longitude");
        if (lat != null) {
            boolean generalise = personalLocation && !g.pii() || sensitive && !u.can("data:sensitive");
            row.put("location", Map.of("latitude", generalise ? generalise((Double) lat) : lat,
                    "longitude", generalise ? generalise((Double) lon) : lon, "generalised", generalise));
        }
        if (!g.pii() && row.get("submittedBy") != null) row.put("submittedBy", MASK);
        boolean hideLocations = sensitive && !u.can("data:sensitive");
        row.put("answers", answers(fields, data, labels, g.pii(), hideLocations));
        row.put("personalVisible", g.pii());
        if (g.pii()) audit.record(u, g.entityId(), "PII_VIEW", "submission " + id + " of survey " + uid, Map.of());
        return row;
    }

    private List<Map<String, Object>> answers(List<Field> fields, JsonNode data, Map<String, Map<String, String>> labels,
                                              boolean pii, boolean hideLocations) {
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        List<Field> repeats = fields.stream().filter(f -> "begin_repeat".equals(f.type())).toList();
        for (Field f : fields) {
            boolean insideRepeat = repeats.stream().anyMatch(r -> r != f && f.path() != null && f.path().startsWith(r.path() + "/"));
            if (insideRepeat) continue;
            if ("begin_repeat".equals(f.type())) {
                JsonNode rows = data.get(f.name());
                used.add(f.name());
                if (rows == null || !rows.isArray()) continue;
                List<Field> children = fields.stream().filter(c -> c.path() != null && c.path().startsWith(f.path() + "/"))
                        .map(c -> new Field(c.name(), c.name(), c.type(), c.label(), c.list(), c.pii())).toList();
                List<Object> items = new ArrayList<>();
                rows.forEach(item -> items.add(answers(children, item, labels, pii, hideLocations)));
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("name", f.name());
                a.put("label", f.label() == null ? f.name() : f.label());
                a.put("repeat", items);
                out.add(a);
                continue;
            }
            JsonNode v = data.get(f.name());
            used.add(f.name());
            if (v == null || v.isNull() || NOT_ANSWERS.contains(f.type())) continue;
            boolean location = f.type().startsWith("geo");
            boolean masked = f.pii() && !pii || location && hideLocations;
            out.add(answer(f.name(), f.label(), masked ? MASK : display(f, v, labels), masked));
        }
        // anything the form definition does not describe is treated as personal
        data.properties().forEach(e -> {
            if (!used.contains(e.getKey()) && fields.stream().noneMatch(f -> f.name().equals(e.getKey())) && !e.getValue().isNull()) {
                out.add(answer(e.getKey(), null, pii ? e.getValue().toString() : MASK, !pii));
            }
        });
        return out;
    }

    private static Map<String, Object> answer(String name, String label, String value, boolean masked) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("name", name);
        a.put("label", label == null ? name : label);
        a.put("value", value);
        a.put("masked", masked);
        return a;
    }

    private static String display(Field f, JsonNode v, Map<String, Map<String, String>> labels) {
        String raw = v.isContainer() ? v.toString() : v.asString();
        Map<String, String> list = f.list() == null ? null : labels.get(f.list());
        if (list == null) return raw;
        if ("select_multiple".equals(f.type())) {
            return String.join(", ", Arrays.stream(raw.split(" ")).map(x -> list.getOrDefault(x, x)).toList());
        }
        return list.getOrDefault(raw, raw);
    }

    private static double generalise(double d) { return Math.round(Math.round(d / GRID) * GRID * 1e5) / 1e5; }

    // ------------------------------------------------------------------ map

    /** Points of the surveys whose submissions the user may see; aggregate-only surveys are counted but left out. */
    public Map<String, Object> mapPoints(CurrentUser u, List<String> uids, DashboardQueries.Filter f, int limit) {
        if (u.aggregateOnly()) throw new AccessDeniedException("You can only see aggregated figures");
        Map<Long, Grant> grants = new LinkedHashMap<>(access.grants(u));
        if (f.entity() != null) grants.values().removeIf(g -> g.entityId() != f.entity());
        if (uids != null && !uids.isEmpty()) grants.values().removeIf(g -> !uids.contains(g.uid()));
        long hidden = grants.values().stream().filter(g -> !g.raw()).count();
        grants.values().removeIf(g -> !g.raw());

        var p = new MapSqlParameterSource("ids", grants.isEmpty() ? List.of(-1L) : grants.keySet())
                .addValue("f", f.fromDay()).addValue("t", f.toDay()).addValue("unit", f.unit()).addValue("limit", limit);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT x.id, x.survey_id, x.event_date, x.unit, n.name AS unit_name, x.latitude, x.longitude, x.sensitive,
                       s.uid, s.name AS survey_name, pm.label AS primary_label, coalesce(ch.label, x.data ->> pm.field) AS primary_value,
                       %s AS personal_location
                FROM submission x
                JOIN survey s ON s.id = x.survey_id
                LEFT JOIN unit n ON n.entity_id = s.entity_id AND n.code = x.unit
                LEFT JOIN LATERAL (SELECT m.field, m.label, sf.list_name FROM survey_metric m
                                   JOIN survey_field sf ON sf.survey_id = m.survey_id AND sf.name = m.field AND NOT sf.pii
                                   WHERE m.survey_id = s.id AND m.kind = 'CATEGORY' ORDER BY m.sort_order LIMIT 1) pm ON TRUE
                LEFT JOIN survey_choice ch ON ch.survey_id = s.id AND ch.list_name = pm.list_name AND ch.name = x.data ->> pm.field
                WHERE x.latitude IS NOT NULL AND NOT x.excluded AND x.survey_id IN (:ids)
                  AND x.event_date BETWEEN CAST(:f AS date) AND CAST(:t AS date)
                  AND (CAST(:unit AS varchar) IS NULL OR x.unit = :unit)
                ORDER BY x.event_date DESC, x.id DESC LIMIT :limit
                """.formatted(PERSONAL_LOCATION), p);

        List<Map<String, Object>> features = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            Grant g = grants.get(((Number) r.get("survey_id")).longValue());
            double lat = ((Number) r.get("latitude")).doubleValue(), lon = ((Number) r.get("longitude")).doubleValue();
            String reason = Boolean.TRUE.equals(r.get("sensitive")) && !u.can("data:sensitive") ? "sensitive record"
                    : Boolean.TRUE.equals(r.get("personal_location")) && !g.pii() ? "personal location" : null;
            if (reason != null) { lat = generalise(lat); lon = generalise(lon); }
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("id", r.get("id"));
            props.put("survey", r.get("uid"));
            props.put("surveyName", r.get("survey_name"));
            props.put("date", String.valueOf(r.get("event_date")));
            props.put("unit", r.get("unit_name") != null ? r.get("unit_name") : r.get("unit"));
            props.put("label", r.get("primary_label"));
            props.put("value", r.get("primary_value"));
            props.put("masked", reason != null);
            props.put("maskedReason", reason);
            features.add(Map.of("type", "Feature", "properties", props,
                    "geometry", Map.of("type", "Point", "coordinates", List.of(round(lon), round(lat)))));
        }
        return Map.of("type", "FeatureCollection", "features", features, "truncated", rows.size() >= limit, "aggregateOnlySurveys", hidden);
    }

    private static double round(double d) { return Math.round(d * 1e5) / 1e5; }
}
