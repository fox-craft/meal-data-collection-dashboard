-- Category counts (select_one and select_multiple) per day and unit
INSERT INTO stat_category (survey_id, metric_key, day, unit, category, count)
SELECT s.survey_id, :key::text, s.event_date, coalesce(s.unit, '_unknown'), left(t.cat, 255), count(*)
FROM submission s
CROSS JOIN LATERAL unnest(string_to_array(nullif(trim(s.data ->> :field::text), ''), ' ')) AS t(cat)
WHERE s.survey_id = :sid AND NOT s.excluded
GROUP BY s.survey_id, s.event_date, coalesce(s.unit, '_unknown'), left(t.cat, 255)
