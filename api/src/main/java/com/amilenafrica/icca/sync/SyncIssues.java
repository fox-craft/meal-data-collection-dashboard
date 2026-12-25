package com.amilenafrica.icca.sync;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/**
 * The sync issue log. A problem that repeats updates its open entry instead of adding a row every run.
 * Messages and details must never contain answers from submissions.
 */
@Component
public class SyncIssues {

    public static final String SOURCE_FAILED = "SOURCE_FAILED", SURVEY_FAILED = "SURVEY_FAILED", SOURCE_EMPTY = "SOURCE_EMPTY",
            RECORDS_MISSING = "RECORDS_MISSING", RECORDS_UNREADABLE = "RECORDS_UNREADABLE", FORM_MISSING = "FORM_MISSING";

    public record Issue(String severity, String code, String message, Map<String, Object> details) {}

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    public SyncIssues(NamedParameterJdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void raise(long entityId, Long sourceId, Long surveyId, long runId, Issue issue) {
        jdbc.update("""
                INSERT INTO sync_issue (entity_id, source_id, survey_id, run_id, severity, code, message, details)
                VALUES (:entity, :source, :survey, :run, :severity, :code, :message, CAST(:details AS jsonb))
                ON CONFLICT (entity_id, (coalesce(source_id, 0)), (coalesce(survey_id, 0)), code) WHERE status <> 'RESOLVED'
                DO UPDATE SET occurrences = sync_issue.occurrences + 1, last_seen = now(), run_id = EXCLUDED.run_id,
                              severity = EXCLUDED.severity, message = EXCLUDED.message, details = EXCLUDED.details
                """, new MapSqlParameterSource("entity", entityId).addValue("source", sourceId).addValue("survey", surveyId)
                .addValue("run", runId).addValue("severity", issue.severity()).addValue("code", issue.code())
                .addValue("message", issue.message()).addValue("details", json.writeValueAsString(issue.details())));
    }

    /** Closes open entries for a condition that no longer holds. */
    public void cleared(long entityId, Long sourceId, Long surveyId, String... codes) {
        jdbc.update("""
                UPDATE sync_issue SET status = 'RESOLVED', resolved_at = now(), resolved_by = 'sync'
                WHERE entity_id = :entity AND status <> 'RESOLVED' AND code IN (:codes)
                  AND source_id IS NOT DISTINCT FROM CAST(:source AS bigint) AND survey_id IS NOT DISTINCT FROM CAST(:survey AS bigint)
                """, new MapSqlParameterSource("entity", entityId).addValue("source", sourceId).addValue("survey", surveyId)
                .addValue("codes", java.util.List.of(codes)));
    }
}
