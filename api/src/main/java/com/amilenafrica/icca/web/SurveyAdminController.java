package com.amilenafrica.icca.web;

import com.amilenafrica.icca.access.AccessRules;
import com.amilenafrica.icca.access.Audit;
import com.amilenafrica.icca.access.SurveyAccess;
import com.amilenafrica.icca.security.CurrentUser;
import com.amilenafrica.icca.security.Users;
import com.amilenafrica.icca.stats.StatsService;
import com.amilenafrica.icca.sync.SurveyCatalog;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Survey setup: visibility, targets, dashboard data points, field privacy, consent and per-survey access. */
@RestController
@Validated
@RequestMapping("/api/admin/surveys")
public class SurveyAdminController {

    private static final String SETUP = "hasAuthority('PERM_surveys:manage')";
    private static final String ACCESS = "hasAuthority('PERM_users:manage')";

    private final NamedParameterJdbcTemplate jdbc;
    private final StatsService stats;
    private final SurveyCatalog catalog;
    private final SurveyAccess access;
    private final Audit audit;

    public SurveyAdminController(NamedParameterJdbcTemplate jdbc, StatsService stats, SurveyCatalog catalog, SurveyAccess access, Audit audit) {
        this.jdbc = jdbc;
        this.stats = stats;
        this.catalog = catalog;
        this.access = access;
        this.audit = audit;
    }

    private record Managed(long id, long entityId) {}

