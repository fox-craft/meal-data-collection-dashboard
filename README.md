# ICCA Data Collection Platform

A dashboard for survey data collection: which surveys are running, how many responses have come in, where, when, who consented, and what the key answers are. It works with any XLSForm based survey platform through a connector; **KoboToolbox**, **ODK Central** and **ArcGIS Survey123** are included. The first deployment is for the Isiolo County Conservancies Association (ICCA), which is the parent entity.

This is a **data collection dashboard**, not an M&E indicator system.

| Component | Technology | Role |
|---|---|---|
| `web/` | Next.js 16.4 (React 19, TypeScript 7), Recharts, MapLibre GL, NextAuth | Dashboards, map, administration |
| `api/` | Spring Boot 4.2 (Java 21), JDBC, Flyway | Source connectors, sync, statistics, access control, REST API |
| `db` | PostgreSQL 16 | Entities, users, sources, surveys, submissions, statistics, audit log |
| `keycloak` | Keycloak 26 | Sign-in (OpenID Connect) |

## How it works

```
survey platform ─► connector ─► common form + submission format ─► sync ─► submission ─► stat_day / stat_category
browser ─► Next.js (/api/backend/*, adds the token) ─► Spring REST ─► statistics, or submissions masked per user
```

- **Sync** runs every 15 minutes (new records) and nightly (everything). It **never deletes** stored submissions. Records the source stops returning are flagged, and an administrator decides whether to leave them out of the figures.
- **Sync problems** (source unreachable, empty response, missing or unreadable records) are logged under *Administration › Sync & issues*. If you start the sync yourself, they are shown as soon as it finishes.
- **Statistics** are stored per day, so date filters are exact.
- **Consent.** Where a form asks for consent, dashboards show how many responses did not give it. Anything other than a yes counts as no consent. Choose the question under *Survey setup › Personal information*.

## Entities

The parent entity is created on first start. Its administrators can create further entities, each with its own administrator, users, roles, survey sources and data. Users of the parent entity see every entity's surveys; other entities see only their own. Each entity names its own sub-division (ICCA: "Conservancy", form field `conservancy`), and a user can be limited to one of them.

The **super administrator** (`super.admin`) belongs to the parent entity, and cannot be deleted or deactivated, not even by itself. It can change its own password (*Change password* in the sidebar). The platform and a database trigger enforce this; someone with access to the Keycloak admin console can still remove the login, so protect that console.

## Personal information and access

Set up each survey under *Survey setup*: first choose its data points, then confirm which fields are personal. Until you confirm, fields are classed automatically from their type, name and question text (names, phone numbers, ids, free text, photos, locations, device ids), and unknown fields are treated as personal. A survey asks to be confirmed again when its form gains questions. Once a field is confirmed as personal, only someone with access to personal information can untick it. the built-in ICCA templates treat site, water point and plot locations as places, not people.

Personal information is shown only to someone who holds `pii:read` **and** whose entity owns the survey. By default that is the **Data team** role. Administrators and the super administrator do not see it by default. Everyone else who can open a submission sees those answers masked. Each view of unmasked data, and each access change, is written to the audit log.

From strongest to weakest: an entity (or platform-wide) switch hiding all personal information; a deny on the user; a rule on the survey; a grant on the user; the user's roles. **Totals only** (`aggregate-only`) removes all access to individual submissions, and can be set on a user, a role, a survey, or one user or role for one survey. A survey rule can also grant or deny a user or role access to that survey. Administrators cannot change their own access.

| Permission | What it allows |
|---|---|
| `overview:read`, `survey:read`, `map:read` | Overview, survey dashboards, map |
| `submissions:read` | Individual submissions |
| `pii:read` | Personal information, for surveys of your own entity |
| `aggregate-only` | Restricts: totals only, whatever else is granted |
| `data:sensitive` | Exact locations of sensitive records |
| `data:restricted` | Restricted surveys |
| `sync:run` | Start a sync, handle sync issues |
| `surveys:manage` | Survey setup: visibility, targets, data points, personal fields, consent |
| `sources:manage` | Connections to survey platforms |
| `users:manage` | Users, roles, entity settings, survey access rules |
| `entities:manage` | Create and deactivate entities (parent entity) |
| `audit:read` | Audit log |

