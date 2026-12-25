-- Member conservancies (codes match the ICCA XLSForm 'conservancy' choice list)
INSERT INTO conservancy (code, name) VALUES
 ('con01', 'Biliqo-Bulesa'), ('con02', 'Cherab'), ('con03', 'Garba Tulla'), ('con04', 'Kinna'),
 ('con05', 'Leparua'), ('con06', 'Naapu'), ('con07', 'Nasuulu'), ('con08', 'Nakuprat-Gotu'),
 ('con09', 'Nanapisho'), ('con10', 'Narupa'), ('con11', 'Nannapa'), ('con12', 'Sericho');

INSERT INTO app_permission (code, description) VALUES
 ('overview:read',    'View the platform overview dashboard'),
 ('survey:read',      'View survey dashboards'),
 ('submissions:read', 'View lists of individual submissions'),
 ('map:read',         'View the map of survey responses'),
 ('data:sensitive',   'See exact locations of sensitive records (species, carcasses)'),
 ('data:restricted',  'See restricted surveys (security incidents)'),
 ('sync:run',         'Start a KoboToolbox sync and view sync history'),
 ('surveys:manage',   'Enable surveys, set targets and dashboard metrics'),
 ('users:manage',     'Manage users, roles and permissions');

INSERT INTO app_role (code, name, description, keycloak_role, system_role) VALUES
 ('ADMIN',               'Administrator',        'Full access to the platform',                         'icca-admin',          TRUE),
 ('ICCA_MANAGER',        'ICCA manager',         'All surveys and conservancies; can start syncs',      'icca-manager',        TRUE),
 ('CONSERVANCY_MANAGER', 'Conservancy manager',  'Surveys for the conservancy set on the user',         'conservancy-manager', TRUE),
 ('SECURITY_OFFICER',    'Security officer',     'Restricted security data and exact locations',        'security-officer',    TRUE),
 ('VIEWER',              'Viewer',               'Read-only overview, survey dashboards and map',       'viewer',              TRUE);

INSERT INTO role_permission (role_code, permission_code)
SELECT 'ADMIN', code FROM app_permission;

INSERT INTO role_permission (role_code, permission_code) VALUES
 ('ICCA_MANAGER', 'overview:read'), ('ICCA_MANAGER', 'survey:read'), ('ICCA_MANAGER', 'submissions:read'),
 ('ICCA_MANAGER', 'map:read'), ('ICCA_MANAGER', 'data:sensitive'), ('ICCA_MANAGER', 'sync:run'),
 ('CONSERVANCY_MANAGER', 'overview:read'), ('CONSERVANCY_MANAGER', 'survey:read'),
 ('CONSERVANCY_MANAGER', 'submissions:read'), ('CONSERVANCY_MANAGER', 'map:read'),
 ('SECURITY_OFFICER', 'overview:read'), ('SECURITY_OFFICER', 'survey:read'), ('SECURITY_OFFICER', 'map:read'),
 ('SECURITY_OFFICER', 'data:sensitive'), ('SECURITY_OFFICER', 'data:restricted'),
 ('VIEWER', 'overview:read'), ('VIEWER', 'survey:read'), ('VIEWER', 'map:read');
