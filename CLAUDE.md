# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Product intent

A data collection dashboard (progress and answers of surveys), not an M&E indicator system. Indicator tracking lives elsewhere.

It must stay **independent of the survey platform** (any XLSForm-based tool). Platform names and payload shapes belong only in `source/` connectors, which produce `SourceForm` / `FormSchema` / `CanonicalSubmission` with **text ids**. Nothing downstream may know which platform a record came from.

It is **multi-tenant**: one root entity (ICCA, the first deployment) and child entities. Root users see every entity's surveys, others only their own. ICCA specifics should live in data (`templates/survey-templates.json`, `V2__seed.sql`, entity settings); map bounds, timezone and branding are still hard-coded.

## Commands

API (`api/`, JDK 21; on this machine `export JAVA_HOME=$(/usr/libexec/java_home -v 21)`, the default `java` is 17):

```bash
./gradlew build                                        # compile + tests
./gradlew test --tests '*SubmissionMapperTest'         # one class
./gradlew test --tests '*SubmissionMapperTest.flattensGroupsAndRepeatsAndExtractsFilters'   # one method
# run without Keycloak or a survey server (needs PostgreSQL; dev profile = HS256 tokens + mock data)
SPRING_PROFILES_ACTIVE=dev DEV_HMAC_SECRET=<32+ chars> DB_URL=jdbc:postgresql://localhost:5432/icca ./gradlew bootRun
```

Web (`web/`):

```bash
npm install
npm run build
npm run typecheck
DEV_AUTH_SECRET=<same as DEV_HMAC_SECRET> NEXTAUTH_SECRET=<any> API_URL=http://localhost:8080 npm run dev
```

There is no linter and there are no web tests. API tests need no database or network.

Full stack: `cp .env.example .env && docker compose up -d --build` (one address through the Caddy proxy: app at `/`, Keycloak at `/keycloak`, `PUBLIC_URL` in `.env`). `KOBO_MODE=mock` serves the bundled ICCA forms with synthetic submissions. `keycloak/icca-realm.json` is imported only into an empty Keycloak database; `down -v` to re-import.

CI (`.github/workflows/ci.yml`) tests, then publishes five images to ghcr.io on `main` and `v*` tags. Production is `deploy/docker-compose.yml` (Docker Compose on an Ubuntu VM), which uses images only: anything it needs from the repo must be built into an image, and a variable or service added to `docker-compose.yml` must be added there and to `deploy/.env.example`. The keycloak image drops the realm's test users.

## Architecture

```
source platform → SourceConnector → SyncService → submission (JSONB) → StatsService → stat_day / stat_category
browser → Next.js /api/backend/* (adds bearer token) → Spring REST → DashboardQueries / SubmissionQueries
```

- **Sync is the only writer of survey data and never deletes it.** Records the source no longer returns get `missing_since`; an admin may exclude them, and they return if the source sends them again. Problems are recorded as `sync_issue` rows (codes in `SyncIssues`). Every 15 min incremental, nightly full, one run at a time.
- **Mapping flattens group paths** (`where/conservancy` → `conservancy`) and keeps repeats as arrays. A metric field inside a repeat is written `repeat.field`.
- **Statistics are precomputed per day and unit**, rebuilt after sync and when metrics or field privacy change. Metrics on personal fields are skipped. SQL is in `resources/sql/stats/*.sql` (generation) and `DashboardQueries.java` (reads). JDBC only, no JPA.
- **Adding a platform**: implement `SourceConnector`, add it to the `data_source.type` CHECK (new migration) and to `PLATFORMS` in `SourcesAdmin.tsx`. Outbound calls go through `SourceHttp` (SSRF guard).
- **Adding a metric kind** touches the `survey_metric` CHECK constraint, `numeric.sql`, `SurveyAdminController`, `DashboardQueries`, and web `types.ts` / `format.ts` / `MetricsEditor.tsx`.

## Access control

Keycloak supplies identity; the platform owns authorisation (`RbacService`, permissions cached 60 s; evict after changes). The rules are in `access/AccessRules.java` (pure, unit tested) and `SurveyAccess`.

- **Every new read path must go through `SurveyAccess`**: visibility and per-survey grant/deny, entity, unit scope, `aggregate-only`, personal-data masking, coordinate generalisation (`data:sensitive`). Log unmasked views with `Audit`.
- **Fail closed**: unknown fields are masked, `survey_field.pii` defaults to TRUE, a role with `requires_unit` and no unit sees nothing.
- Personal data needs `pii:read` **and** a survey of the user's own entity. Admins and the super admin do not have it by default; do not add it to them.
- `survey_field.pii` is a suggestion until a person confirms it (`PUT …/privacy`, `privacy_confirmed_at`); confirmed personal fields can only be unmarked with PII access.
- Nobody changes their own access. The super admin is protected in the API and by a database trigger.

## Stack notes

Spring Boot 4.2 (modular starters, Jackson 3: `tools.jackson.*`), Next.js 16.4 (route `params` are Promises), React 19, MapLibre GL 6, TypeScript 7, next-auth 4.

- `JacksonConfig` keeps `java.sql.Date` serialised as `yyyy-MM-dd`. Without it Jackson 3 emits an instant and monthly charts shift back a month.
- MapLibre 6's worker is served from `web/public/maplibre/`, copied by the `predev`/`prebuild` scripts. Running `next dev` or `next build` directly skips the copy and the map stays blank.
- `ApiExceptionHandler` maps errors to 400/404/409/500; 403 means access was refused. Throw `ResponseStatusException` with a message the UI can show.
- `NEXT_PUBLIC_*` map variables are read at build time.
- Schema changes are new Flyway migrations (`V5__…`); do not edit existing ones.
- `tools/*.py` predate the multi-tenant schema and connectors; they are not part of the build and no longer match the code.
