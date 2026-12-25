package com.amilenafrica.icca.rbac;

import com.amilenafrica.icca.config.AppProperties;
import com.amilenafrica.icca.stats.StatsService;
import com.amilenafrica.icca.sync.SurveyCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

/** Prepares a new or upgraded deployment: parent entity name, super administrator, first source, statistics. */
@Component
public class Bootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(Bootstrap.class);

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AppProperties app;
    private final IdentityAdmin identity;
    private final SurveyCatalog catalog;
    private final StatsService stats;
    private final ObjectMapper json;
    private volatile boolean superAdminLoginDone;

    public Bootstrap(NamedParameterJdbcTemplate jdbc, TransactionTemplate tx, AppProperties app, IdentityAdmin identity,
                     SurveyCatalog catalog, StatsService stats, ObjectMapper json) {
        this.jdbc = jdbc; this.tx = tx; this.app = app; this.identity = identity;
        this.catalog = catalog; this.stats = stats; this.json = json;
    }

    @Override
    public void run(ApplicationArguments args) {
        rootEntityName();
        superAdmin();
        superAdminLogin();
        defaultSource();
        upgradedSurveys();
    }

    private void rootEntityName() {
        var b = app.bootstrap();
        if (b != null && b.rootEntityName() != null && !b.rootEntityName().isBlank()) {
            jdbc.update("UPDATE entity SET name = :n WHERE parent_id IS NULL", Map.of("n", b.rootEntityName()));
        }
    }

    private void superAdmin() {
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM app_user WHERE is_super)", Map.of(), Boolean.class))) return;
        var b = app.bootstrap();
        String username = b == null || b.superAdminUsername() == null || b.superAdminUsername().isBlank() ? "super.admin" : b.superAdminUsername();
        var p = new MapSqlParameterSource("u", username).addValue("email", b == null ? null : b.superAdminEmail());
        tx.executeWithoutResult(s -> {
            List<Long> existing = jdbc.queryForList("SELECT id FROM app_user WHERE lower(username) = lower(:u) ORDER BY last_login_at DESC NULLS LAST LIMIT 1", p, Long.class);
            long id = existing.isEmpty()
                    ? jdbc.queryForObject("""
                        INSERT INTO app_user (username, full_name, email, is_super, entity_id)
                        VALUES (:u, 'Super Administrator', :email, TRUE, (SELECT id FROM entity WHERE parent_id IS NULL)) RETURNING id
                        """, p, Long.class)
                    : existing.get(0);
            jdbc.update("UPDATE app_user SET is_super = TRUE, active = TRUE, entity_id = (SELECT id FROM entity WHERE parent_id IS NULL) WHERE id = :id",
                    Map.of("id", id));
            jdbc.update("INSERT INTO user_role (user_id, role_code) VALUES (:id, 'ADMIN') ON CONFLICT DO NOTHING", Map.of("id", id));
        });
        log.info("Super administrator account: {}", username);
    }

    /**
     * Creates the Keycloak login if the realm does not have it (a realm imported before the super administrator
     * existed). Retried every minute until Keycloak has answered, as it usually starts after the API.
     */
    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    void superAdminLogin() {
        var b = app.bootstrap();
        if (superAdminLoginDone || !identity.available() || b == null || b.superAdminPassword() == null || b.superAdminPassword().isBlank()) return;
        jdbc.queryForList("SELECT username FROM app_user WHERE is_super AND subject IS NULL", Map.of(), String.class).forEach(username -> {
            try {
                identity.createUser(username, b.superAdminEmail(), "Super Administrator", b.superAdminPassword())
                        .ifPresent(sub -> jdbc.update("UPDATE app_user SET subject = :s WHERE is_super AND subject IS NULL", Map.of("s", sub)));
                superAdminLoginDone = true;
            } catch (RuntimeException e) {
                log.warn("Could not create the super administrator's Keycloak login (will retry): {}", e.getMessage());
            }
        });
    }

    private void defaultSource() {
        var d = app.defaultSource();
        if (d == null || jdbc.queryForObject("SELECT count(*) FROM data_source", Map.of(), Integer.class) > 0) return;
        String type = d.normalisedType();
        if (!List.of("KOBO", "ODK_CENTRAL", "SURVEY123", "MOCK").contains(type)) {
            log.error("Unknown default source type '{}'", type);
            return;
        }
        boolean mock = "MOCK".equals(type);
        if (!mock && (d.token() == null || d.token().isBlank())) {
            log.warn("No survey source yet: set KOBO_URL and KOBO_TOKEN, or add a source under Administration > Sources");
            return;
        }
        Map<String, String> settings = d.includeIds() == null || d.includeIds().isBlank() ? Map.of() : Map.of("includeIds", d.includeIds());
        String name = switch (type) { case "MOCK" -> "Demo data"; case "ODK_CENTRAL" -> "ODK Central"; case "SURVEY123" -> "Survey123"; default -> "KoboToolbox"; };
        jdbc.update("""
                INSERT INTO data_source (entity_id, type, name, base_url, settings, use_env_secret)
                VALUES ((SELECT id FROM entity WHERE parent_id IS NULL), :type, :name, :url, CAST(:settings AS jsonb), :env)
                """, new MapSqlParameterSource("type", type).addValue("name", name).addValue("url", mock ? null : d.url())
                .addValue("settings", json.writeValueAsString(settings)).addValue("env", !mock));
        if (mock) log.warn("MOCK mode: the demo source serves bundled forms with synthetic submissions");
    }

    /** After an upgrade the statistics tables are empty: classify the stored fields and rebuild without waiting for a sync. */
    private void upgradedSurveys() {
        List<Long> ids = jdbc.queryForList("""
                SELECT s.id FROM survey s WHERE EXISTS (SELECT 1 FROM submission x WHERE x.survey_id = s.id AND NOT x.excluded)
                  AND NOT EXISTS (SELECT 1 FROM stat_day d WHERE d.survey_id = s.id)
                """, Map.of(), Long.class);
        for (Long id : ids) {
            tx.executeWithoutResult(s -> { catalog.reclassify(id); stats.rebuild(id); });
        }
    }
}
