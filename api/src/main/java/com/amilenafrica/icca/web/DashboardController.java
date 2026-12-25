package com.amilenafrica.icca.web;

import com.amilenafrica.icca.access.SurveyAccess;
import com.amilenafrica.icca.security.CurrentUser;
import com.amilenafrica.icca.security.Users;
import com.amilenafrica.icca.stats.DashboardQueries;
import com.amilenafrica.icca.stats.DashboardQueries.Filter;
import com.amilenafrica.icca.stats.SubmissionQueries;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api")
public class DashboardController {

    private final DashboardQueries queries;
    private final SubmissionQueries submissions;
    private final SurveyAccess access;
    private final NamedParameterJdbcTemplate jdbc;

    public DashboardController(DashboardQueries queries, SubmissionQueries submissions, SurveyAccess access, NamedParameterJdbcTemplate jdbc) {
        this.queries = queries;
        this.submissions = submissions;
        this.access = access;
        this.jdbc = jdbc;
    }

    @GetMapping("/me")
    public Map<String, Object> me() {
        CurrentUser u = Users.current();
        Set<String> permissions = new TreeSet<>(u.permissions());
        if (u.aggregateOnly()) permissions.removeAll(List.of("submissions:read", "map:read"));
        Map<String, Object> entity = u.entityId() == null ? Map.of() : jdbc.queryForMap(
                "SELECT name, unit_label FROM entity WHERE id = :id", Map.of("id", u.entityId()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("username", u.username());
        out.put("name", u.fullName());
        out.put("email", u.email());
        out.put("roles", u.roles());
        out.put("permissions", permissions);
        out.put("entityId", u.entityId());
        out.put("entityName", entity.get("name"));
        out.put("rootEntity", u.rootUser());
        out.put("superAdmin", u.superAdmin());
        out.put("aggregateOnly", u.aggregateOnly());
        out.put("unitLabel", entity.getOrDefault("unit_label", "Area"));
        out.put("unit", u.unitScope());
        out.put("unitName", u.unitScope() == null ? null : CurrentUser.NO_UNIT.equals(u.unitScope()) ? "none assigned" : jdbc.query(
                "SELECT name FROM unit WHERE code = :c AND entity_id = :e", new MapSqlParameterSource("c", u.unitScope()).addValue("e", u.entityId()),
                rs -> rs.next() ? rs.getString(1) : u.unitScope()));
        return out;
    }

    /** Units of the entities whose surveys the user can see (their own unit only when scoped). */
    @GetMapping("/units")
    public List<Map<String, Object>> units() {
        CurrentUser u = Users.current();
        Set<Long> entities = new HashSet<>();
        access.grants(u).values().forEach(g -> entities.add(g.entityId()));
        if (u.entityId() != null) entities.add(u.entityId());
        return jdbc.queryForList("""
                SELECT code, min(name) AS name FROM unit
                WHERE active AND entity_id IN (:ids) AND (CAST(:c AS varchar) IS NULL OR code = :c) GROUP BY code ORDER BY 2
                """, new MapSqlParameterSource("ids", entities.isEmpty() ? List.of(-1L) : entities).addValue("c", u.unitScope()));
    }

    /** Entities that own surveys the user can see, for filtering. */
    @GetMapping("/entities")
    public List<Map<String, Object>> entities() {
        Set<Long> ids = new HashSet<>();
        access.grants(Users.current()).values().forEach(g -> ids.add(g.entityId()));
        return jdbc.queryForList("SELECT id, name FROM entity WHERE id IN (:ids) ORDER BY parent_id NULLS FIRST, name",
                Map.of("ids", ids.isEmpty() ? List.of(-1L) : ids));
    }

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('PERM_overview:read')")
    public Map<String, Object> overview(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                        @RequestParam(required = false) String unit, @RequestParam(required = false) Long entity) {
        CurrentUser u = Users.current();
        return queries.overview(u, Filter.of(u, from, to, unit, entity));
    }

    @GetMapping("/surveys")
    @PreAuthorize("hasAuthority('PERM_survey:read')")
    public List<Map<String, Object>> surveys(@RequestParam(required = false) String unit, @RequestParam(required = false) Long entity) {
        CurrentUser u = Users.current();
        return queries.surveyList(u, Filter.of(u, null, null, unit, entity));
    }

    @GetMapping("/surveys/{uid}/dashboard")
    @PreAuthorize("hasAuthority('PERM_survey:read')")
    public ResponseEntity<Map<String, Object>> survey(@PathVariable String uid,
                                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                      @RequestParam(required = false) String unit) {
        CurrentUser u = Users.current();
        return ResponseEntity.of(queries.surveyDashboard(u, uid, Filter.of(u, from, to, unit, null)));
    }

    @GetMapping("/surveys/{uid}/submissions")
    @PreAuthorize("hasAuthority('PERM_submissions:read')")
    public Map<String, Object> submissions(@PathVariable String uid,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                           @RequestParam(required = false) String unit,
                                           @RequestParam(defaultValue = "false") boolean noConsent,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "25") int size) {
        CurrentUser u = Users.current();
        return submissions.list(u, uid, Filter.of(u, from, to, unit, null), noConsent, Math.max(page, 0), Math.min(Math.max(size, 1), 200));
    }

    @GetMapping("/surveys/{uid}/submissions/{id}")
    @PreAuthorize("hasAuthority('PERM_submissions:read')")
    public Map<String, Object> submission(@PathVariable String uid, @PathVariable long id) {
        return submissions.detail(Users.current(), uid, id);
    }

    @GetMapping("/map/points")
    @PreAuthorize("hasAuthority('PERM_map:read')")
    public Map<String, Object> mapPoints(@RequestParam(required = false) List<String> surveys,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(required = false) String unit, @RequestParam(required = false) Long entity,
                                         @RequestParam(defaultValue = "5000") int limit) {
        CurrentUser u = Users.current();
        return submissions.mapPoints(u, surveys, Filter.of(u, from, to, unit, entity), Math.min(Math.max(limit, 1), 20000));
    }
}
