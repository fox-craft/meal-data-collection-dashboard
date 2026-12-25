package com.amilenafrica.icca.rbac;

import com.amilenafrica.icca.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/** Adds accounts to an entity, creating the Keycloak login when the platform is allowed to. */
@Service
public class UserAccounts {

    public record NewUser(String username, String email, String fullName, String temporaryPassword) {}

    private final NamedParameterJdbcTemplate jdbc;
    private final IdentityAdmin identity;
    private final RbacService rbac;

    public UserAccounts(NamedParameterJdbcTemplate jdbc, IdentityAdmin identity, RbacService rbac) {
        this.jdbc = jdbc;
        this.identity = identity;
        this.rbac = rbac;
    }

    public long create(CurrentUser actor, long entityId, NewUser u, Collection<String> roles, String unit) {
        String username = u.username() == null ? "" : u.username().trim().toLowerCase(Locale.ROOT);
        if (!username.matches("[a-z0-9._@+-]{3,128}")) {
            throw new IllegalArgumentException("The username needs 3 or more letters, digits or . _ @ + -");
        }
        checkRoles(entityId, roles);
        // someone who signed in before being added has an account that belongs to no entity yet
        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT id, subject, entity_id FROM app_user WHERE lower(username) = :u ORDER BY (entity_id IS NULL), id", Map.of("u", username));
        if (!existing.isEmpty()) {
            Map<String, Object> e = existing.get(0);
            if (!actor.rootUser() || existing.stream().anyMatch(x -> x.get("entity_id") != null)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "That username is already in use");
            }
            long id = ((Number) e.get("id")).longValue();
            jdbc.update("UPDATE app_user SET entity_id = :entity, unit = :unit WHERE id = :id",
                    new MapSqlParameterSource("id", id).addValue("entity", entityId).addValue("unit", unitCode(unit)));
            setRoles(id, roles);
            rbac.evict((String) e.get("subject"));
            return id;
        }

        String subject = null;
        if (identity.available()) {
            if (u.temporaryPassword() == null || u.temporaryPassword().isBlank()) {
                throw new IllegalArgumentException("Set a temporary password for the new login");
            }
            subject = identity.createUser(username, u.email(), u.fullName(), u.temporaryPassword()).orElse(null);
            // an existing Keycloak account may only be adopted by the parent entity, or one entity could claim another's person
            if (subject == null && !actor.rootUser()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A login with that username or email already exists");
            }
        } else if (!actor.rootUser()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This deployment cannot create logins; ask an administrator of the parent entity to add the user");
        }

        long id = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO app_user (subject, username, email, full_name, entity_id, unit)
                VALUES (:sub, :u, :email, :name, :entity, :unit) RETURNING id
                """, new MapSqlParameterSource("sub", subject).addValue("u", username).addValue("email", u.email())
                .addValue("name", u.fullName()).addValue("entity", entityId)
                .addValue("unit", unitCode(unit)), Long.class));
        setRoles(id, roles);
        return id;
    }

    private static String unitCode(String unit) { return unit == null || unit.isBlank() ? null : unit.toLowerCase(Locale.ROOT); }

    /** Roles must be shared ones or belong to the user's entity. */
    public void checkRoles(long entityId, Collection<String> roles) {
        if (roles == null) return;
        for (String r : roles) {
            if (!Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM app_role WHERE code = :r AND (entity_id IS NULL OR entity_id = :e))",
                    new MapSqlParameterSource("r", r).addValue("e", entityId), Boolean.class))) {
                throw new IllegalArgumentException("Role " + r + " cannot be used in this entity");
            }
        }
    }

    public void setRoles(long userId, Collection<String> roles) {
        if (roles == null) return;
        jdbc.update("DELETE FROM user_role WHERE user_id = :id", Map.of("id", userId));
        for (String r : new LinkedHashSet<>(roles)) {
            jdbc.update("INSERT INTO user_role (user_id, role_code) VALUES (:id, :r)", new MapSqlParameterSource("id", userId).addValue("r", r));
        }
    }
}
