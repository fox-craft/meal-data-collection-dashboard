-- Multi-tenancy, platform-independent sources, data protection, consent and sync issue tracking.

-- ---------------------------------------------------------------- entities (tenants)
CREATE TABLE entity (
    id          BIGSERIAL PRIMARY KEY,
    code        VARCHAR(64)  NOT NULL UNIQUE,
    name        VARCHAR(160) NOT NULL,
    parent_id   BIGINT REFERENCES entity(id),          -- NULL = the parent (platform) entity
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    unit_label  VARCHAR(60)  NOT NULL DEFAULT 'Area',  -- what this entity calls its sub-divisions
    unit_field  VARCHAR(128) NOT NULL DEFAULT 'area',  -- XLSForm field holding the sub-division code
    pii_hidden  BOOLEAN NOT NULL DEFAULT FALSE,        -- hide personal information from everyone (on the parent: platform wide)
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_entity_single_parent ON entity ((TRUE)) WHERE parent_id IS NULL;
INSERT INTO entity (code, name, unit_label, unit_field)
VALUES ('ROOT', 'Isiolo County Conservancies Association', 'Conservancy', 'conservancy');

-- ---------------------------------------------------------------- units (previously conservancies)
ALTER TABLE app_user DROP CONSTRAINT app_user_conservancy_fkey;
ALTER TABLE conservancy RENAME TO unit;
ALTER TABLE unit DROP CONSTRAINT conservancy_pkey;
ALTER TABLE unit DROP COLUMN subcounty;
ALTER TABLE unit ALTER COLUMN code TYPE VARCHAR(128), ALTER COLUMN name TYPE VARCHAR(200);
ALTER TABLE unit ADD COLUMN entity_id BIGINT REFERENCES entity(id) ON DELETE CASCADE;
UPDATE unit SET entity_id = (SELECT id FROM entity WHERE parent_id IS NULL);
ALTER TABLE unit ALTER COLUMN entity_id SET NOT NULL, ADD PRIMARY KEY (entity_id, code);

-- ---------------------------------------------------------------- users and roles
ALTER TABLE app_user RENAME COLUMN conservancy TO unit;
ALTER TABLE app_user ALTER COLUMN unit TYPE VARCHAR(128);
ALTER TABLE app_user ALTER COLUMN subject DROP NOT NULL;   -- NULL = created by an administrator, not signed in yet
ALTER TABLE app_user
    ADD COLUMN entity_id      BIGINT REFERENCES entity(id),
    ADD COLUMN is_super       BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN pii_access     VARCHAR(8) CHECK (pii_access IN ('GRANT', 'DENY')),
    ADD COLUMN aggregate_only BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE app_user SET entity_id = (SELECT id FROM entity WHERE parent_id IS NULL);
CREATE UNIQUE INDEX ux_app_user_super ON app_user (is_super) WHERE is_super;
CREATE UNIQUE INDEX ux_app_user_pending ON app_user (lower(username)) WHERE subject IS NULL;

-- The super administrator can never be deleted, deactivated, demoted or moved, whatever code path tries it.
CREATE FUNCTION protect_super_admin() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.is_super THEN RAISE EXCEPTION 'The super administrator cannot be deleted'; END IF;
        RETURN OLD;
    END IF;
    IF OLD.is_super AND (NOT NEW.is_super OR NOT NEW.active OR NEW.entity_id IS DISTINCT FROM OLD.entity_id) THEN
        RAISE EXCEPTION 'The super administrator cannot be deactivated, demoted or moved';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER app_user_protect_super BEFORE UPDATE OR DELETE ON app_user
    FOR EACH ROW EXECUTE FUNCTION protect_super_admin();

ALTER TABLE app_role
    ADD COLUMN entity_id     BIGINT REFERENCES entity(id) ON DELETE CASCADE,   -- NULL = shared by all entities
    ADD COLUMN requires_unit BOOLEAN NOT NULL DEFAULT FALSE;                   -- no unit on the user = no data
UPDATE app_role SET requires_unit = TRUE WHERE code = 'CONSERVANCY_MANAGER';
UPDATE app_role SET name = 'Manager', description = 'Aggregates and masked submissions; can start syncs' WHERE code = 'ICCA_MANAGER';

INSERT INTO app_permission (code, description) VALUES
 ('pii:read',        'See personal information of participants (data team)'),
 ('aggregate-only',  'Only aggregated figures: no access to individual submissions or response points'),
 ('entities:manage', 'Manage entities, their users and settings (parent entity only)'),
 ('sources:manage',  'Manage survey platform connections'),
 ('audit:read',      'View the audit log');
UPDATE app_permission SET description = 'Start a sync, view sync history and handle sync issues' WHERE code = 'sync:run';
UPDATE app_permission SET description = 'Enable surveys, set targets, dashboard data points and field privacy' WHERE code = 'surveys:manage';

INSERT INTO app_role (code, name, description, keycloak_role, system_role) VALUES
 ('DATA_OFFICER', 'Data team', 'Collects and processes data; sees personal information of their entity', 'data-officer', TRUE);
INSERT INTO role_permission (role_code, permission_code) VALUES
 ('ADMIN', 'entities:manage'), ('ADMIN', 'sources:manage'), ('ADMIN', 'audit:read'),
 ('DATA_OFFICER', 'overview:read'), ('DATA_OFFICER', 'survey:read'), ('DATA_OFFICER', 'submissions:read'),
 ('DATA_OFFICER', 'map:read'), ('DATA_OFFICER', 'pii:read'), ('DATA_OFFICER', 'data:sensitive'),
 ('DATA_OFFICER', 'sync:run'), ('DATA_OFFICER', 'surveys:manage');

-- ---------------------------------------------------------------- survey platform connections
CREATE TABLE data_source (
    id              BIGSERIAL PRIMARY KEY,
    entity_id       BIGINT NOT NULL REFERENCES entity(id) ON DELETE CASCADE,
    type            VARCHAR(32)  NOT NULL CHECK (type IN ('KOBO', 'ODK_CENTRAL', 'SURVEY123', 'MOCK')),
    name            VARCHAR(160) NOT NULL,
    base_url        VARCHAR(500),
    settings        JSONB NOT NULL DEFAULT '{}',
    secret          TEXT,                                   -- encrypted token or password
    use_env_secret  BOOLEAN NOT NULL DEFAULT FALSE,         -- secret comes from the deployment environment
    enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    last_success_at TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (entity_id, name)
);

-- ---------------------------------------------------------------- surveys: platform neutral, text ids
ALTER TABLE survey DROP CONSTRAINT survey_kobo_uid_key;
ALTER TABLE survey RENAME COLUMN kobo_uid TO external_id;
ALTER TABLE survey RENAME COLUMN kobo_submission_count TO source_submission_count;
ALTER TABLE survey DROP COLUMN kobo_modified_at;
ALTER TABLE survey ALTER COLUMN external_id TYPE VARCHAR(255);
ALTER TABLE survey
    ADD COLUMN uid             VARCHAR(64),                 -- public id used in URLs
    ADD COLUMN entity_id       BIGINT REFERENCES entity(id) ON DELETE CASCADE,
    ADD COLUMN source_id       BIGINT REFERENCES data_source(id) ON DELETE SET NULL,
    ADD COLUMN source_version  VARCHAR(255),
    ADD COLUMN aggregate_only  BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN consent_field   VARCHAR(255),
    ADD COLUMN consent_manual  BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN sensitive_rules JSONB NOT NULL DEFAULT '{"sensitive": ["yes"]}';
UPDATE survey SET uid = external_id, entity_id = (SELECT id FROM entity WHERE parent_id IS NULL);
UPDATE survey SET sensitive_rules = '{"sensitive": ["yes"], "obs_type": ["carcass"]}' WHERE form_id = 'icca_wildlife_observation';
ALTER TABLE survey ALTER COLUMN uid SET NOT NULL, ALTER COLUMN entity_id SET NOT NULL, ADD UNIQUE (uid), ADD UNIQUE (source_id, external_id);

-- Every field is treated as personal until classified otherwise (fail closed).
ALTER TABLE survey_field ALTER COLUMN name TYPE VARCHAR(255);
ALTER TABLE survey_field
    ADD COLUMN pii        BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN pii_manual BOOLEAN NOT NULL DEFAULT FALSE;

-- ---------------------------------------------------------------- submissions
ALTER TABLE submission RENAME COLUMN kobo_id TO external_id;
ALTER TABLE submission ALTER COLUMN external_id TYPE VARCHAR(255) USING external_id::text;
ALTER TABLE submission RENAME COLUMN conservancy TO unit;
ALTER TABLE submission ALTER COLUMN unit TYPE VARCHAR(128);
ALTER TABLE submission
    ADD COLUMN consent       VARCHAR(8) CHECK (consent IN ('YES', 'NO', 'MISSING')),  -- NULL = form asks no consent
    ADD COLUMN missing_since TIMESTAMPTZ,                    -- no longer returned by the source (kept)
    ADD COLUMN excluded      BOOLEAN NOT NULL DEFAULT FALSE; -- left out of figures by an administrator

-- ---------------------------------------------------------------- statistics: one row per day, so any date range is exact
DROP TABLE stat_period;
DROP TABLE stat_category;
CREATE TABLE stat_day (
    survey_id  BIGINT NOT NULL REFERENCES survey(id) ON DELETE CASCADE,
    metric_key VARCHAR(128) NOT NULL,
    day        DATE         NOT NULL,
    unit       VARCHAR(128) NOT NULL,     -- '_unknown' when not recorded
    value      NUMERIC      NOT NULL,     -- count, or sum of values
    n          BIGINT       NOT NULL,     -- number of values behind it (for averages)
    PRIMARY KEY (survey_id, metric_key, day, unit)
);
CREATE TABLE stat_category (
    survey_id  BIGINT NOT NULL REFERENCES survey(id) ON DELETE CASCADE,
    metric_key VARCHAR(128) NOT NULL,
    day        DATE         NOT NULL,
    unit       VARCHAR(128) NOT NULL,
    category   VARCHAR(255) NOT NULL,
    count      BIGINT       NOT NULL,
    PRIMARY KEY (survey_id, metric_key, day, unit, category)
);

-- ---------------------------------------------------------------- per-survey access rules
CREATE TABLE survey_rule (
    id             BIGSERIAL PRIMARY KEY,
    survey_id      BIGINT NOT NULL REFERENCES survey(id) ON DELETE CASCADE,
    user_id        BIGINT REFERENCES app_user(id) ON DELETE CASCADE,
    role_code      VARCHAR(64) REFERENCES app_role(code) ON DELETE CASCADE,
    access         VARCHAR(8) CHECK (access IN ('GRANT', 'DENY')),
    pii            VARCHAR(8) CHECK (pii IN ('GRANT', 'DENY')),
    aggregate_only BOOLEAN NOT NULL DEFAULT FALSE,
    CHECK ((user_id IS NULL) <> (role_code IS NULL)),
    UNIQUE (survey_id, user_id),
    UNIQUE (survey_id, role_code)
);

-- ---------------------------------------------------------------- sync issues and audit
ALTER TABLE sync_run
    ADD COLUMN entity_id BIGINT REFERENCES entity(id) ON DELETE CASCADE,   -- NULL = all entities
    ADD COLUMN issues    INTEGER NOT NULL DEFAULT 0;

CREATE TABLE sync_issue (
    id          BIGSERIAL PRIMARY KEY,
    entity_id   BIGINT NOT NULL REFERENCES entity(id) ON DELETE CASCADE,
    source_id   BIGINT REFERENCES data_source(id) ON DELETE CASCADE,
    survey_id   BIGINT REFERENCES survey(id) ON DELETE CASCADE,
    run_id      BIGINT REFERENCES sync_run(id) ON DELETE SET NULL,
    severity    VARCHAR(10) NOT NULL CHECK (severity IN ('WARNING', 'ERROR', 'CRITICAL')),
    code        VARCHAR(40) NOT NULL,
    message     TEXT NOT NULL,
    details     JSONB NOT NULL DEFAULT '{}',
    status      VARCHAR(14) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED')),
    occurrences INTEGER NOT NULL DEFAULT 1,
    first_seen  TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen   TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_by VARCHAR(128),
    resolved_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX ux_sync_issue_open ON sync_issue (entity_id, coalesce(source_id, 0), coalesce(survey_id, 0), code)
    WHERE status <> 'RESOLVED';

CREATE TABLE audit_log (
    id        BIGSERIAL PRIMARY KEY,
    at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    entity_id BIGINT REFERENCES entity(id) ON DELETE CASCADE,
    actor_id  BIGINT,
    actor     VARCHAR(128) NOT NULL,
    action    VARCHAR(48)  NOT NULL,
    target    VARCHAR(255),
    details   JSONB NOT NULL DEFAULT '{}'
);
CREATE INDEX ix_audit_entity_at ON audit_log (entity_id, at DESC);
