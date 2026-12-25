package com.amilenafrica.icca.sync;

import com.amilenafrica.icca.source.FormSchema;
import com.amilenafrica.icca.source.SourceForm;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.util.*;

/** Keeps surveys, their fields, choice labels, privacy classification and dashboard metrics in step with the source. */
@Component
public class SurveyCatalog {

    private static final Set<String> SKIP_AUTO_METRICS = Set.of("ward", "subcounty", "consent", "year");

    private final NamedParameterJdbcTemplate jdbc;
    private final SurveyTemplates templates;
    private final ObjectMapper json;
    private final SecureRandom random = new SecureRandom();

    public SurveyCatalog(NamedParameterJdbcTemplate jdbc, SurveyTemplates templates, ObjectMapper json) {
        this.jdbc = jdbc;
        this.templates = templates;
        this.json = json;
    }

    /** Upserts the survey from a source listing; returns id, enabled and whether the definition must be re-read. */
    public Map<String, Object> upsertSurvey(long sourceId, long entityId, SourceForm form) {
        var p = new MapSqlParameterSource("source", sourceId).addValue("entity", entityId)
                .addValue("external", form.externalId()).addValue("name", truncate(form.name(), 255))
                .addValue("active", form.active()).addValue("count", form.submissionCount()).addValue("version", form.version());
        // surveys stored before sources existed (or whose source was removed) are claimed by the matching form
        jdbc.update("""
                UPDATE survey SET source_id = :source WHERE source_id IS NULL AND entity_id = :entity AND external_id = :external
                  AND NOT EXISTS (SELECT 1 FROM survey WHERE source_id = :source AND external_id = :external)
                """, p);
        List<Long> found = jdbc.queryForList("SELECT id FROM survey WHERE source_id = :source AND external_id = :external", p, Long.class);
        if (found.isEmpty()) {
            jdbc.update("""
                    INSERT INTO survey (uid, external_id, source_id, entity_id, name) VALUES (:uid, :external, :source, :entity, :name)
                    """, p.addValue("uid", publicId(form.externalId())));
        }
        return jdbc.queryForMap("""
                UPDATE survey SET name = :name, deployment_active = :active, source_submission_count = :count
                WHERE source_id = :source AND external_id = :external
                RETURNING id, enabled, (source_version IS NULL OR source_version IS DISTINCT FROM CAST(:version AS varchar)) AS schema_changed
                """, p);
    }

