package com.amilenafrica.icca.web;

import com.amilenafrica.icca.security.CurrentUser;
import com.amilenafrica.icca.security.Users;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/audit")
@PreAuthorize("hasAuthority('PERM_audit:read')")
public class AuditController {

    private final NamedParameterJdbcTemplate jdbc;

    public AuditController(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(defaultValue = "200") int limit) {
        CurrentUser u = Users.current();
        return jdbc.queryForList("""
                SELECT a.id, a.at, a.actor, a.action, a.target, a.details::text AS details, e.name AS "entityName"
                FROM audit_log a LEFT JOIN entity e ON e.id = a.entity_id
                WHERE :root OR a.entity_id = :entity ORDER BY a.id DESC LIMIT :limit
                """, new MapSqlParameterSource("root", u.rootUser()).addValue("entity", u.entityId())
                .addValue("limit", Math.min(Math.max(limit, 1), 1000)));
    }
}