Shared roles: Administrator, Data team, Manager, Conservancy manager (needs a conservancy set, otherwise sees nothing), Security officer, Viewer (totals only). Entities can add their own.

## Quick start (Docker Compose)

Requirements: Docker 24+ with Compose.

```bash
cp .env.example .env          # change every secret; set PUBLIC_URL; set KOBO_URL and KOBO_TOKEN (or KOBO_MODE=mock)
docker compose up -d --build
```

Everything is served from one address, `PUBLIC_URL` (default `http://localhost`), by a Caddy proxy (`ops/Caddyfile`):

- the app at `/`;
- Keycloak at `/keycloak` (admin console `/keycloak/admin`).

Only the proxy publishes ports (`HTTP_PORT`, `HTTPS_PORT`). The realm is imported with the redirect addresses for `PUBLIC_URL`; if you change it later, update the `icca-web` client in the admin console.

Sign in as `super.admin` with `SUPERADMIN_PASSWORD`; you are asked to change it. The realm import also creates test users `icca.admin`, `data.officer`, `icca.manager`, `leparua.manager` and `icca.viewer`, with the temporary password `ChangeMe!2026`.

Administrators create logins from *Users* and *Entities* through the Keycloak service account `icca-provisioner` (`KEYCLOAK_PROVISIONER_SECRET`). Without it, create the login in Keycloak with the same username as the platform account.

**Before production:**
- Generate every secret (below); none of the example values should remain.
- Delete or disable the test users.
- Set a strong `APP_SECRET_KEY` and keep it: it encrypts the stored survey platform passwords and tokens.
- Use HTTPS: set `PUBLIC_URL=https://your.domain` and `SITE_ADDRESS=your.domain`, and Caddy obtains the certificate.
- The Keycloak admin console is reachable at `/keycloak/admin`. Use a strong `KEYCLOAK_ADMIN_PASSWORD`, or limit who reaches it with `ADMIN_ALLOWED_IPS`.

To demo without a Kobo server, set `KOBO_MODE=mock`. The API then serves the 11 ICCA XLSForms bundled in `api/src/main/resources/mock/kobo-assets.json` and generates synthetic submissions from January 2025 to today. Mock locations are random points around approximate positions, not real data.

## Production

GitHub builds and publishes the images; the server runs them with Docker Compose and never gets the code.
See [deploy/README.md](deploy/README.md). The Compose setup above is for building and trying it locally.

## Generating secrets

```bash
ops/generate-secrets.sh         # print one key: two random UUIDs, hyphens removed, joined (64 characters)
ops/generate-secrets.sh --env   # create .env if needed and fill in every secret
```

The same key without the script:

```bash
echo "$(uuidgen)$(uuidgen)" | tr -d '-' | tr 'A-F' 'a-f'
```

`--env` replaces only values that are empty or still the ones in `.env.example`, so it is safe to run again. Read `SUPERADMIN_PASSWORD` and `KEYCLOAK_ADMIN_PASSWORD` from `.env` to sign in the first time. If you set `SUPERADMIN_PASSWORD` yourself, Keycloak requires 10+ characters with a capital letter and a digit.

The database and Keycloak take their passwords and client secrets on **first start** only. To change one later, change it there too. Keep a safe copy of `APP_SECRET_KEY`: without it, stored survey platform credentials must be entered again.

## Upgrading an existing deployment

Back up the database first. Migration `V3` converts the data in place; ids from the source become text.

Add `APP_SECRET_KEY`, `SUPERADMIN_PASSWORD` and `KEYCLOAK_PROVISIONER_SECRET` to `.env`. Keycloak does **not** re-import a realm that already exists, so in the admin console add:

1. realm role `data-officer`, and give it to the data team;
2. confidential client `icca-provisioner` with *service accounts* enabled, the secret from `.env`, and the service account role `realm-management` › `manage-users`;
3. SSO session idle timeout longer than `IDLE_TIMEOUT_MINUTES`.

The API creates the `super.admin` login once the provisioner client works. Personal information is now hidden from everyone without `pii:read`, including administrators.

## Survey sources

Add them under *Administration › Survey sources* and use *Test*. The first one is created from the `KOBO_*` / `SOURCE_*` variables.