    /** The platform's own id when it is safe in a URL and unused, otherwise a random one. */
    private String publicId(String externalId) {
        if (externalId.matches("[A-Za-z0-9_-]{8,64}") && Boolean.FALSE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM survey WHERE uid = :u)", Map.of("u", externalId), Boolean.class))) {
            return externalId;
        }
        byte[] b = new byte[16];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** Replaces fields and choices, classifies personal and consent fields, and applies default metrics. */
    public void applySchema(long surveyId, FormSchema schema, String version) {
        String formId = schema.formId();
        SurveyTemplates.Template template = templates.forForm(formId);
        var sid = new MapSqlParameterSource("id", surveyId);
        jdbc.update("""
                UPDATE survey SET form_id = coalesce(:formId, form_id), source_version = :version, restricted = restricted OR :restricted,
                       sensitive_rules = CAST(:rules AS jsonb)
                WHERE id = :id
                """, new MapSqlParameterSource("id", surveyId).addValue("formId", formId).addValue("version", version)
                .addValue("restricted", template.restricted())
                .addValue("rules", json.writeValueAsString(template.sensitiveWhen() == null
                        ? Map.of("sensitive", List.of("yes")) : template.sensitiveWhen())));

        Map<String, Boolean> manual = new HashMap<>();
        jdbc.query("SELECT name, pii FROM survey_field WHERE survey_id = :id AND pii_manual", sid,
                rs -> { manual.put(rs.getString(1), rs.getBoolean(2)); });
        Set<String> before = new HashSet<>(jdbc.queryForList("SELECT name FROM survey_field WHERE survey_id = :id", sid, String.class));
        jdbc.update("DELETE FROM survey_field WHERE survey_id = :id", sid);
        jdbc.update("DELETE FROM survey_choice WHERE survey_id = :id", sid);

        Set<String> notPersonal = template.notPersonal() == null ? Set.of() : Set.copyOf(template.notPersonal());
        List<SqlParameterSource> fields = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int pos = 0;
        for (FormSchema.Field f : schema.fields()) {
            if (!seen.add(f.name())) continue;
            boolean pii = manual.containsKey(f.name()) ? manual.get(f.name())
                    : !notPersonal.contains(f.name()) && !"begin_repeat".equals(f.type()) && !"note".equals(f.type())
                      && PiiClassifier.isPersonal(f.name(), f.type(), f.label());
            fields.add(new MapSqlParameterSource("sid", surveyId).addValue("name", f.name()).addValue("xpath", truncate(f.path(), 512))
                    .addValue("type", truncate(f.type(), 64)).addValue("label", f.label()).addValue("list", truncate(f.listName(), 128))
                    .addValue("pos", pos++).addValue("pii", pii).addValue("manual", manual.containsKey(f.name())));
        }
        jdbc.batchUpdate("""
                INSERT INTO survey_field (survey_id, name, xpath, type, label, list_name, position, pii, pii_manual)
                VALUES (:sid, :name, :xpath, :type, :label, :list, :pos, :pii, :manual)
                """, fields.toArray(SqlParameterSource[]::new));

        List<SqlParameterSource> choices = new ArrayList<>();
        Set<String> seenChoice = new HashSet<>();
        for (FormSchema.Choice c : schema.choices()) {
            String list = truncate(c.listName(), 128), name = truncate(c.name(), 255);
            if (!seenChoice.add(list + "\u0001" + name)) continue;
            choices.add(new MapSqlParameterSource("sid", surveyId).addValue("list", list).addValue("name", name).addValue("label", c.label()));
        }
        jdbc.batchUpdate("INSERT INTO survey_choice (survey_id, list_name, name, label) VALUES (:sid, :list, :name, :label)",
                choices.toArray(SqlParameterSource[]::new));

        if (!before.containsAll(seen)) {          // new questions: someone has to look at them
            jdbc.update("UPDATE survey SET privacy_confirmed_at = NULL, privacy_confirmed_by = NULL WHERE id = :id", sid);
        }
        detectConsentField(surveyId);
        registerUnits(surveyId);
        ensureMetrics(surveyId, formId);
    }

    /** Classifies fields already stored (used once after upgrading, before the source has been read again). */
    public void reclassify(long surveyId) {
        var sid = new MapSqlParameterSource("id", surveyId);
        String formId = jdbc.queryForObject("SELECT form_id FROM survey WHERE id = :id", sid, String.class);
        SurveyTemplates.Template template = templates.forForm(formId);
        Set<String> notPersonal = template.notPersonal() == null ? Set.of() : Set.copyOf(template.notPersonal());
        jdbc.queryForList("SELECT name, type, label FROM survey_field WHERE survey_id = :id AND NOT pii_manual", sid).forEach(f -> {
            String name = (String) f.get("name"), type = (String) f.get("type");
            boolean pii = !notPersonal.contains(name) && !"begin_repeat".equals(type) && !"note".equals(type)
                    && PiiClassifier.isPersonal(name, type, (String) f.get("label"));
            jdbc.update("UPDATE survey_field SET pii = :pii WHERE survey_id = :id AND name = :name",
                    new MapSqlParameterSource("id", surveyId).addValue("pii", pii).addValue("name", name));
        });
        detectConsentField(surveyId);
    }

    private void detectConsentField(long surveyId) {
        var sid = new MapSqlParameterSource("id", surveyId);
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT consent_manual FROM survey WHERE id = :id", sid, Boolean.class))) return;
        String field = jdbc.queryForList("SELECT name, type FROM survey_field WHERE survey_id = :id ORDER BY position", sid).stream()
                .filter(f -> Consent.looksLikeConsentField((String) f.get("name"), (String) f.get("type")))
                .map(f -> (String) f.get("name")).findFirst().orElse(null);
        setConsentField(surveyId, field, false);
    }

