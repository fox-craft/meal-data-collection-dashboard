package com.amilenafrica.icca.stats;

import com.amilenafrica.icca.access.AccessRules.Grant;
import com.amilenafrica.icca.access.SurveyAccess;
import com.amilenafrica.icca.security.CurrentUser;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Read model of the dashboards. Aggregates come from the daily statistics tables, so every date range is exact.
 * Which surveys are included is decided only by {@link SurveyAccess}.
 */
@Service
public class DashboardQueries {

    private static final LocalDate MIN = LocalDate.of(1900, 1, 1), MAX = LocalDate.of(2999, 12, 31);
    private final NamedParameterJdbcTemplate jdbc;
    private final SurveyAccess access;
    private final ZoneId zone;

    public DashboardQueries(NamedParameterJdbcTemplate jdbc, SurveyAccess access, ZoneId appZone) {
        this.jdbc = jdbc;
        this.access = access;
        this.zone = appZone;
    }

    /** Filters from the query string; a unit scoped user is always limited to their unit. */
    public record Filter(LocalDate from, LocalDate to, String unit, Long entity) {
        public static Filter of(CurrentUser u, LocalDate from, LocalDate to, String unit, Long entity) {
            if (from != null && to != null && from.isAfter(to)) throw new IllegalArgumentException("The start date is after the end date");
            String scope = u.unitScope();
            String code = scope != null ? scope : (unit == null || unit.isBlank() ? null : unit.toLowerCase(Locale.ROOT));
            return new Filter(from, to, code, entity);
        }
        LocalDate fromDay() { return from == null ? MIN : from; }
        LocalDate toDay() { return to == null ? MAX : to; }
    }

    private MapSqlParameterSource params(Filter f, Collection<Long> ids) {
        LocalDate today = LocalDate.now(zone);
        return new MapSqlParameterSource()
                .addValue("ids", ids.isEmpty() ? List.of(-1L) : ids)
                .addValue("unit", f.unit()).addValue("f", f.fromDay()).addValue("t", f.toDay())
                .addValue("month", today.withDayOfMonth(1)).addValue("d30", today.minusDays(29)).addValue("d90", today.minusDays(89));
    }

    private static final String UNIT = "(CAST(:unit AS varchar) IS NULL OR st.unit = :unit)";
    private static final String IN_RANGE = "st.day BETWEEN CAST(:f AS date) AND CAST(:t AS date) AND " + UNIT;

    private Map<Long, Grant> grants(CurrentUser u, Filter f) {
        Map<Long, Grant> all = new LinkedHashMap<>(access.grants(u));
        if (f.entity() != null) all.values().removeIf(g -> g.entityId() != f.entity());
        return all;
    }

    // ------------------------------------------------------------------ overview

