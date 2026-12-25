package com.amilenafrica.icca.web;

import com.amilenafrica.icca.access.Audit;
import com.amilenafrica.icca.rbac.RbacService;
import com.amilenafrica.icca.rbac.UserAccounts;
import com.amilenafrica.icca.security.CurrentUser;
import com.amilenafrica.icca.security.Users;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Entities (tenants). The parent entity creates them, each with its own standard administrator. */
@RestController
@RequestMapping("/api/admin/entities")
@PreAuthorize("hasAuthority('PERM_users:manage')")
public class EntityController {

    private final NamedParameterJdbcTemplate jdbc;
    private final UserAccounts accounts;
    private final RbacService rbac;
    private final Audit audit;

    public EntityController(NamedParameterJdbcTemplate jdbc, UserAccounts accounts, RbacService rbac, Audit audit) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.rbac = rbac;
        this.audit = audit;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        CurrentUser u = Users.current();
        return jdbc.queryForList("""
                SELECT e.id, e.code, e.name, e.parent_id IS NULL AS root, e.active, e.unit_label AS "unitLabel", e.unit_field AS "unitField",
                       e.pii_hidden AS "piiHidden",
                       (SELECT count(*) FROM app_user x WHERE x.entity_id = e.id) AS users,
                       (SELECT count(*) FROM survey s WHERE s.entity_id = e.id) AS surveys
                FROM entity e WHERE :root OR e.id = :entity ORDER BY e.parent_id NULLS FIRST, e.name
                """, new MapSqlParameterSource("root", u.rootUser()).addValue("entity", u.entityId()));
    }

    public record NewEntity(@NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{1,63}") String code, @NotBlank String name,
                            String unitLabel, String unitField, @NotNull UserAccounts.NewUser admin) {}

    @PostMapping
    @PreAuthorize("hasAuthority('PERM_entities:manage')")
    @Transactional
    public ResponseEntity<Map<String, Object>> create(@Valid @RequestBody NewEntity body) {
        CurrentUser u = Users.current();
        Long id = jdbc.queryForObject("""
                INSERT INTO entity (code, name, parent_id, unit_label, unit_field)
                VALUES (:code, :name, (SELECT id FROM entity WHERE parent_id IS NULL), coalesce(:label, 'Area'), coalesce(:field, 'area'))
                RETURNING id
                """, new MapSqlParameterSource("code", body.code()).addValue("name", body.name())
                .addValue("label", Sql.blankToNull(body.unitLabel())).addValue("field", Sql.blankToNull(body.unitField())), Long.class);
        accounts.create(u, Objects.requireNonNull(id), body.admin(), List.of("ADMIN"), null);
        audit.record(u, id, "ENTITY_CREATED", body.code(), Map.of("administrator", String.valueOf(body.admin().username())));
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id));
    }

    public record EntityUpdate(String name, String unitLabel, String unitField, Boolean piiHidden, Boolean active) {}

    @PutMapping("/{id}")
    @Transactional
    public ResponseEntity<Void> update(@PathVariable long id, @RequestBody EntityUpdate body) {
        CurrentUser u = Users.current();
        List<Boolean> root = jdbc.queryForList("SELECT parent_id IS NULL FROM entity WHERE id = :id", Map.of("id", id), Boolean.class);
        if (root.isEmpty() || !u.manages(id)) throw new NoSuchElementException("Entity not found");
        if (body.active() != null) {
            if (!u.can("entities:manage")) throw new AccessDeniedException("Only the parent entity can activate or deactivate entities");
            if (root.get(0) && !body.active()) throw new IllegalArgumentException("The parent entity cannot be deactivated");
        }
        jdbc.update("""
                UPDATE entity SET name = coalesce(:name, name), unit_label = coalesce(:label, unit_label),
                       unit_field = coalesce(:field, unit_field), pii_hidden = coalesce(:hidden, pii_hidden), active = coalesce(:active, active)
                WHERE id = :id
                """, new MapSqlParameterSource("id", id).addValue("name", Sql.blankToNull(body.name()))
                .addValue("label", Sql.blankToNull(body.unitLabel())).addValue("field", Sql.blankToNull(body.unitField()))
                .addValue("hidden", body.piiHidden()).addValue("active", body.active()));
        Map<String, Object> details = new LinkedHashMap<>();
        if (body.piiHidden() != null) details.put("piiHidden", body.piiHidden());
        if (body.active() != null) details.put("active", body.active());
        audit.record(u, id, "ENTITY_UPDATED", "entity " + id, details);
        rbac.evict(null);
        return ResponseEntity.noContent().build();
    }
}
