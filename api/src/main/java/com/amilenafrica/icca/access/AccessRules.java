package com.amilenafrica.icca.access;

import com.amilenafrica.icca.security.CurrentUser;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What one user may do with one survey. Pure logic, so it can be tested on its own.
 *
 * <ul>
 * <li>A user sees surveys of their entity (users of the parent entity: of every entity); restricted surveys need
 *     data:restricted. A survey rule can grant or deny a single survey; the user's own rule beats role rules,
 *     and among role rules a denial wins.</li>
 * <li>Aggregate-only (from a permission, the user, a rule or the survey) blocks individual submissions and map
 *     points. The survey wide flag does not apply to those who may see its personal information.</li>
 * <li>Personal information is hidden unless granted. pii:read only covers surveys of the user's own entity;
 *     hiding at platform or entity level beats every grant, and a denial beats a grant.</li>
 * </ul>
 */
public final class AccessRules {
    private AccessRules() {}

    public record SurveyRow(long id, String uid, long entityId, boolean restricted, boolean aggregateOnly, boolean piiHidden) {}

    /** A survey rule that applies to the user: their own ({@code forUser}) or one of their roles. */
    public record Rule(boolean forUser, String access, String pii, boolean aggregateOnly) {}

    public record Grant(long surveyId, String uid, long entityId, boolean aggregateOnly, boolean raw, boolean pii) {}

    public static Optional<Grant> resolve(CurrentUser u, SurveyRow s, List<Rule> rules) {
        if (u.entityId() == null) return Optional.empty();
        Rule own = rules.stream().filter(Rule::forUser).findFirst().orElse(null);
        List<Rule> roles = rules.stream().filter(r -> !r.forUser()).toList();

        String access = own != null && own.access() != null ? own.access()
                : strongest(roles.stream().map(Rule::access).filter(Objects::nonNull).toList());
        if ("DENY".equals(access) && !u.superAdmin()) return Optional.empty();
        boolean inScope = u.rootUser() || Objects.equals(u.entityId(), s.entityId());
        boolean byDefault = inScope && (!s.restricted() || u.can("data:restricted"));
        if (!"GRANT".equals(access) && !byDefault) return Optional.empty();

        String userPii = own == null ? null : own.pii();
        String rolePii = strongest(roles.stream().map(Rule::pii).filter(Objects::nonNull).toList());
        boolean ownEntity = Objects.equals(u.entityId(), s.entityId());
        boolean pii;
        if (s.piiHidden() || "DENY".equals(u.piiAccess()) || "DENY".equals(userPii)) pii = false;
        else if ("GRANT".equals(userPii)) pii = true;
        else if (rolePii != null) pii = "GRANT".equals(rolePii);
        else pii = ownEntity && ("GRANT".equals(u.piiAccess()) || u.can("pii:read"));

        boolean aggregate = u.aggregateOnly()
                || rules.stream().anyMatch(Rule::aggregateOnly) && !u.superAdmin()
                || s.aggregateOnly() && !pii;
        return Optional.of(new Grant(s.id(), s.uid(), s.entityId(), aggregate,
                !aggregate && u.can("submissions:read"), pii && !aggregate));
    }

    private static String strongest(List<String> values) {
        return values.contains("DENY") ? "DENY" : values.contains("GRANT") ? "GRANT" : null;
    }
}
