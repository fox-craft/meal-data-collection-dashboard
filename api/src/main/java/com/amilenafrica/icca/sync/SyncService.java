package com.amilenafrica.icca.sync;

import com.amilenafrica.icca.config.AppProperties;
import com.amilenafrica.icca.source.*;
import com.amilenafrica.icca.stats.StatsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Scheduled pull from every configured source. For each form: refresh a changed definition, fetch new
 * submissions (incremental on submission time; a full run also picks up edits), then regenerate statistics.
 *
 * <p>A sync never deletes stored submissions. When a source stops returning records they are kept, marked as
 * missing and reported in the sync issue log for an administrator to decide. One run at a time.
 */
@Service
public class SyncService {

    private static final Logger log = LoggerFactory.getLogger(SyncService.class);
    private static final int BATCH = 500;

    private final SourceRegistry sources;
    private final SurveyCatalog catalog;
    private final SubmissionMapper mapper;
    private final StatsService stats;
    private final SyncIssues issues;
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final TaskExecutor executor;
    private final AppProperties app;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public SyncService(SourceRegistry sources, SurveyCatalog catalog, SubmissionMapper mapper, StatsService stats,
                       SyncIssues issues, NamedParameterJdbcTemplate jdbc, TransactionTemplate tx, ObjectMapper json,
                       @Qualifier("syncExecutor") TaskExecutor executor, AppProperties app) {
        this.sources = sources; this.catalog = catalog; this.mapper = mapper; this.stats = stats; this.issues = issues;
        this.jdbc = jdbc; this.tx = tx; this.json = json; this.executor = executor; this.app = app;
    }

    @Scheduled(cron = "${app.sync.cron:0 */15 * * * *}", zone = "${app.timezone:Africa/Nairobi}")
    public void scheduledIncremental() { start("SCHEDULED", false, "scheduler", null); }

