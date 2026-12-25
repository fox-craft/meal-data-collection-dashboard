-- Numeric metric (SUM, AVG, AVG_POSITIVE, PCT_YES) per day and unit: sum of values and how many
INSERT INTO stat_day (survey_id, metric_key, day, unit, value, n)
SELECT x.survey_id, :key::text, x.event_date, x.unit, sum(x.v), count(x.v)
FROM (
    SELECT s.survey_id, s.event_date, coalesce(s.unit, '_unknown') AS unit,
           CASE
             WHEN :kind::text = 'PCT_YES' THEN CASE raw.val WHEN 'yes' THEN 100 WHEN 'no' THEN 0 END
             WHEN raw.val ~ '^-?[0-9]+(\.[0-9]+)?$' THEN raw.val::numeric
           END AS v
    FROM submission s
    CROSS JOIN LATERAL (SELECT nullif(s.data ->> :field::text, '') AS val) raw
    WHERE s.survey_id = :sid AND NOT s.excluded
) x
WHERE x.v IS NOT NULL AND (:kind::text <> 'AVG_POSITIVE' OR x.v > 0)
GROUP BY x.survey_id, x.event_date, x.unit
