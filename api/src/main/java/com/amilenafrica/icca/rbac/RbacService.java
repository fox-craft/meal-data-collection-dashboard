package com.amilenafrica.icca.rbac;

import com.amilenafrica.icca.security.CurrentUser;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Permissions engine. Identity comes from the Keycloak token; the platform decides entity, roles and data scope.
 * Effective roles are the roles linked to the user's Keycloak roles plus roles assigned in the platform, limited
 * to shared roles and roles of the user's own entity.
 */
@Service
public class RbacService {

    private static final Duration CACHE_TTL = Duration.ofSeconds(60);
    /** What the super administrator keeps whatever happens to roles. Personal information is deliberately not included. */
    private static final Set<String> SUPER_ADMIN = Set.of("overview:read", "survey:read", "submissions:read", "map:read",
            "data:sensitive", "data:restricted", "sync:run", "surveys:manage", "users:manage", "entities:manage",
            "sources:manage", "audit:read");

    private final NamedParameterJdbcTemplate jdbc;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(CurrentUser user, Instant expires, Set<String> tokenRoles) {}

    public RbacService(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Returns null when the user or their entity is disabled. */
    public CurrentUser resolve(Jwt jwt) {
        String sub = jwt.getSubject();
        Set<String> tokenRoles = tokenRoles(jwt);
        Cached c = cache.get(sub);
        if (c != null && c.expires().isAfter(Instant.now()) && c.tokenRoles().equals(tokenRoles)) return c.user();

        String username = firstNonBlank(jwt.getClaimAsString("preferred_username"), sub);
        String fullName = firstNonBlank(jwt.getClaimAsString("name"), username);
        var p = new MapSqlParameterSource("sub", sub).addValue("username", username).addValue("name", fullName)
                .addValue("email", jwt.getClaimAsString("email"))
                .addValue("roles", tokenRoles.isEmpty() ? List.of("-") : tokenRoles);
        provision(p);
        Map<String, Object> row = jdbc.queryForMap("""
                UPDATE app_user u SET username = :username, full_name = :name, email = coalesce(:email, email), last_login_at = now()
                WHERE subject = :sub
                RETURNING id, active, unit, entity_id, is_super, pii_access, aggregate_only,
                    (SELECT e.active FROM entity e WHERE e.id = u.entity_id) AS entity_active,
                    (SELECT e.parent_id IS NULL FROM entity e WHERE e.id = u.entity_id) AS root
                """, p);
        long userId = ((Number) row.get("id")).longValue();
        if (!Boolean.TRUE.equals(row.get("active")) || Boolean.FALSE.equals(row.get("entity_active"))) { cache.remove(sub); return null; }

        Long entityId = row.get("entity_id") == null ? null : ((Number) row.get("entity_id")).longValue();
        boolean root = Boolean.TRUE.equals(row.get("root")), superAdmin = Boolean.TRUE.equals(row.get("is_super"));

        Set<String> roles = new TreeSet<>();
        Set<String> perms = new TreeSet<>();
        boolean[] unitRequired = {false};
        if (entityId != null) {
            jdbc.query("""
                    SELECT r.code, r.requires_unit FROM app_role r
                    WHERE (r.entity_id IS NULL OR r.entity_id = :entity)
                      AND (r.keycloak_role IN (:roles) OR EXISTS (SELECT 1 FROM user_role ur WHERE ur.role_code = r.code AND ur.user_id = :uid))
                    """, p.addValue("entity", entityId).addValue("uid", userId), rs -> {
                roles.add(rs.getString(1));
                unitRequired[0] |= rs.getBoolean(2);
            });
            if (!roles.isEmpty()) {
                perms.addAll(jdbc.queryForList("SELECT permission_code FROM role_permission WHERE role_code IN (:roles)",
                        new MapSqlParameterSource("roles", roles), String.class));
            }
        }
        if (superAdmin) {
            perms.addAll(SUPER_ADMIN);
            perms.remove("aggregate-only");
        }
        if (!root) perms.remove("entities:manage");

        String unit = (String) row.get("unit");
        // an optional token claim can only narrow what the user sees
        String claim = firstNonBlank(jwt.getClaimAsString("unit"), jwt.getClaimAsString("conservancy"));
        if ((unit == null || unit.isBlank()) && claim != null && !claim.isBlank() && !superAdmin) unit = claim.toLowerCase(Locale.ROOT);

        CurrentUser user = new CurrentUser(userId, sub, username, fullName, jwt.getClaimAsString("email"),
                Collections.unmodifiableSet(roles), Collections.unmodifiableSet(perms), unit, entityId, root, superAdmin,
                (String) row.get("pii_access"), Boolean.TRUE.equals(row.get("aggregate_only")), unitRequired[0] && !superAdmin);
        cache.put(sub, new Cached(user, Instant.now().plus(CACHE_TTL), tokenRoles));
        return user;
    }

    /**
     * First sign-in: take over the account an administrator prepared under this username. Otherwise add one,
     * belonging to the parent entity only if Keycloak already gives the person a platform role.
     */
    private void provision(MapSqlParameterSource p) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM app_user WHERE subject = :sub)", p, Boolean.class))) return;
        int bound = jdbc.update("UPDATE app_user SET subject = :sub WHERE subject IS NULL AND lower(username) = lower(:username)", p);
        if (bound > 0) return;
        jdbc.update("""
                INSERT INTO app_user (subject, username, full_name, email, entity_id)
                VALUES (:sub, :username, :name, :email,
                        (SELECT id FROM entity WHERE parent_id IS NULL
                           AND EXISTS (SELECT 1 FROM app_role WHERE entity_id IS NULL AND keycloak_role IN (:roles))))
                ON CONFLICT (subject) DO NOTHING
                """, p);
    }

    public void evict(String subject) { if (subject == null) cache.clear(); else cache.remove(subject); }

    /** Realm roles (realm_access.roles) and roles of the configured clients (resource_access.*.roles). */
    static Set<String> tokenRoles(Jwt jwt) {
        Set<String> out = new TreeSet<>();
        Object realm = jwt.getClaims().get("realm_access");
        if (realm instanceof Map<?, ?> m && m.get("roles") instanceof Collection<?> rs) rs.forEach(r -> out.add(String.valueOf(r)));
        Object resource = jwt.getClaims().get("resource_access");
        if (resource instanceof Map<?, ?> clients) {
            for (Object v : clients.values()) {
                if (v instanceof Map<?, ?> cm && cm.get("roles") instanceof Collection<?> rs) rs.forEach(r -> out.add(String.valueOf(r)));
            }
        }
        return out;
    }

    private static String firstNonBlank(String a, String b) { return a != null && !a.isBlank() ? a : b; }
}
