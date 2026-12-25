-- Responses, and responses without consent, per day and unit
INSERT INTO stat_day (survey_id, metric_key, day, unit, value, n)
SELECT s.survey_id, m.key, s.event_date, coalesce(s.unit, '_unknown'), count(*), count(*)
FROM submission s
CROSS JOIN LATERAL (VALUES ('responses', TRUE), ('no_consent', s.consent IN ('NO', 'MISSING'))) AS m(key, applies)
WHERE s.survey_id = :sid AND NOT s.excluded AND m.applies
GROUP BY s.survey_id, m.key, s.event_date, coalesce(s.unit, '_unknown')