| Platform | Server address | Credential | Settings |
|---|---|---|---|
| KoboToolbox | e.g. `https://kf.kobotoolbox.org` | API token (*Account settings › Security*) | optional form ids |
| ODK Central | your Central URL | web user password, or a session token | project id, user email |
| ArcGIS Survey123 | portal URL, e.g. `https://www.arcgis.com` | password, or a token / API key | username, form owner, multiple-choice field names, extra feature service hosts |

Servers must use `https` and a public address unless `SOURCE_ALLOW_PRIVATE_HOSTS=true`. Another XLSForm platform needs a new class implementing `SourceConnector`.

To demo without a server, set `KOBO_MODE=mock`: the 11 ICCA forms with synthetic submissions (mock locations are random, not real data).

## Local development

**API** (needs JDK 21):

```bash
cd api
# without Keycloak or a survey server: dev profile = HS256 dev tokens + mock data
SPRING_PROFILES_ACTIVE=dev DEV_HMAC_SECRET=<at-least-32-characters> DB_URL=jdbc:postgresql://localhost:5432/icca ./gradlew bootRun
./gradlew test
```

**UI** (needs Node 22.12+):

```bash
cd web
npm install
# with Keycloak
KEYCLOAK_ISSUER=http://localhost/keycloak/realms/icca KEYCLOAK_CLIENT_SECRET=... NEXTAUTH_SECRET=... API_URL=http://localhost:8080 npm run dev
# without Keycloak: adds a "Development sign-in" on /signin that mints tokens the API's dev profile accepts
DEV_AUTH_SECRET=<same value as DEV_HMAC_SECRET> NEXTAUTH_SECRET=... API_URL=http://localhost:8080 npm run dev
```

Never set `DEV_AUTH_SECRET` or the `dev` profile in production.

**Map basemap.** The default is OpenFreeMap Positron (`https://tiles.openfreemap.org/styles/positron`). Set `NEXT_PUBLIC_MAP_STYLE` to another MapLibre style URL if needed. Set `NEXT_PUBLIC_BOUNDARIES_URL` to a GeoJSON of conservancy boundaries (for example from the ICCA Spatial Data Hub) to draw outlines. Both are read at build time.

## REST API

All endpoints need a bearer token. Dashboard filters: `from`, `to` (ISO dates), `unit`, `entity`.

| Path | Permission |
|---|---|
| `GET /api/me`, `/api/units`, `/api/entities` | signed in |
| `GET /api/overview` | `overview:read` |
| `GET /api/surveys`, `/api/surveys/{uid}/dashboard` | `survey:read` |
| `GET /api/surveys/{uid}/submissions[/{id}]` | `submissions:read` |
| `GET /api/map/points` | `map:read` |
| `POST /api/sync`, `GET /api/sync/runs[/{id}]`, `GET/PUT /api/sync/issues[/{id}]` | `sync:run` |
| `/api/admin/users`, `/roles`, `/permissions`, `/entities`, `/surveys/{uid}/rules` | `users:manage` (creating entities: `entities:manage`) |
| `/api/admin/sources` | `sources:manage` |
| `/api/admin/surveys/{uid}`, `/fields`, `/privacy`, `/metrics` | `surveys:manage` |
| `GET /api/admin/audit` | `audit:read` |

## Project layout

```
api/src/main/java/com/amilenafrica/icca/
  source/    one connector per survey platform and the common format they produce
  sync/      sync, mapping, personal-data classification, consent, sync issues
  access/    who may see what; audit log
  stats/     statistics, dashboard and submission reads
  rbac/      users, roles, super administrator, Keycloak logins
  security/  token → user, secret encryption
  web/       REST controllers
api/src/main/resources/
  db/migration/   schema    sql/stats/   statistics SQL    templates/   default data points per form
web/              Next.js UI
keycloak/, docker-compose.yml, .env.example, ops/
```

## Testing and limits

- Unit tests (`./gradlew test`) cover mapping, personal-data classification, access rules and the three connectors against fake servers.
- The API and UI were exercised end to end with mock data and a fake Kobo server, including Keycloak sign-in.
- **No live KoboToolbox, ODK Central or Survey123 server has been used.** Check each connector against a real project before relying on it.
- Totals are not suppressed for small counts, so a very narrow filter could identify a person.
- There is no tool to permanently erase one participant's submissions.
