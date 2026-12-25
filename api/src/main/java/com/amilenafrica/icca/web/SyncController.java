package com.amilenafrica.icca.web;

import com.amilenafrica.icca.access.Audit;
import com.amilenafrica.icca.security.CurrentUser;
import com.amilenafrica.icca.security.Users;
import com.amilenafrica.icca.stats.StatsService;
import com.amilenafrica.icca.sync.SyncIssues;
import com.amilenafrica.icca.sync.SyncService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

@RestController
@RequestMapping("/api/sync")
@PreAuthorize("hasAuthority('PERM_sync:run')")
public class SyncController {

    private final SyncService sync;
    private final StatsService stats;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Audit audit;

    public SyncController(SyncService sync, StatsService stats, NamedParameterJdbcTemplate jdbc, ObjectMapper json, Audit audit) {
        this.sync = sync;
        this.stats = stats;
        this.jdbc = jdbc;
        this.json = json;
        this.audit = audit;
    }

    private static MapSqlParameterSource scope() {
        CurrentUser u = Users.current();
        return new MapSqlParameterSource("root", u.rootUser()).addValue("entity", u.entityId());
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> start(@RequestParam(defaultValue = "false") boolean full) {
        CurrentUser u = Users.current();
        return sync.start("MANUAL", full, u.username(), u.rootUser() ? null : u.entityId())
                .<ResponseEntity<Map<String, Object>>>map(id -> ResponseEntity.accepted().body(Map.of("runId", id)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "A sync is already running")));
    }

    private static final String RUN = """
            SELECT id, trigger, status, started_at AS "startedAt", finished_at AS "finishedAt", issues,
                   surveys_synced AS "surveysSynced", submissions_fetched AS "submissionsFetched", message, started_by AS "startedBy"
            FROM sync_run WHERE (:root OR entity_id IS NULL OR entity_id = :entity)
            """;

    @GetMapping("/runs")
    public Map<String, Object> runs(@RequestParam(defaultValue = "20") int limit) {
        List<Map<String, Object>> runs = jdbc.queryForList(RUN + " ORDER BY id DESC LIMIT :limit",
                scope().addValue("limit", Math.min(Math.max(limit, 1), 200)));
        return Map.of("running", sync.isRunning(), "runs", runs);
    }

    /** One run with the issues it met, so whoever started it can be told straight away. */
    @GetMapping("/runs/{id}")
    public Map<String, Object> run(@PathVariable long id) {
        List<Map<String, Object>> run = jdbc.queryForList(RUN + " AND id = :id", scope().addValue("id", id));
        if (run.isEmpty()) throw new NoSuchElementException("Sync run not found");
        Map<String, Object> out = new LinkedHashMap<>(run.get(0));
        out.put("found", issues("i.run_id = :run", scope().addValue("run", id)));
        return out;
    }

    @GetMapping("/issues")
    public List<Map<String, Object>> issues(@RequestParam(defaultValue = "false") boolean resolved) {
        return issues(resolved ? "i.status = 'RESOLVED'" : "i.status <> 'RESOLVED'", scope());
    }

    private List<Map<String, Object>> issues(String where, MapSqlParameterSource p) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT i.id, i.severity, i.code, i.message, i.details::text AS details, i.status, i.occurrences,
                       i.first_seen AS "firstSeen", i.last_seen AS "lastSeen", i.resolved_by AS "resolvedBy", i.resolved_at AS "resolvedAt",
                       s.name AS "surveyName", s.uid AS "surveyUid", d.name AS "sourceName", e.name AS "entityName"
                FROM sync_issue i JOIN entity e ON e.id = i.entity_id
                LEFT JOIN survey s ON s.id = i.survey_id LEFT JOIN data_source d ON d.id = i.source_id
                WHERE (:root OR i.entity_id = :entity) AND %s
                ORDER BY (i.severity = 'CRITICAL') DESC, i.last_seen DESC LIMIT 200
                """.formatted(where), p);
        rows.forEach(r -> r.put("details", json.readTree((String) r.get("details"))));
        return rows;
    }

    public record IssueAction(String action) {}

    /** acknowledge, resolve, or exclude (leave records the source no longer returns out of the figures). */
    @PutMapping("/issues/{id}")
    @Transactional
    public ResponseEntity<Void> act(@PathVariable long id, @RequestBody IssueAction body) {
        CurrentUser u = Users.current();
        List<Map<String, Object>> found = jdbc.queryForList(
                "SELECT entity_id, survey_id, code FROM sync_issue WHERE id = :id AND status <> 'RESOLVED' AND (:root OR entity_id = :entity)",
                scope().addValue("id", id));
        if (found.isEmpty()) throw new NoSuchElementException("Issue not found");
        Map<String, Object> issue = found.get(0);
        String action = body.action() == null ? "" : body.action();
        String status = switch (action) {
            case "acknowledge" -> "ACKNOWLEDGED";
            case "resolve" -> "RESOLVED";
            case "exclude" -> {
                if (!SyncIssues.RECORDS_MISSING.equals(issue.get("code")) || issue.get("survey_id") == null) {
                    throw new IllegalArgumentException("Only missing records can be excluded");
                }
                long sid = ((Number) issue.get("survey_id")).longValue();
                jdbc.update("UPDATE submission SET excluded = TRUE WHERE survey_id = :s AND missing_since IS NOT NULL", Map.of("s", sid));
                stats.rebuild(sid);
                yield "RESOLVED";
            }
            default -> throw new IllegalArgumentException("Unknown action");
        };
        jdbc.update("""
                UPDATE sync_issue SET status = :s, resolved_by = CASE WHEN :s = 'RESOLVED' THEN :by ELSE resolved_by END,
                       resolved_at = CASE WHEN :s = 'RESOLVED' THEN now() END WHERE id = :id
                """, new MapSqlParameterSource("s", status).addValue("by", u.username()).addValue("id", id));
        audit.record(u, ((Number) issue.get("entity_id")).longValue(), "SYNC_ISSUE_" + action.toUpperCase(Locale.ROOT), "issue " + id, Map.of());
        return ResponseEntity.noContent().build();
    }
}
