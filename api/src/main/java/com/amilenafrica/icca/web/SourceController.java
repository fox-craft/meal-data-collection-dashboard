package com.amilenafrica.icca.web;

import com.amilenafrica.icca.access.Audit;
import com.amilenafrica.icca.security.CurrentUser;
import com.amilenafrica.icca.security.Secrets;
import com.amilenafrica.icca.security.Users;
import com.amilenafrica.icca.source.SourceException;
import com.amilenafrica.icca.source.SourceHttp;
import com.amilenafrica.icca.sync.SourceRegistry;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.*;

/** Connections to survey platforms. Credentials are write only: they are never returned. */
@RestController
@RequestMapping("/api/admin/sources")
@PreAuthorize("hasAuthority('PERM_sources:manage')")
public class SourceController {

    private final NamedParameterJdbcTemplate jdbc;
    private final SourceRegistry registry;
    private final SourceHttp http;
    private final Secrets secrets;
    private final ObjectMapper json;
    private final Audit audit;

    public SourceController(NamedParameterJdbcTemplate jdbc, SourceRegistry registry, SourceHttp http, Secrets secrets,
                            ObjectMapper json, Audit audit) {
        this.jdbc = jdbc;
        this.registry = registry;
        this.http = http;
        this.secrets = secrets;
        this.json = json;
        this.audit = audit;
    }

    @GetMapping
    public Map<String, Object> list() {
        CurrentUser u = Users.current();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT d.id, d.entity_id AS "entityId", e.name AS "entityName", d.type, d.name, d.base_url AS "baseUrl",
                       d.settings::text AS settings, (d.secret IS NOT NULL OR d.use_env_secret) AS "hasSecret", d.enabled,
                       d.last_success_at AS "lastSuccessAt", (SELECT count(*) FROM survey s WHERE s.source_id = d.id) AS surveys
                FROM data_source d JOIN entity e ON e.id = d.entity_id
                WHERE :root OR d.entity_id = :entity ORDER BY e.name, d.name
                """, new MapSqlParameterSource("root", u.rootUser()).addValue("entity", u.entityId()));
        rows.forEach(r -> r.put("settings", settings((String) r.get("settings"))));
        List<String> types = new ArrayList<>(List.of("KOBO", "ODK_CENTRAL", "SURVEY123"));
        if (registry.mockAllowed()) types.add("MOCK");
        return Map.of("sources", rows, "types", types);
    }

    private Map<String, String> settings(String s) { return json.readValue(s, new TypeReference<>() {}); }

    public record SourceBody(Long entityId, String type, String name, String baseUrl, Map<String, String> settings,
                             String secret, Boolean enabled) {}

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody SourceBody body) {
        CurrentUser u = Users.current();
        long entity = body.entityId() == null ? u.entityId() : body.entityId();
        if (!u.manages(entity)) throw new NoSuchElementException("Entity not found");
        String type = body.type() == null ? "" : body.type();
        if (!List.of("KOBO", "ODK_CENTRAL", "SURVEY123").contains(type) && !("MOCK".equals(type) && registry.mockAllowed())) {
            throw new IllegalArgumentException("Unknown platform type");
        }
        if (Sql.blankToNull(body.name()) == null) throw new IllegalArgumentException("Give the source a name");
        if (!"MOCK".equals(type)) checkUrl(body.baseUrl());
        String secret = Sql.blankToNull(body.secret());
        Long id = jdbc.queryForObject("""
                INSERT INTO data_source (entity_id, type, name, base_url, settings, secret, enabled)
                VALUES (:entity, :type, :name, :url, CAST(:settings AS jsonb), :secret, :enabled) RETURNING id
                """, new MapSqlParameterSource("entity", entity).addValue("type", type).addValue("name", body.name().trim())
                .addValue("url", Sql.blankToNull(body.baseUrl())).addValue("settings", json.writeValueAsString(body.settings() == null ? Map.of() : body.settings()))
                .addValue("secret", secret == null ? null : secrets.encrypt(secret)).addValue("enabled", !Boolean.FALSE.equals(body.enabled())), Long.class);
        audit.record(u, entity, "SOURCE_CREATED", body.name(), Map.of("type", type));
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id));
    }

    private void checkUrl(String url) {
        if (Sql.blankToNull(url) == null) throw new IllegalArgumentException("Give the server address");
        http.check(URI.create(url.trim()));
    }

    private Map<String, Object> managed(CurrentUser u, long id) {
        List<Map<String, Object>> r = jdbc.queryForList(
                "SELECT entity_id, type, name, base_url, settings::text AS settings FROM data_source WHERE id = :id", Map.of("id", id));
        if (r.isEmpty() || !u.manages(((Number) r.get(0).get("entity_id")).longValue())) throw new NoSuchElementException("Source not found");
        return r.get(0);
    }

    /** Null = unchanged. A new server address needs the credential again, so a stored one is never sent elsewhere. */
    @PutMapping("/{id}")
    public ResponseEntity<Void> update(@PathVariable long id, @RequestBody SourceBody body) {
        CurrentUser u = Users.current();
        Map<String, Object> current = managed(u, id);
        String url = body.baseUrl() == null ? null : Sql.blankToNull(body.baseUrl());
        String secret = Sql.blankToNull(body.secret());
        boolean moves = url != null && !url.equals(current.get("base_url"))
                || body.settings() != null && !Objects.equals(body.settings().get("serviceHosts"),
                        settings((String) current.get("settings")).get("serviceHosts"));
        if (moves && secret == null) throw new IllegalArgumentException("Enter the token or password again when changing where it is sent");
        if (url != null && !"MOCK".equals(current.get("type"))) checkUrl(url);
        jdbc.update("""
                UPDATE data_source SET name = coalesce(:name, name), base_url = coalesce(:url, base_url),
                       settings = coalesce(CAST(:settings AS jsonb), settings), enabled = coalesce(:enabled, enabled),
                       secret = coalesce(:secret, secret), use_env_secret = use_env_secret AND CAST(:secret AS text) IS NULL
                WHERE id = :id
                """, new MapSqlParameterSource("id", id).addValue("name", Sql.blankToNull(body.name())).addValue("url", url)
                .addValue("settings", body.settings() == null ? null : json.writeValueAsString(body.settings()))
                .addValue("enabled", body.enabled()).addValue("secret", secret == null ? null : secrets.encrypt(secret)));
        audit.record(u, ((Number) current.get("entity_id")).longValue(), "SOURCE_UPDATED", (String) current.get("name"),
                Map.of("credentialChanged", secret != null));
        return ResponseEntity.noContent().build();
    }

    /** Lists the forms, to check the address and credential. */
    @PostMapping("/{id}/test")
    public Map<String, Object> test(@PathVariable long id) {
        CurrentUser u = Users.current();
        long entity = ((Number) managed(u, id).get("entity_id")).longValue();
        SourceRegistry.Source source = jdbc.queryForObject("""
                SELECT id, entity_id, type, name, base_url, settings::text, secret, use_env_secret FROM data_source WHERE id = :id AND entity_id = :e
                """, new MapSqlParameterSource("id", id).addValue("e", entity), (rs, i) -> new SourceRegistry.Source(rs.getLong(1), rs.getLong(2),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getBoolean(8)));
        try {
            int n = registry.connector(source.type()).listForms(registry.config(source)).size();
            return Map.of("ok", true, "message", "Connected: " + n + (n == 1 ? " form found" : " forms found"));
        } catch (SourceException e) {
            return Map.of("ok", false, "message", e.getMessage());
        }
    }
}
