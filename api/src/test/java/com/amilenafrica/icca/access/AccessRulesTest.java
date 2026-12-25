package com.amilenafrica.icca.access;

import com.amilenafrica.icca.access.AccessRules.Rule;
import com.amilenafrica.icca.access.AccessRules.SurveyRow;
import com.amilenafrica.icca.security.CurrentUser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AccessRulesTest {

    private static final long ROOT = 1, CHILD = 2;

    private static CurrentUser user(long entity, boolean superAdmin, String piiAccess, String... permissions) {
        return new CurrentUser(9, "s", "u", "U", null, Set.of("R"), Set.of(permissions), null, entity, entity == ROOT,
                superAdmin, piiAccess, false, false);
    }

    private static SurveyRow survey(long entity, boolean restricted, boolean aggregateOnly, boolean piiHidden) {
        return new SurveyRow(5, "uid", entity, restricted, aggregateOnly, piiHidden);
    }

    private static final Rule DENY_ROLE = new Rule(false, "DENY", null, false), GRANT_USER = new Rule(true, "GRANT", null, false);

    @Test
    void childEntitiesOnlySeeTheirOwnSurveysAndTheParentSeesAll() {
        assertTrue(AccessRules.resolve(user(CHILD, false, null), survey(ROOT, false, false, false), List.of()).isEmpty());
        assertTrue(AccessRules.resolve(user(ROOT, false, null), survey(CHILD, false, false, false), List.of()).isPresent());
    }

    @Test
    void personalInformationNeedsPiiReadAndOnlyForTheOwnEntity() {
        var team = user(ROOT, false, null, "submissions:read", "pii:read");
        assertTrue(AccessRules.resolve(team, survey(ROOT, false, false, false), List.of()).orElseThrow().pii());
        assertFalse(AccessRules.resolve(team, survey(CHILD, false, false, false), List.of()).orElseThrow().pii());
        var admin = user(ROOT, true, null, "submissions:read", "users:manage");
        var grant = AccessRules.resolve(admin, survey(ROOT, false, false, false), List.of()).orElseThrow();
        assertTrue(grant.raw());
        assertFalse(grant.pii(), "administrators do not see personal information by default");
    }

    @Test
    void hidingAndDenialsBeatGrants() {
        var team = user(ROOT, false, null, "submissions:read", "pii:read");
        assertFalse(AccessRules.resolve(team, survey(ROOT, false, false, true), List.of()).orElseThrow().pii());
        assertFalse(AccessRules.resolve(user(ROOT, false, "DENY", "submissions:read", "pii:read"),
                survey(ROOT, false, false, false), List.of()).orElseThrow().pii());
        assertFalse(AccessRules.resolve(team, survey(ROOT, false, false, false),
                List.of(new Rule(false, null, "DENY", false))).orElseThrow().pii());
    }

    @Test
    void aggregateOnlyRemovesRawAccessHoweverItIsSet() {
        var restricted = user(ROOT, false, null, "submissions:read", "pii:read", "aggregate-only");
        var g = AccessRules.resolve(restricted, survey(ROOT, false, false, false), List.of()).orElseThrow();
        assertTrue(g.aggregateOnly());
        assertFalse(g.raw());
        assertFalse(g.pii());

        var reader = user(ROOT, false, null, "submissions:read");
        assertFalse(AccessRules.resolve(reader, survey(ROOT, false, true, false), List.of()).orElseThrow().raw());
        assertFalse(AccessRules.resolve(reader, survey(ROOT, false, false, false),
                List.of(new Rule(true, null, null, true))).orElseThrow().raw());
        // the survey wide flag leaves the data team working
        var team = user(ROOT, false, null, "submissions:read", "pii:read");
        assertTrue(AccessRules.resolve(team, survey(ROOT, false, true, false), List.of()).orElseThrow().raw());
    }

    @Test
    void surveyRulesGrantAndDenyWithTheUsersOwnRuleWinning() {
        var outsider = user(CHILD, false, null);
        assertTrue(AccessRules.resolve(outsider, survey(ROOT, true, false, false), List.of(GRANT_USER)).isPresent());
        assertTrue(AccessRules.resolve(user(ROOT, false, null), survey(ROOT, false, false, false), List.of(DENY_ROLE)).isEmpty());
        assertTrue(AccessRules.resolve(user(ROOT, false, null), survey(ROOT, false, false, false), List.of(DENY_ROLE, GRANT_USER)).isPresent());
        assertTrue(AccessRules.resolve(user(ROOT, true, null), survey(ROOT, false, false, false), List.of(DENY_ROLE)).isPresent());
        assertTrue(AccessRules.resolve(user(ROOT, false, null), survey(ROOT, true, false, false), List.of()).isEmpty());
    }
}
