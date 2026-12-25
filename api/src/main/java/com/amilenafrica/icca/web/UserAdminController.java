package com.amilenafrica.icca.web;

import com.amilenafrica.icca.access.Audit;
import com.amilenafrica.icca.rbac.IdentityAdmin;
import com.amilenafrica.icca.rbac.RbacService;
import com.amilenafrica.icca.rbac.UserAccounts;
import com.amilenafrica.icca.security.CurrentUser;
import com.amilenafrica.icca.security.Users;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

/** Users, roles and permissions. Entity administrators work inside their entity; the parent entity manages all. */
@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasAuthority('PERM_users:manage')")
public class UserAdminController {

    private final NamedParameterJdbcTemplate jdbc;
    private final RbacService rbac;
    private final UserAccounts accounts;
    private final IdentityAdmin identity;
    private final Audit audit;

    public UserAdminController(NamedParameterJdbcTemplate jdbc, RbacService rbac, UserAccounts accounts, IdentityAdmin identity, Audit audit) {
        this.jdbc = jdbc;
        this.rbac = rbac;
        this.accounts = accounts;
        this.identity = identity;
        this.audit = audit;
    }

    private static MapSqlParameterSource scope(CurrentUser u) {
        return new MapSqlParameterSource("root", u.rootUser()).addValue("entity", u.entityId());
    }

    // ------------------------------------------------------------------ users

    @GetMapping("/users")
    public Map<String, Object> users() {
        List<Map<String, Object>> rows = Sql.arrays(jdbc.queryForList("""
                SELECT u.id, u.username, u.email, u.full_name AS "fullName", u.unit, u.active, u.is_super AS "superAdmin",
                       u.pii_access AS "piiAccess", u.aggregate_only AS "aggregateOnly", u.entity_id AS "entityId", e.name AS "entityName",
                       (u.subject IS NULL) AS pending, u.last_login_at AS "lastLoginAt",
                       coalesce(array_agg(ur.role_code ORDER BY ur.role_code) FILTER (WHERE ur.role_code IS NOT NULL), '{}') AS roles
                FROM app_user u
                LEFT JOIN user_role ur ON ur.user_id = u.id
                LEFT JOIN entity e ON e.id = u.entity_id
                WHERE :root OR u.entity_id = :entity
                GROUP BY u.id, e.name ORDER BY u.username
                """, scope(Users.current())));
        return Map.of("users", rows, "canCreateLogins", identity.available());
    }

    public record CreateUser(@NotBlank String username, String email, String fullName, String temporaryPassword,
                             Long entityId, List<String> roles, String unit) {}