    @Scheduled(cron = "${app.sync.full-cron:0 30 1 * * *}", zone = "${app.timezone:Africa/Nairobi}")
    public void scheduledFull() { start("FULL", true, "scheduler", null); }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        // a run left over from a stopped process is not running any more
        jdbc.getJdbcTemplate().update("UPDATE sync_run SET status = 'FAILED', finished_at = now(), message = 'Interrupted by a restart' WHERE status = 'RUNNING'");
        if (app.sync() != null && app.sync().onStartup()) start("STARTUP", true, "startup", null);
    }

    public boolean isRunning() { return running.get(); }

    /** Queues a sync of one entity's sources (null = all); returns the run id, or empty when one is already running. */
    public Optional<Long> start(String trigger, boolean full, String startedBy, Long entityId) {
        if (!running.compareAndSet(false, true)) {
            log.info("Sync {} skipped: another sync is running", trigger);
            return Optional.empty();
        }
        boolean queued = false;
        Long runId = null;
        try {
            runId = jdbc.queryForObject("INSERT INTO sync_run (trigger, started_by, entity_id) VALUES (:t, :by, :e) RETURNING id",
                    new MapSqlParameterSource("t", full && trigger.equals("MANUAL") ? "MANUAL_FULL" : trigger)
                            .addValue("by", startedBy).addValue("e", entityId), Long.class);
            long id = Objects.requireNonNull(runId);
            executor.execute(() -> {
                try { run(id, full, entityId); } finally { running.set(false); }
            });
            queued = true;
        } catch (TaskRejectedException e) {
            finish(runId, "FAILED", new Totals(), "Sync queue full");
        } finally {
            if (!queued) running.set(false);
        }
        return Optional.ofNullable(runId);
    }

    private static final class Totals {
        int surveys, fetched, issues, errors;
    }

    void run(long runId, boolean full, Long entityId) {
        Totals totals = new Totals();
        try {
            List<SourceRegistry.Source> list = sources.enabled(entityId);
            for (SourceRegistry.Source source : list) syncSource(source, full, runId, totals);
            String status = totals.issues == 0 ? "SUCCESS" : (totals.surveys == 0 && totals.errors > 0 ? "FAILED" : "PARTIAL");
            finish(runId, status, totals, list.isEmpty() ? "No survey sources are configured"
                    : totals.issues == 0 ? null : totals.issues + (totals.issues == 1 ? " issue" : " issues") + " found; see Sync issues");
            log.info("Sync run {} finished: {} surveys, {} submissions fetched, {} issues", runId, totals.surveys, totals.fetched, totals.issues);
        } catch (Exception e) {
            log.error("Sync run {} failed", runId, e);
            finish(runId, "FAILED", totals, describe(e));
        }
    }

    private void report(Totals totals, long entityId, Long sourceId, Long surveyId, long runId, SyncIssues.Issue issue) {
        totals.issues++;
        if (!"WARNING".equals(issue.severity())) totals.errors++;
        issues.raise(entityId, sourceId, surveyId, runId, issue);
    }

    private void syncSource(SourceRegistry.Source source, boolean full, long runId, Totals totals) {
        SourceConnector connector;
        SourceConfig config;
        List<SourceForm> forms;
        try {
            connector = sources.connector(source.type());
            config = sources.config(source);
            forms = connector.listForms(config);
        } catch (Exception e) {
            log.error("Source {} failed", source.id(), e);
            report(totals, source.entityId(), source.id(), null, runId, new SyncIssues.Issue("ERROR", SyncIssues.SOURCE_FAILED,
                    "Could not read the surveys of \"" + source.name() + "\": " + describe(e), Map.of("source", source.name())));
            return;
        }
        issues.cleared(source.entityId(), source.id(), null, SyncIssues.SOURCE_FAILED);
        if (forms.isEmpty()) {          // not a failure, but never a silent success: nothing will appear on the dashboards
            report(totals, source.entityId(), source.id(), null, runId, new SyncIssues.Issue("WARNING", SyncIssues.SOURCE_EMPTY,
                    "\"" + source.name() + "\" returned no surveys. Check the account's access and the form id filter.",
                    Map.of("source", source.name())));
        } else {
            issues.cleared(source.entityId(), source.id(), null, SyncIssues.SOURCE_EMPTY);
        }

        Set<String> include = config.list("includeIds");
        Set<String> listed = new HashSet<>();
        boolean clean = true;
        for (SourceForm form : forms) {
            listed.add(form.externalId());
            if (!include.isEmpty() && !include.contains(form.externalId())) continue;
            try {
                SurveyResult r = tx.execute(status -> syncSurvey(source, connector, config, form, full));
                if (r == null) continue;
                totals.surveys++;
                totals.fetched += r.fetched();
                issues.cleared(source.entityId(), source.id(), r.surveyId(), SyncIssues.SURVEY_FAILED, SyncIssues.FORM_MISSING);
                if (!r.cleared().isEmpty()) issues.cleared(source.entityId(), source.id(), r.surveyId(), r.cleared().toArray(String[]::new));
                r.found().forEach(i -> report(totals, source.entityId(), source.id(), r.surveyId(), runId, i));
            } catch (Exception e) {
                clean = false;
                log.error("Sync of form {} from source {} failed", form.externalId(), source.id(), e);
                report(totals, source.entityId(), source.id(), surveyId(source.id(), form.externalId()), runId,
                        new SyncIssues.Issue("ERROR", SyncIssues.SURVEY_FAILED, "Could not sync \"" + form.name() + "\": " + describe(e),
                                Map.of("form", form.externalId())));
            }
        }

        // surveys with stored data whose form the source no longer lists
        jdbc.query("""
                SELECT s.id, s.name, s.external_id, count(x.id) AS stored FROM survey s JOIN submission x ON x.survey_id = s.id
                WHERE s.source_id = :source AND s.enabled GROUP BY s.id
                """, Map.of("source", source.id()), rs -> {
            if (!listed.contains(rs.getString("external_id"))) {
                report(totals, source.entityId(), source.id(), rs.getLong("id"), runId, new SyncIssues.Issue("WARNING", SyncIssues.FORM_MISSING,
                        "\"" + rs.getString("name") + "\" is no longer listed by \"" + source.name() + "\". Its " + rs.getLong("stored")
                                + " stored submissions were kept.", Map.of("stored", rs.getLong("stored"))));
            }
        });
        if (clean) jdbc.update("UPDATE data_source SET last_success_at = now() WHERE id = :id", Map.of("id", source.id()));
    }

    private Long surveyId(long sourceId, String externalId) {
        return jdbc.query("SELECT id FROM survey WHERE source_id = :s AND external_id = :x", Map.of("s", sourceId, "x", externalId),
                rs -> rs.next() ? rs.getLong(1) : null);
    }

    private record SurveyResult(long surveyId, int fetched, List<SyncIssues.Issue> found, List<String> cleared) {}

    /** Runs in one transaction; returns null if the survey is disabled. */
    private SurveyResult syncSurvey(SourceRegistry.Source source, SourceConnector connector, SourceConfig config,
                                    SourceForm form, boolean full) {
        Map<String, Object> row = catalog.upsertSurvey(source.id(), source.entityId(), form);
        long surveyId = ((Number) row.get("id")).longValue();
        if (!Boolean.TRUE.equals(row.get("enabled"))) return null;
        var sid = new MapSqlParameterSource("id", surveyId);

        Integer fieldCount = jdbc.queryForObject("SELECT count(*) FROM survey_field WHERE survey_id = :id", sid, Integer.class);
        if (Boolean.TRUE.equals(row.get("schema_changed")) || fieldCount == null || fieldCount == 0) {
            catalog.applySchema(surveyId, connector.schema(config, form), form.version());
        }
        SurveyContext ctx = catalog.context(surveyId);

        Timestamp last = full ? null : jdbc.queryForObject("SELECT max(submitted_at) FROM submission WHERE survey_id = :id", sid, Timestamp.class);
        List<MappedSubmission> batch = new ArrayList<>(BATCH);
        Set<String> seen = new HashSet<>();
        int[] count = {0}, unreadable = {0};
        connector.fetchSubmissions(config, form, last == null ? null : last.toInstant(), raw -> {
            if (raw.externalId() != null) seen.add(raw.externalId());     // before mapping: a record we cannot read is not "missing"
            try {
                batch.add(mapper.map(ctx, raw));
                count[0]++;
            } catch (RuntimeException e) {
                unreadable[0]++;
                log.warn("Survey {}: unreadable submission ({})", surveyId, e.getClass().getSimpleName());
            }
            if (batch.size() >= BATCH) { upsert(surveyId, batch); batch.clear(); }
        });
        upsert(surveyId, batch);

        List<SyncIssues.Issue> found = new ArrayList<>();
        List<String> cleared = new ArrayList<>();
        if (unreadable[0] > 0) {
            found.add(new SyncIssues.Issue("ERROR", SyncIssues.RECORDS_UNREADABLE,
                    unreadable[0] + " submissions of \"" + form.name() + "\" could not be read and were skipped.", Map.of("count", unreadable[0])));
        } else if (full) {
            cleared.add(SyncIssues.RECORDS_UNREADABLE);
        }
        if (full) checkForMissing(surveyId, form, seen, found, cleared);

        jdbc.update("""
                UPDATE survey SET last_synced_at = now(),
                    last_submission_at = (SELECT max(submitted_at) FROM submission WHERE survey_id = :id AND NOT excluded)
                WHERE id = :id
                """, sid);
        stats.rebuild(surveyId);
        return new SurveyResult(surveyId, count[0], found, cleared);
    }

    /** Compares a full fetch with what is stored. Nothing is deleted. */
    private void checkForMissing(long surveyId, SourceForm form, Set<String> seen, List<SyncIssues.Issue> found, List<String> cleared) {
        var sid = new MapSqlParameterSource("id", surveyId);
        long stored = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM submission WHERE survey_id = :id AND NOT excluded", sid, Long.class));
        if (seen.isEmpty()) {
            boolean expected = stored > 0 || (form.submissionCount() != null && form.submissionCount() > 0);
            if (expected) {
                found.add(new SyncIssues.Issue("CRITICAL", SyncIssues.SOURCE_EMPTY,
                        "The source returned no submissions for \"" + form.name() + "\". All " + stored + " stored submissions were kept.",
                        Map.of("stored", stored, "reportedBySource", form.submissionCount() == null ? -1 : form.submissionCount())));
            } else {
                cleared.add(SyncIssues.SOURCE_EMPTY);
            }
            return;
        }
        cleared.add(SyncIssues.SOURCE_EMPTY);
        List<String> gone = new ArrayList<>();
        int[] already = {0};
        jdbc.query("SELECT external_id, missing_since FROM submission WHERE survey_id = :id AND NOT excluded", sid, rs -> {
            if (seen.contains(rs.getString(1))) return;
            if (rs.getTimestamp(2) == null) gone.add(rs.getString(1)); else already[0]++;
        });
        for (int i = 0; i < gone.size(); i += 5000) {
            jdbc.update("UPDATE submission SET missing_since = now() WHERE survey_id = :id AND external_id IN (:ids)",
                    new MapSqlParameterSource("id", surveyId).addValue("ids", gone.subList(i, Math.min(i + 5000, gone.size()))));
        }
        if (!gone.isEmpty()) {
            int total = gone.size() + already[0];
            found.add(new SyncIssues.Issue("WARNING", SyncIssues.RECORDS_MISSING,
                    total + " stored submissions of \"" + form.name() + "\" are no longer returned by the source. They were kept.",
                    Map.of("count", total, "ids", gone.subList(0, Math.min(gone.size(), 50)))));
        } else if (already[0] == 0) {
            cleared.add(SyncIssues.RECORDS_MISSING);
        }
    }

    private void upsert(long surveyId, List<MappedSubmission> rows) {
        if (rows.isEmpty()) return;
        jdbc.getJdbcTemplate().batchUpdate("""
                INSERT INTO submission (survey_id, external_id, uuid, submitted_at, event_date, submitted_by, unit, ward,
                                        subcounty, latitude, longitude, sensitive, validation_status, consent, data, synced_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), now())
                ON CONFLICT (survey_id, external_id) DO UPDATE SET
                    uuid = EXCLUDED.uuid, submitted_at = EXCLUDED.submitted_at, event_date = EXCLUDED.event_date,
                    submitted_by = EXCLUDED.submitted_by, unit = EXCLUDED.unit, ward = EXCLUDED.ward,
                    subcounty = EXCLUDED.subcounty, latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude,
                    sensitive = EXCLUDED.sensitive, validation_status = EXCLUDED.validation_status, consent = EXCLUDED.consent,
                    data = EXCLUDED.data, synced_at = now(),
                    excluded = submission.excluded AND submission.missing_since IS NULL, missing_since = NULL
                """, rows, rows.size(), (ps, m) -> {
            ps.setLong(1, surveyId);
            ps.setString(2, m.externalId());
            ps.setString(3, m.uuid());
            ps.setObject(4, m.submittedAt());
            ps.setObject(5, m.eventDate());
            ps.setString(6, SurveyCatalog.truncate(m.submittedBy(), 128));
            ps.setString(7, SurveyCatalog.truncate(m.unit(), 128));
            ps.setString(8, SurveyCatalog.truncate(m.ward(), 64));
            ps.setString(9, SurveyCatalog.truncate(m.subcounty(), 64));
            if (m.latitude() == null) ps.setNull(10, java.sql.Types.DOUBLE); else ps.setDouble(10, m.latitude());
            if (m.longitude() == null) ps.setNull(11, java.sql.Types.DOUBLE); else ps.setDouble(11, m.longitude());
            ps.setBoolean(12, m.sensitive());
            ps.setString(13, SurveyCatalog.truncate(m.validationStatus(), 64));
            ps.setString(14, m.consent());
            ps.setString(15, json.writeValueAsString(m.data()));
        });
    }

    /** An error text that is safe to store and show: database errors can quote submitted values. */
    static String describe(Exception e) {
        if (e instanceof SourceException) return e.getMessage();
        if (e instanceof DataAccessException) return "a database error occurred (see the server log)";
        return "an unexpected " + e.getClass().getSimpleName() + " occurred (see the server log)";
    }

    private void finish(Long runId, String status, Totals t, String message) {
        jdbc.update("""
                UPDATE sync_run SET finished_at = now(), status = :s, surveys_synced = :n, submissions_fetched = :f, issues = :i, message = :m
                WHERE id = :id
                """, new MapSqlParameterSource("s", status).addValue("n", t.surveys).addValue("f", t.fetched)
                .addValue("i", t.issues).addValue("m", message).addValue("id", runId));
    }
}
