package com.amilenafrica.icca.security;

import java.util.Objects;
import java.util.Set;

/**
 * The authenticated user as the platform sees them: identity from Keycloak; entity, roles, permissions and data
 * scope from the platform's own permissions engine.
 *
 * @param entityId     the entity the user belongs to; null until an administrator adds the account
 * @param piiAccess    user level override for personal information: GRANT, DENY or null
 * @param unitRequired a role of the user only allows data of the unit set on the account
 */
public record CurrentUser(long userId, String subject, String username, String fullName, String email,
                          Set<String> roles, Set<String> permissions, String unit, Long entityId, boolean rootUser,
                          boolean superAdmin, String piiAccess, boolean aggregateOnlyFlag, boolean unitRequired) {

    public static final String NO_UNIT = "__none__";

    public boolean can(String permission) { return permissions.contains(permission); }

    /** No access to individual submissions or response points anywhere. The super administrator is exempt. */
    public boolean aggregateOnly() { return !superAdmin && (aggregateOnlyFlag || can("aggregate-only")); }

    /** The unit all reads are limited to, or null for no limit. A required but unset unit matches nothing. */
    public String unitScope() {
        if (unit != null && !unit.isBlank()) return unit;
        return unitRequired ? NO_UNIT : null;
    }

    /** May administer things belonging to that entity (the permission itself is checked separately). */
    public boolean manages(Long entity) { return rootUser || (entityId != null && Objects.equals(entityId, entity)); }
}