    private Managed managed(String uid) {
        CurrentUser u = Users.current();
        List<Managed> found = jdbc.query("SELECT id, entity_id FROM survey WHERE uid = :uid", Map.of("uid", uid),
                (rs, i) -> new Managed(rs.getLong(1), rs.getLong(2)));
        if (found.isEmpty() || !u.manages(found.get(0).entityId())) throw new NoSuchElementException("Survey not found");
        return found.get(0);
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('PERM_surveys:manage', 'PERM_users:manage')")
    public List<Map<String, Object>> surveys() {
        CurrentUser u = Users.current();
        return jdbc.queryForList("""
                SELECT s.uid, s.name, s.form_id AS "formId", s.enabled, s.restricted, s.aggregate_only AS "aggregateOnly",
                       s.consent_field AS "consentField", s.privacy_confirmed_at AS "privacyConfirmedAt", s.privacy_confirmed_by AS "privacyConfirmedBy", s.target_responses AS target, s.deployment_active AS "deploymentActive",
                       s.source_submission_count AS "sourceCount", e.name AS "entityName", d.name AS "sourceName",
                       (SELECT count(*) FROM submission x WHERE x.survey_id = s.id AND NOT x.excluded) AS stored,
                       (SELECT count(*) FROM submission x WHERE x.survey_id = s.id AND x.missing_since IS NOT NULL AND NOT x.excluded) AS missing,
                       s.last_synced_at AS "lastSyncedAt"
                FROM survey s JOIN entity e ON e.id = s.entity_id LEFT JOIN data_source d ON d.id = s.source_id
                WHERE :root OR s.entity_id = :entity ORDER BY s.name
                """, new MapSqlParameterSource("root", u.rootUser()).addValue("entity", u.entityId()));
    }

    /** Null = unchanged; an empty consentField means the survey asks no consent; target 0 removes the target. */
    public record SurveyUpdate(Boolean enabled, Boolean restricted, Boolean aggregateOnly, Integer target, String consentField) {}

    @PutMapping("/{uid}")
    @PreAuthorize(SETUP)
    @Transactional
    public ResponseEntity<Void> update(@PathVariable String uid, @RequestBody SurveyUpdate body) {
        Managed s = managed(uid);
        jdbc.update("""
                UPDATE survey SET enabled = coalesce(:e, enabled), restricted = coalesce(:r, restricted), aggregate_only = coalesce(:a, aggregate_only),
                       target_responses = CASE WHEN :clear THEN NULL ELSE coalesce(:t, target_responses) END
                WHERE id = :id
                """, new MapSqlParameterSource("e", body.enabled()).addValue("r", body.restricted()).addValue("a", body.aggregateOnly())
                .addValue("t", body.target()).addValue("clear", body.target() != null && body.target() <= 0).addValue("id", s.id()));
        if (body.consentField() != null) {
            String field = Sql.blankToNull(body.consentField());
            if (field != null && !hasField(s.id(), field)) throw new IllegalArgumentException("The survey has no field named " + field);
            catalog.setConsentField(s.id(), field, true);
            stats.rebuild(s.id());
        }
        if (body.restricted() != null || body.aggregateOnly() != null || body.enabled() != null) {
            Map<String, Object> details = new LinkedHashMap<>();
            if (body.enabled() != null) details.put("enabled", body.enabled());
            if (body.restricted() != null) details.put("restricted", body.restricted());
            if (body.aggregateOnly() != null) details.put("aggregateOnly", body.aggregateOnly());
            audit.record(Users.current(), s.entityId(), "SURVEY_UPDATED", uid, details);
        }
        return ResponseEntity.noContent().build();
    }

    private boolean hasField(long surveyId, String name) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM survey_field WHERE survey_id = :id AND name = :n)",
                new MapSqlParameterSource("id", surveyId).addValue("n", name), Boolean.class));
    }

    @GetMapping("/{uid}/fields")
    @PreAuthorize(SETUP)
    public List<Map<String, Object>> fields(@PathVariable String uid) {
        return jdbc.queryForList("""
                SELECT name, type, label, list_name AS "listName", pii, pii_manual AS "setByAdmin" FROM survey_field
                WHERE survey_id = :id ORDER BY position
                """, Map.of("id", managed(uid).id()));
    }

    public record PrivacyConfirmation(@NotNull Set<String> personal) {}

    /**
     * The person setting up the survey states which fields are personal; until then the automatic classification is
     * only a suggestion. A field a person has confirmed as personal can afterwards only be unmarked by someone
     * allowed to see it.
     */
    @PutMapping("/{uid}/privacy")
    @PreAuthorize(SETUP)
    @Transactional
    public ResponseEntity<Void> confirmPrivacy(@PathVariable String uid, @Valid @RequestBody PrivacyConfirmation body) {
        CurrentUser u = Users.current();
        Managed s = managed(uid);
        boolean seesPersonal = access.grant(u, uid).map(AccessRules.Grant::pii).orElse(false);
        List<Map<String, Object>> fields = jdbc.queryForList("SELECT name, pii, pii_manual FROM survey_field WHERE survey_id = :id",
                Map.of("id", s.id()));
        Set<String> names = new HashSet<>();
        fields.forEach(f -> names.add((String) f.get("name")));
        if (!names.containsAll(body.personal())) throw new IllegalArgumentException("The survey's fields have changed; reload and try again");
        List<String> unmarked = new ArrayList<>();
        for (Map<String, Object> f : fields) {
            String name = (String) f.get("name");
            boolean pii = body.personal().contains(name);
            if (!pii && Boolean.TRUE.equals(f.get("pii"))) {
                if (Boolean.TRUE.equals(f.get("pii_manual")) && !seesPersonal) {
                    throw new AccessDeniedException("Only someone who may see this survey's personal information can untick "
                            + name + ", which was confirmed as personal");
                }
                unmarked.add(name);
            }
            jdbc.update("UPDATE survey_field SET pii = :pii, pii_manual = TRUE WHERE survey_id = :id AND name = :n",
                    new MapSqlParameterSource("id", s.id()).addValue("pii", pii).addValue("n", name));
        }
        jdbc.update("UPDATE survey SET privacy_confirmed_at = now(), privacy_confirmed_by = :by WHERE id = :id",
                new MapSqlParameterSource("id", s.id()).addValue("by", u.username()));
        stats.rebuild(s.id());
        audit.record(u, s.entityId(), "PRIVACY_CONFIRMED", uid, Map.of("personal", body.personal().size(), "unmarked", unmarked));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{uid}/metrics")
    @PreAuthorize(SETUP)
    public List<Map<String, Object>> metrics(@PathVariable String uid) {
        return jdbc.queryForList("SELECT metric_key AS key, label, field, kind, unit FROM survey_metric WHERE survey_id = :id ORDER BY sort_order",
                Map.of("id", managed(uid).id()));
    }

    public record MetricBody(@NotBlank @Pattern(regexp = "[a-z0-9_]{1,128}") String key, @NotBlank String label,
                             @NotBlank String field, @NotBlank @Pattern(regexp = "CATEGORY|SUM|AVG|AVG_POSITIVE|PCT_YES") String kind,
                             String unit) {}

    /** Replaces the survey's dashboard data points and regenerates its statistics. */
    @PutMapping("/{uid}/metrics")
    @PreAuthorize(SETUP)
    @Transactional
    public ResponseEntity<Void> setMetrics(@PathVariable String uid, @RequestBody List<@Valid MetricBody> body) {
        long sid = managed(uid).id();
        jdbc.update("DELETE FROM survey_metric WHERE survey_id = :sid", Map.of("sid", sid));
        int order = 0;
        for (MetricBody m : body) {
            if (m.key().equals("responses") || m.key().equals("no_consent")) throw new IllegalArgumentException("'" + m.key() + "' is a reserved key");
            String name = m.field().substring(m.field().indexOf('.') + 1);
            if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM survey_field WHERE survey_id = :id AND name = :n AND pii)",
                    new MapSqlParameterSource("id", sid).addValue("n", name), Boolean.class))) {
                throw new IllegalArgumentException(name + " holds personal information and cannot be shown on a dashboard");
            }
            jdbc.update("""
                    INSERT INTO survey_metric (survey_id, metric_key, label, field, kind, unit, sort_order)
                    VALUES (:sid, :key, :label, :field, :kind, :unit, :ord)
                    """, new MapSqlParameterSource("sid", sid).addValue("key", m.key()).addValue("label", m.label())
                    .addValue("field", m.field()).addValue("kind", m.kind()).addValue("unit", m.unit()).addValue("ord", order++));
        }
        stats.rebuild(sid);
        return ResponseEntity.noContent().build();
    }

    public record RuleBody(Long userId, String roleCode, String access, String pii, Boolean aggregateOnly) {
        RuleBody normalised() {
            return new RuleBody(userId, userId != null ? null : roleCode, Sql.blankToNull(access), Sql.blankToNull(pii), Boolean.TRUE.equals(aggregateOnly));
        }
    }

    @GetMapping("/{uid}/rules")
    @PreAuthorize(ACCESS)
    public List<RuleBody> rules(@PathVariable String uid) {
        return storedRules(managed(uid).id());
    }

    private List<RuleBody> storedRules(long sid) {
        return jdbc.query("SELECT user_id, role_code, access, pii, aggregate_only FROM survey_rule WHERE survey_id = :id ORDER BY id", Map.of("id", sid),
                (rs, i) -> new RuleBody(rs.getObject(1, Long.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5)));
    }

    /** Replaces the survey's access rules. Rules that apply to yourself cannot be changed by you. */
    @PutMapping("/{uid}/rules")
    @PreAuthorize(ACCESS)
    @Transactional
    public ResponseEntity<Void> setRules(@PathVariable String uid, @RequestBody List<RuleBody> body) {
        CurrentUser u = Users.current();
        Managed s = managed(uid);
        List<RuleBody> rules = body.stream().map(RuleBody::normalised).toList();
        if (!u.superAdmin()) {
            var mine = (java.util.function.Predicate<RuleBody>) r -> Objects.equals(r.userId(), u.userId()) || r.roleCode() != null && u.roles().contains(r.roleCode());
            if (!new HashSet<>(storedRules(s.id()).stream().filter(mine).toList()).equals(new HashSet<>(rules.stream().filter(mine).toList()))) {
                throw new AccessDeniedException("You cannot change access rules that apply to yourself");
            }
        }
        jdbc.update("DELETE FROM survey_rule WHERE survey_id = :id", Map.of("id", s.id()));
        for (RuleBody r : rules) {
            if ((r.userId() == null) == (r.roleCode() == null)) throw new IllegalArgumentException("Each rule needs a user or a role");
            if (r.access() != null && !List.of("GRANT", "DENY").contains(r.access()) || r.pii() != null && !List.of("GRANT", "DENY").contains(r.pii())) {
                throw new IllegalArgumentException("access and pii must be GRANT, DENY or empty");
            }
            var p = new MapSqlParameterSource("sid", s.id()).addValue("uid", r.userId()).addValue("role", r.roleCode())
                    .addValue("access", r.access()).addValue("pii", r.pii()).addValue("agg", r.aggregateOnly())
                    .addValue("root", u.rootUser()).addValue("entity", u.entityId());
            Boolean known = jdbc.queryForObject(r.userId() != null
                    ? "SELECT EXISTS (SELECT 1 FROM app_user WHERE id = :uid AND (:root OR entity_id = :entity))"
                    : "SELECT EXISTS (SELECT 1 FROM app_role WHERE code = :role AND (:root OR entity_id IS NULL OR entity_id = :entity))", p, Boolean.class);
            if (!Boolean.TRUE.equals(known)) throw new IllegalArgumentException("Unknown user or role in a rule");
            jdbc.update("""
                    INSERT INTO survey_rule (survey_id, user_id, role_code, access, pii, aggregate_only)
                    VALUES (:sid, :uid, :role, :access, :pii, :agg)
                    """, p);
        }
        audit.record(u, s.entityId(), "SURVEY_ACCESS", uid, Map.of("rules", rules.size()));
        return ResponseEntity.noContent().build();
    }
}