    @PostMapping("/users")
    @Transactional
    public ResponseEntity<Map<String, Object>> create(@Valid @RequestBody CreateUser body) {
        CurrentUser actor = Users.current();
        long entity = body.entityId() == null ? actor.entityId() : body.entityId();
        requireEntity(actor, entity);
        long id = accounts.create(actor, entity, new UserAccounts.NewUser(body.username(), Sql.blankToNull(body.email()),
                Sql.blankToNull(body.fullName()), body.temporaryPassword()), body.roles() == null ? List.of() : body.roles(), body.unit());
        audit.record(actor, entity, "USER_CREATED", body.username(), Map.of("roles", body.roles() == null ? List.of() : body.roles()));
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id));
    }

    private void requireEntity(CurrentUser actor, long entity) {
        if (!actor.manages(entity) || !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM entity WHERE id = :id)", Map.of("id", entity), Boolean.class))) {
            throw new NoSuchElementException("Entity not found");
        }
    }

    /** Null = leave unchanged; an empty string clears unit and piiAccess. */
    public record UserUpdate(List<String> roles, String unit, Boolean active, String piiAccess, Boolean aggregateOnly, Long entityId) {}

    @PutMapping("/users/{id}")
    @Transactional
    public ResponseEntity<Void> update(@PathVariable long id, @RequestBody UserUpdate body) {
        CurrentUser actor = Users.current();
        List<Map<String, Object>> found = jdbc.queryForList(
                "SELECT subject, username, entity_id, is_super, unit, active, pii_access, aggregate_only FROM app_user WHERE id = :id", Map.of("id", id));
        if (found.isEmpty()) throw new NoSuchElementException("User not found");
        Map<String, Object> target = found.get(0);
        Long entity = target.get("entity_id") == null ? null : ((Number) target.get("entity_id")).longValue();
        if (!actor.manages(entity)) throw new NoSuchElementException("User not found");
        boolean self = id == actor.userId(), superTarget = Boolean.TRUE.equals(target.get("is_super"));

        String unit = body.unit() == null ? (String) target.get("unit") : Sql.blankToNull(body.unit());
        if (unit != null) unit = unit.toLowerCase(Locale.ROOT);
        String pii = body.piiAccess() == null ? (String) target.get("pii_access") : Sql.blankToNull(body.piiAccess());
        if (pii != null && !List.of("GRANT", "DENY").contains(pii)) throw new IllegalArgumentException("piiAccess must be GRANT, DENY or empty");
        boolean active = body.active() == null ? Boolean.TRUE.equals(target.get("active")) : body.active();
        boolean aggregate = body.aggregateOnly() == null ? Boolean.TRUE.equals(target.get("aggregate_only")) : body.aggregateOnly();
        Long newEntity = body.entityId() == null ? entity : body.entityId();
        Set<String> currentRoles = new HashSet<>(jdbc.queryForList("SELECT role_code FROM user_role WHERE user_id = :id", Map.of("id", id), String.class));
        boolean rolesChange = body.roles() != null && !currentRoles.equals(new HashSet<>(body.roles()));
        boolean entityChange = !Objects.equals(entity, newEntity);

        if (superTarget) {
            if (!self) throw new AccessDeniedException("The super administrator account can only be changed by its owner");
            if (!active || entityChange) throw new AccessDeniedException("The super administrator cannot be deactivated or moved");
        }
        boolean accessChange = rolesChange || !Objects.equals(pii, target.get("pii_access"))
                || aggregate != Boolean.TRUE.equals(target.get("aggregate_only")) || !Objects.equals(unit, target.get("unit"));
        if (self && !actor.superAdmin() && (accessChange || entityChange || !active)) {
            throw new AccessDeniedException("You cannot change your own access; ask another administrator");
        }
        if (entityChange) {
            if (!actor.rootUser()) throw new AccessDeniedException("Only the parent entity can move users");
            requireEntity(actor, newEntity);
        }
        if (body.roles() != null && newEntity != null) accounts.checkRoles(newEntity, body.roles());

        jdbc.update("UPDATE app_user SET unit = :unit, active = :active, pii_access = :pii, aggregate_only = :agg, entity_id = :entity WHERE id = :id",
                new MapSqlParameterSource("unit", unit).addValue("active", active).addValue("pii", pii)
                        .addValue("agg", aggregate).addValue("entity", newEntity).addValue("id", id));
        accounts.setRoles(id, body.roles());
        Map<String, Object> details = new LinkedHashMap<>();
        if (rolesChange) details.put("roles", body.roles());
        details.put("active", active);
        details.put("aggregateOnly", aggregate);
        details.put("piiAccess", pii == null ? "by role" : pii);
        details.put("unit", unit == null ? "" : unit);
        audit.record(actor, newEntity, "USER_UPDATED", (String) target.get("username"), details);
        rbac.evict((String) target.get("subject"));
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------------------ roles and permissions

    @GetMapping("/permissions")
    public List<Map<String, Object>> permissions() {
        return jdbc.getJdbcTemplate().queryForList("SELECT code, description FROM app_permission ORDER BY code");
    }

    @GetMapping("/roles")
    public List<Map<String, Object>> roles() {
        return Sql.arrays(jdbc.queryForList("""
                SELECT r.code, r.name, r.description, r.keycloak_role AS "keycloakRole", r.system_role AS "systemRole",
                       r.entity_id AS "entityId", e.name AS "entityName", r.requires_unit AS "requiresUnit",
                       (:root OR r.entity_id = :entity) AS editable,
                       coalesce(array_agg(rp.permission_code ORDER BY rp.permission_code) FILTER (WHERE rp.permission_code IS NOT NULL), '{}') AS permissions
                FROM app_role r LEFT JOIN role_permission rp ON rp.role_code = r.code LEFT JOIN entity e ON e.id = r.entity_id
                WHERE :root OR r.entity_id IS NULL OR r.entity_id = :entity
                GROUP BY r.code, e.name ORDER BY r.name
                """, scope(Users.current())));
    }

    public record RoleBody(@NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{1,63}") String code, @NotBlank String name,
                           String description, String keycloakRole, List<String> permissions, Long entityId, Boolean requiresUnit) {}

    @PostMapping("/roles")
    @Transactional
    public ResponseEntity<Void> createRole(@Valid @RequestBody RoleBody body) {
        CurrentUser actor = Users.current();
        Long entity = actor.rootUser() ? body.entityId() : actor.entityId();
        int n = jdbc.update("""
                INSERT INTO app_role (code, name, description, keycloak_role, entity_id, requires_unit)
                VALUES (:code, :name, :d, :kc, :entity, :unit) ON CONFLICT DO NOTHING
                """, new MapSqlParameterSource("code", body.code()).addValue("name", body.name()).addValue("d", body.description())
                .addValue("kc", actor.rootUser() ? Sql.blankToNull(body.keycloakRole()) : null)
                .addValue("entity", entity).addValue("unit", Boolean.TRUE.equals(body.requiresUnit())));
        if (n == 0) return ResponseEntity.status(HttpStatus.CONFLICT).build();
        setPermissions(actor, body.code(), body.permissions());
        audit.record(actor, entity, "ROLE_CREATED", body.code(), Map.of("permissions", body.permissions() == null ? List.of() : body.permissions()));
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    /** The entity of the role (null when shared), after checking the user may change it. */
    private Long editableRole(CurrentUser actor, String code) {
        List<Map<String, Object>> r = jdbc.queryForList("SELECT entity_id FROM app_role WHERE code = :c", Map.of("c", code));
        if (r.isEmpty()) throw new NoSuchElementException("Role not found");
        Long entity = r.get(0).get("entity_id") == null ? null : ((Number) r.get(0).get("entity_id")).longValue();
        if (!actor.rootUser() && !Objects.equals(entity, actor.entityId())) {
            throw new AccessDeniedException("Shared roles can only be changed by the parent entity");
        }
        return entity;
    }

    @PutMapping("/roles/{code}")
    @Transactional
    public ResponseEntity<Void> updateRole(@PathVariable String code, @Valid @RequestBody RoleBody body) {
        CurrentUser actor = Users.current();
        Long entity = editableRole(actor, code);
        if ("ADMIN".equals(code) && body.permissions() != null
                && !body.permissions().containsAll(List.of("users:manage", "entities:manage"))) {
            throw new IllegalArgumentException("The administrator role must keep user and entity management");
        }
        jdbc.update("""
                UPDATE app_role SET name = :name, description = :d, requires_unit = coalesce(:unit, requires_unit),
                       keycloak_role = CASE WHEN :root THEN :kc ELSE keycloak_role END WHERE code = :code
                """, new MapSqlParameterSource("code", code).addValue("name", body.name()).addValue("d", body.description())
                .addValue("unit", body.requiresUnit()).addValue("root", actor.rootUser()).addValue("kc", Sql.blankToNull(body.keycloakRole())));
        setPermissions(actor, code, body.permissions());
        audit.record(actor, entity, "ROLE_UPDATED", code, Map.of("permissions", body.permissions() == null ? List.of() : body.permissions()));
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/roles/{code}")
    @Transactional
    public ResponseEntity<Void> deleteRole(@PathVariable String code) {
        CurrentUser actor = Users.current();
        Long entity = editableRole(actor, code);
        int n = jdbc.update("DELETE FROM app_role WHERE code = :c AND NOT system_role", Map.of("c", code));
        if (n == 0) throw new IllegalArgumentException("Built-in roles cannot be deleted");
        audit.record(actor, entity, "ROLE_DELETED", code, Map.of());
        rbac.evict(null);
        return ResponseEntity.noContent().build();
    }

    private void setPermissions(CurrentUser actor, String role, List<String> perms) {
        if (perms == null) return;
        if (!actor.rootUser() && perms.contains("entities:manage")) {
            throw new AccessDeniedException("Only the parent entity can grant entity management");
        }
        boolean hadPii = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM role_permission WHERE role_code = :r AND permission_code = 'pii:read')", Map.of("r", role), Boolean.class));
        if (!actor.superAdmin() && !hadPii && perms.contains("pii:read") && actor.roles().contains(role)) {
            throw new AccessDeniedException("You cannot give a role you hold access to personal information");
        }
        jdbc.update("DELETE FROM role_permission WHERE role_code = :r", Map.of("r", role));
        for (String p : new LinkedHashSet<>(perms)) {
            jdbc.update("INSERT INTO role_permission (role_code, permission_code) SELECT :r, code FROM app_permission WHERE code = :p",
                    new MapSqlParameterSource("r", role).addValue("p", p));
        }
        rbac.evict(null);
    }
}