    /** Sets the consent question and recomputes the consent status of stored submissions. */
    public void setConsentField(long surveyId, String field, boolean manual) {
        var p = new MapSqlParameterSource("id", surveyId).addValue("field", field).addValue("manual", manual)
                .addValue("yes", Consent.YES_VALUES);
        jdbc.update("UPDATE survey SET consent_field = :field, consent_manual = :manual WHERE id = :id", p);
        if (field == null) {
            jdbc.update("UPDATE submission SET consent = NULL WHERE survey_id = :id AND consent IS NOT NULL", p);
        } else {
            jdbc.update("""
                    UPDATE submission SET consent = CASE
                           WHEN nullif(trim(data ->> CAST(:field AS text)), '') IS NULL THEN 'MISSING'
                           WHEN lower(trim(data ->> CAST(:field AS text))) IN (:yes) THEN 'YES' ELSE 'NO' END
                    WHERE survey_id = :id
                    """, p);
        }
    }

    /** The choices of the unit question become the entity's units. */
    private void registerUnits(long surveyId) {
        jdbc.update("""
                INSERT INTO unit (entity_id, code, name)
                SELECT DISTINCT ON (lower(c.name)) s.entity_id, lower(left(c.name, 128)), left(coalesce(c.label, c.name), 200)
                FROM survey s
                JOIN entity e ON e.id = s.entity_id
                JOIN survey_field f ON f.survey_id = s.id AND f.name = e.unit_field
                JOIN survey_choice c ON c.survey_id = s.id AND c.list_name = f.list_name
                WHERE s.id = :id
                ON CONFLICT (entity_id, code) DO NOTHING
                """, Map.of("id", surveyId));
    }

    private void ensureMetrics(long surveyId, String formId) {
        var sid = new MapSqlParameterSource("id", surveyId);
        Integer existing = jdbc.queryForObject("SELECT count(*) FROM survey_metric WHERE survey_id = :id", sid, Integer.class);
        if (existing != null && existing > 0) return;
        List<SurveyTemplates.Metric> metrics = templates.forForm(formId).metrics();
        if (metrics == null || metrics.isEmpty()) {
            String unitField = jdbc.queryForObject("SELECT e.unit_field FROM survey s JOIN entity e ON e.id = s.entity_id WHERE s.id = :id", sid, String.class);
            metrics = jdbc.query("""
                    SELECT name, label FROM survey_field WHERE survey_id = :id AND type = 'select_one' AND NOT pii
                    ORDER BY position LIMIT 12
                    """, sid, (rs, i) -> new SurveyTemplates.Metric(truncate(rs.getString(1), 128),
                    rs.getString(2) == null ? rs.getString(1) : truncate(rs.getString(2), 120), rs.getString(1), "CATEGORY", null))
                    .stream().filter(m -> !SKIP_AUTO_METRICS.contains(m.field()) && !m.field().equals(unitField)).limit(6).toList();
        }
        int order = 0;
        for (SurveyTemplates.Metric m : metrics) {
            jdbc.update("""
                    INSERT INTO survey_metric (survey_id, metric_key, label, field, kind, unit, sort_order)
                    VALUES (:sid, :key, :label, :field, :kind, :unit, :ord) ON CONFLICT DO NOTHING
                    """, new MapSqlParameterSource("sid", surveyId).addValue("key", m.key()).addValue("label", m.label())
                    .addValue("field", m.field()).addValue("kind", m.kind()).addValue("unit", m.unit()).addValue("ord", order++));
        }
    }

    public SurveyContext context(long surveyId) {
        var sid = new MapSqlParameterSource("id", surveyId);
        Map<String, Object> s = jdbc.queryForMap("""
                SELECT s.entity_id, e.unit_field, s.consent_field, s.restricted, s.sensitive_rules::text AS rules
                FROM survey s JOIN entity e ON e.id = s.entity_id WHERE s.id = :id
                """, sid);
        List<String> points = jdbc.queryForList("SELECT name FROM survey_field WHERE survey_id = :id AND type = 'geopoint' ORDER BY position", sid, String.class);
        List<String> shapes = jdbc.queryForList("SELECT name FROM survey_field WHERE survey_id = :id AND type IN ('geoshape', 'geotrace') ORDER BY position", sid, String.class);
        Map<String, List<String>> rules = json.readValue((String) s.get("rules"), new TypeReference<>() {});
        return new SurveyContext(surveyId, ((Number) s.get("entity_id")).longValue(), (String) s.get("unit_field"),
                (String) s.get("consent_field"), Boolean.TRUE.equals(s.get("restricted")), rules, points, shapes);
    }

    static String truncate(String s, int n) { return s == null || s.length() <= n ? s : s.substring(0, n - 1) + "…"; }
}
