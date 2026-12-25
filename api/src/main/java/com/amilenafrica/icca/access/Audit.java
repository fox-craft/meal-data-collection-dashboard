package com.amilenafrica.icca.access;

import com.amilenafrica.icca.security.CurrentUser;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/** Records who viewed personal information and who changed access. Never put answers in {@code details}. */
@Service
public class Audit {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    public Audit(NamedParameterJdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void record(CurrentUser actor, Long entityId, String action, String target, Map<String, ?> details) {
        jdbc.update("""
                INSERT INTO audit_log (entity_id, actor_id, actor, action, target, details)
                VALUES (:entity, :id, :actor, :action, :target, CAST(:details AS jsonb))
                """, new MapSqlParameterSource("entity", entityId).addValue("id", actor.userId()).addValue("actor", actor.username())
                .addValue("action", action).addValue("target", target).addValue("details", json.writeValueAsString(details)));
    }
}
