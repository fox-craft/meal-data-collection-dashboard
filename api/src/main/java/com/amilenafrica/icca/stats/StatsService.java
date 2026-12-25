package com.amilenafrica.icca.stats;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Regenerates the statistics tables (stat_day, stat_category) of a survey from its stored submissions.
 * Runs after every sync; the dashboards read only these tables, so they stay fast as data grows.
 * Data points on personal information fields are never generated, so they cannot surface in a dashboard.
 */
@Service
public class StatsService {

    private final NamedParameterJdbcTemplate jdbc;
    private final String responsesSql = load("responses"), numericSql = load("numeric"),
            categorySql = load("category"), categoryRepeatSql = load("category_repeat");

    public StatsService(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public void rebuild(long surveyId) {
        Map<String, Object> sid = Map.of("sid", surveyId);
        jdbc.update("DELETE FROM stat_day WHERE survey_id = :sid", sid);
        jdbc.update("DELETE FROM stat_category WHERE survey_id = :sid", sid);
        jdbc.update(responsesSql, sid);

        List<Map<String, Object>> metrics = jdbc.queryForList("""
                SELECT m.metric_key, m.field, m.kind FROM survey_metric m
                JOIN survey_field f ON f.survey_id = m.survey_id
                     AND f.name = CASE WHEN position('.' IN m.field) > 0 THEN split_part(m.field, '.', 2) ELSE m.field END
                WHERE m.survey_id = :sid AND NOT f.pii AND m.metric_key NOT IN ('responses', 'no_consent')
                ORDER BY m.sort_order
                """, sid);
        for (Map<String, Object> m : metrics) {
            String key = (String) m.get("metric_key"), field = (String) m.get("field"), kind = (String) m.get("kind");
            var p = new MapSqlParameterSource("sid", surveyId).addValue("key", key).addValue("kind", kind);
            if ("CATEGORY".equals(kind)) {
                int dot = field.indexOf('.');
                if (dot > 0) jdbc.update(categoryRepeatSql, p.addValue("repeat", field.substring(0, dot)).addValue("field", field.substring(dot + 1)));
                else jdbc.update(categorySql, p.addValue("field", field));
            } else {
                jdbc.update(numericSql, p.addValue("field", field));
            }
        }
    }

    private static String load(String name) {
        try {
            return StreamUtils.copyToString(new ClassPathResource("sql/stats/" + name + ".sql").getInputStream(), StandardCharsets.UTF_8)
                    .replaceAll("(?m)^--.*$", "");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
