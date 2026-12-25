-- Category counts for a field inside a repeat group (field written as repeat.field)
INSERT INTO stat_category (survey_id, metric_key, day, unit, category, count)
SELECT s.survey_id, :key::text, s.event_date, coalesce(s.unit, '_unknown'), left(t.cat, 255), count(*)
FROM submission s
CROSS JOIN LATERAL jsonb_array_elements(
        CASE WHEN jsonb_typeof(s.data -> :repeat::text) = 'array' THEN s.data -> :repeat::text ELSE '[]'::jsonb END) AS e(item)
CROSS JOIN LATERAL unnest(string_to_array(nullif(trim(e.item ->> :field::text), ''), ' ')) AS t(cat)
WHERE s.survey_id = :sid AND NOT s.excluded
GROUP BY s.survey_id, s.event_date, coalesce(s.unit, '_unknown'), left(t.cat, 255)
