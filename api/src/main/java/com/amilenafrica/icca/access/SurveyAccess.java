package com.amilenafrica.icca.access;

import com.amilenafrica.icca.security.CurrentUser;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** The single gate to survey data: every read path asks here which surveys a user may use, and how. */
@Service
public class SurveyAccess {

    private final NamedParameterJdbcTemplate jdbc;

    public SurveyAccess(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Surveys the user can see, keyed by survey id. */
    public Map<Long, AccessRules.Grant> grants(CurrentUser u) {
        Map<Long, List<AccessRules.Rule>> rules = new HashMap<>();
        jdbc.query("""
                SELECT survey_id, user_id, access, pii, aggregate_only FROM survey_rule
                WHERE user_id = :uid OR role_code IN (:roles)
                """, new MapSqlParameterSource("uid", u.userId()).addValue("roles", u.roles().isEmpty() ? List.of("-") : u.roles()), rs -> {
            rules.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new AccessRules.Rule(
                    rs.getObject(2) != null, rs.getString(3), rs.getString(4), rs.getBoolean(5)));
        });
        Map<Long, AccessRules.Grant> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT s.id, s.uid, s.entity_id, s.restricted, s.aggregate_only,
                       (e.pii_hidden OR (SELECT pii_hidden FROM entity WHERE parent_id IS NULL)) AS pii_hidden
                FROM survey s JOIN entity e ON e.id = s.entity_id
                WHERE s.enabled AND e.active ORDER BY s.name
                """, rs -> {
            var row = new AccessRules.SurveyRow(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getBoolean(4), rs.getBoolean(5), rs.getBoolean(6));
            AccessRules.resolve(u, row, rules.getOrDefault(row.id(), List.of())).ifPresent(g -> out.put(g.surveyId(), g));
        });
        return out;
    }

    public Optional<AccessRules.Grant> grant(CurrentUser u, String uid) {
        return grants(u).values().stream().filter(g -> g.uid().equals(uid)).findFirst();
    }
}
