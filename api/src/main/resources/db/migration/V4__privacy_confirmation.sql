-- Survey setup: a person confirms which fields are personal information, after choosing the data points.
-- Until then the automatic classification applies. Cleared again when the form gains new fields.
ALTER TABLE survey ADD COLUMN privacy_confirmed_at TIMESTAMPTZ;
ALTER TABLE survey ADD COLUMN privacy_confirmed_by VARCHAR(128);