    public Map<String, Object> overview(CurrentUser u, Filter f) {
        Map<Long, Grant> grants = grants(u, f);
        var p = params(f, grants.keySet());
        List<Map<String, Object>> surveys = surveyRows(grants, f);

        List<Map<String, Object>> monthly = jdbc.queryForList("""
                SELECT date_trunc('month', st.day)::date AS period, s.uid AS survey, sum(st.value)::bigint AS count
                FROM stat_day st JOIN survey s ON s.id = st.survey_id
                WHERE st.survey_id IN (:ids) AND st.metric_key = 'responses' AND %s
                GROUP BY 1, 2 ORDER BY 1
                """.formatted(IN_RANGE), p);
        List<Map<String, Object>> yearly = jdbc.queryForList("""
                SELECT date_part('year', st.day)::int AS year, sum(st.value)::bigint AS count FROM stat_day st
                WHERE st.survey_id IN (:ids) AND st.metric_key = 'responses' AND %s
                GROUP BY 1 ORDER BY 1
                """.formatted(IN_RANGE), p);
        List<Map<String, Object>> byUnit = byUnit(p);
        Map<String, Object> lastSync = lastSync(u);

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("surveys", surveys.size());
        kpis.put("activeSurveys", surveys.stream().filter(s -> Boolean.TRUE.equals(s.get("deploymentActive"))).count());
        kpis.put("responses", total(surveys, "responses"));
        kpis.put("noConsent", total(surveys, "noConsent"));
        kpis.put("consentSurveys", surveys.stream().filter(s -> Boolean.TRUE.equals(s.get("consentAsked"))).count());
        kpis.put("responsesThisMonth", total(surveys, "thisMonth"));
        kpis.put("responsesLast30Days", total(surveys, "last30Days"));
        kpis.put("unitsReporting", byUnit.stream().filter(c -> !"_unknown".equals(c.get("code"))).count());
        kpis.put("unitsTotal", u.unitScope() != null ? null : jdbc.queryForObject(
                "SELECT count(*) FROM unit WHERE active AND entity_id IN (SELECT entity_id FROM survey WHERE id IN (:ids))", p, Long.class));
        kpis.put("lastSubmissionAt", surveys.stream().map(s -> (Timestamp) s.get("lastSubmissionAt")).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null));
        kpis.put("lastSyncAt", lastSync == null ? null : lastSync.get("finishedAt"));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kpis", kpis);
        out.put("surveys", surveys);
        out.put("monthly", monthly);
        out.put("yearly", yearly);
        out.put("byUnit", byUnit);
        out.put("lastSync", lastSync);
        return out;
    }

    private static long total(List<Map<String, Object>> rows, String key) {
        return rows.stream().mapToLong(s -> ((Number) s.get(key)).longValue()).sum();
    }

    /** One row per visible survey with progress figures for the filter. */
    public List<Map<String, Object>> surveyList(CurrentUser u, Filter f) {
        return surveyRows(grants(u, f), f);
    }

    private List<Map<String, Object>> surveyRows(Map<Long, Grant> grants, Filter f) {
        String sum = "coalesce((SELECT sum(st.value) FROM stat_day st WHERE st.survey_id = s.id AND st.metric_key = '%s' AND %s), 0)::bigint";
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT s.id, s.uid, s.name, s.form_id AS "formId", s.restricted, s.deployment_active AS "deploymentActive",
                       s.target_responses AS target, s.last_submission_at AS "lastSubmissionAt", s.last_synced_at AS "lastSyncedAt",
                       s.entity_id AS "entityId", e.name AS "entityName", (s.consent_field IS NOT NULL) AS "consentAsked",
                       %s AS responses, %s AS "noConsent", %s AS "last30Days", %s AS "thisMonth",
                       (SELECT count(DISTINCT st.unit) FROM stat_day st WHERE st.survey_id = s.id AND st.metric_key = 'responses'
                              AND st.unit <> '_unknown' AND %s)::int AS "unitsReporting"
                FROM survey s JOIN entity e ON e.id = s.entity_id
                WHERE s.id IN (:ids)
                ORDER BY s.name
                """.formatted(
                sum.formatted("responses", IN_RANGE), sum.formatted("no_consent", IN_RANGE),
                sum.formatted("responses", "st.day >= CAST(:d30 AS date) AND " + UNIT),
                sum.formatted("responses", "st.day >= CAST(:month AS date) AND " + UNIT), IN_RANGE),
                params(f, grants.keySet()));
        rows.forEach(r -> {
            Grant g = grants.get(((Number) r.remove("id")).longValue());
            r.put("aggregateOnly", g.aggregateOnly());
        });
        return rows;
    }

    private List<Map<String, Object>> byUnit(MapSqlParameterSource p) {
        return jdbc.queryForList("""
                SELECT st.unit AS code, coalesce(n.name, CASE WHEN st.unit = '_unknown' THEN 'Not recorded' ELSE st.unit END) AS name,
                       sum(st.value)::bigint AS count
                FROM stat_day st JOIN survey s ON s.id = st.survey_id
                LEFT JOIN unit n ON n.entity_id = s.entity_id AND n.code = st.unit
                WHERE st.survey_id IN (:ids) AND st.metric_key = 'responses' AND %s
                GROUP BY 1, 2 ORDER BY count DESC
                """.formatted(IN_RANGE), p);
    }

    // ------------------------------------------------------------------ survey dashboard

    public Optional<Map<String, Object>> surveyDashboard(CurrentUser u, String uid, Filter f) {
        Grant grant = access.grant(u, uid).orElse(null);
        if (grant == null) return Optional.empty();
        long sid = grant.surveyId();
        var p = params(f, List.of(sid)).addValue("sid", sid);
        Map<String, Object> survey = new LinkedHashMap<>(jdbc.queryForMap("""
                SELECT s.uid, s.name, s.form_id AS "formId", s.restricted, s.target_responses AS target,
                       s.deployment_active AS "deploymentActive", s.last_submission_at AS "lastSubmissionAt",
                       s.last_synced_at AS "lastSyncedAt", e.name AS "entityName", (s.consent_field IS NOT NULL) AS "consentAsked"
                FROM survey s JOIN entity e ON e.id = s.entity_id WHERE s.id = :sid
                """, p));
        survey.put("aggregateOnly", grant.aggregateOnly());
        survey.put("canViewSubmissions", grant.raw());
        survey.put("canViewPersonal", grant.pii());

        Map<String, Object> row = surveyRows(Map.of(sid, grant), f).get(0);
        List<Map<String, Object>> monthly = jdbc.queryForList("""
                SELECT date_trunc('month', st.day)::date AS period, sum(st.value)::bigint AS count FROM stat_day st
                WHERE st.survey_id = :sid AND st.metric_key = 'responses' AND %s GROUP BY 1 ORDER BY 1
                """.formatted(IN_RANGE), p);
        List<Map<String, Object>> daily = jdbc.queryForList("""
                SELECT st.day, sum(st.value)::bigint AS count FROM stat_day st
                WHERE st.survey_id = :sid AND st.metric_key = 'responses' AND st.day >= CAST(:d90 AS date) AND %s
                GROUP BY 1 ORDER BY 1
                """.formatted(UNIT), p);

        Map<String, Object> kpis = new LinkedHashMap<>();
        for (String k : List.of("responses", "noConsent", "thisMonth", "last30Days", "unitsReporting", "lastSubmissionAt")) {
            kpis.put(k, row.get(k));
        }
        long total = ((Number) row.get("responses")).longValue();
        kpis.put("targetProgress", survey.get("target") instanceof Number t && t.intValue() > 0
                ? BigDecimal.valueOf(total * 100.0 / t.intValue()).setScale(1, RoundingMode.HALF_UP) : null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("survey", survey);
        out.put("kpis", kpis);
        out.put("responsesMonthly", monthly);
        out.put("responsesDaily", daily);
        out.put("byUnit", byUnit(p));
        out.put("metrics", numericMetrics(p));
        out.put("categories", categories(p));
        return Optional.of(out);
    }

    /** Data points on personal fields are left out even if statistics from before still exist. */
    private static final String PUBLIC_METRIC = """
             EXISTS (SELECT 1 FROM survey_field f WHERE f.survey_id = m.survey_id AND NOT f.pii
                     AND f.name = CASE WHEN position('.' IN m.field) > 0 THEN split_part(m.field, '.', 2) ELSE m.field END)
            """;

    private List<Map<String, Object>> numericMetrics(MapSqlParameterSource p) {
        List<Map<String, Object>> defs = jdbc.queryForList("""
                SELECT m.metric_key AS key, m.label, m.kind, m.unit FROM survey_metric m
                WHERE m.survey_id = :sid AND m.kind <> 'CATEGORY' AND %s ORDER BY m.sort_order
                """.formatted(PUBLIC_METRIC), p);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT st.metric_key, date_trunc('month', st.day)::date AS period, sum(st.value) AS value, sum(st.n) AS n
                FROM stat_day st WHERE st.survey_id = :sid AND st.metric_key NOT IN ('responses', 'no_consent') AND %s
                GROUP BY 1, 2 ORDER BY 2
                """.formatted(IN_RANGE), p);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> d : defs) {
            boolean sum = "SUM".equals(d.get("kind"));
            List<Map<String, Object>> series = new ArrayList<>();
            BigDecimal total = BigDecimal.ZERO;
            long n = 0;
            for (Map<String, Object> r : rows) {
                if (!d.get("key").equals(r.get("metric_key"))) continue;
                BigDecimal v = (BigDecimal) r.get("value");
                long rn = ((Number) r.get("n")).longValue();
                total = total.add(v);
                n += rn;
                series.add(Map.of("period", r.get("period"), "value", sum ? v : average(v, rn), "n", rn));
            }
            Map<String, Object> m = new LinkedHashMap<>(d);
            m.put("value", n == 0 ? null : sum ? total : average(total, n));
            m.put("n", n);
            m.put("monthly", series);
            out.add(m);
        }
        return out;
    }

    private static BigDecimal average(BigDecimal sum, long n) { return sum.divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP); }

    private List<Map<String, Object>> categories(MapSqlParameterSource p) {
        List<Map<String, Object>> defs = jdbc.queryForList("""
                SELECT m.metric_key AS key, m.label, f.list_name, f.type
                FROM survey_metric m
                JOIN survey_field f ON f.survey_id = m.survey_id AND NOT f.pii
                     AND f.name = CASE WHEN position('.' IN m.field) > 0 THEN split_part(m.field, '.', 2) ELSE m.field END
                WHERE m.survey_id = :sid AND m.kind = 'CATEGORY' ORDER BY m.sort_order
                """, p);
        Map<String, Map<String, String>> labels = choiceLabels((Long) p.getValue("sid"));
        List<Map<String, Object>> counts = jdbc.queryForList("""
                SELECT st.metric_key, st.category, sum(st.count)::bigint AS count FROM stat_category st
                WHERE st.survey_id = :sid AND %s GROUP BY 1, 2 ORDER BY count DESC
                """.formatted(IN_RANGE), p);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> d : defs) {
            Map<String, String> lab = labels.getOrDefault((String) d.get("list_name"), Map.of());
            List<Map<String, Object>> items = new ArrayList<>();
            for (Map<String, Object> c : counts) {
                if (!d.get("key").equals(c.get("metric_key"))) continue;
                String cat = (String) c.get("category");
                items.add(Map.of("category", cat, "label", lab.getOrDefault(cat, cat), "count", c.get("count")));
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", d.get("key"));
            m.put("label", d.get("label"));
            m.put("multiple", "select_multiple".equals(d.get("type")));
            m.put("items", items);
            out.add(m);
        }
        return out;
    }

    Map<String, Map<String, String>> choiceLabels(long surveyId) {
        Map<String, Map<String, String>> labels = new HashMap<>();
        jdbc.query("SELECT list_name, name, coalesce(label, name) FROM survey_choice WHERE survey_id = :sid", Map.of("sid", surveyId), rs -> {
            labels.computeIfAbsent(rs.getString(1), k -> new HashMap<>()).put(rs.getString(2), rs.getString(3));
        });
        return labels;
    }

    public Map<String, Object> lastSync(CurrentUser u) {
        List<Map<String, Object>> r = jdbc.queryForList("""
                SELECT id, trigger, status, started_at AS "startedAt", finished_at AS "finishedAt",
                       surveys_synced AS "surveysSynced", submissions_fetched AS "submissionsFetched"
                FROM sync_run WHERE status IN ('SUCCESS', 'PARTIAL') AND (:root OR entity_id IS NULL OR entity_id = :entity)
                ORDER BY finished_at DESC LIMIT 1
                """, new MapSqlParameterSource("root", u.rootUser()).addValue("entity", u.entityId()));
        return r.isEmpty() ? null : r.get(0);
    }
}
