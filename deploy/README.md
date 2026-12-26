# Deploying with Portainer

GitHub builds the images. Portainer only pulls them: it never gets the repository or builds anything.
This is for a Docker standalone environment (not Swarm).

## Images

`.github/workflows/ci.yml` publishes `ghcr.io/fox-craft/meal-data-collection-dashboard/{api,web,proxy,db,keycloak}`:

| Trigger | Tags |
|---|---|
| tag `v1.2.3` | `1.2.3`, `1.2`, `latest`, `sha-…` |
| push to `main` | `main`, `sha-…` |
| pull request | nothing is published |

Deploy a full version (`1.2.3`): it never moves, so you know what runs and can go back to it.

To release:

```bash
git tag v1.0.0 && git push origin v1.0.0
```

Optional repository variables (*Settings › Secrets and variables › Actions › Variables*): `PLATFORMS`
(default `linux/amd64`; use `linux/arm64` for an ARM server), `NEXT_PUBLIC_MAP_STYLE`, `NEXT_PUBLIC_BOUNDARIES_URL`.
No repository secrets are needed.

## Once: let Portainer pull the images

Packages of a private repository are private. Create a GitHub **personal access token (classic)** with only
`read:packages`, then in Portainer: *Registries › Add registry › Custom registry* (or *GitHub* where offered),
URL `ghcr.io`, your GitHub username, and the token as password.

## First deployment

1. On your own computer: `ops/generate-secrets.sh --deploy`, then set `IMAGE_TAG`, `PUBLIC_URL` and
   `SITE_ADDRESS` in `deploy/stack.env`. Keep that file somewhere safe; it is not committed.
2. Portainer: *Stacks › Add stack › Web editor*. Name it, for example `icca`, and paste `portainer-stack.yml`.
3. Under *Environment variables* choose *Load variables from .env file* and pick `deploy/stack.env`.
4. *Deploy the stack*. Point the domain at the server first, with ports 80 and 443 open.
5. Sign in as `super.admin` with `SUPERADMIN_PASSWORD`; you are asked to change it.

The images contain no test users; create logins in the app.

**Behind an existing reverse proxy** (Traefik, Nginx Proxy Manager, a load balancer) that handles HTTPS:
set `SITE_ADDRESS=:80`, `HTTP_PORT` to a free port, `HTTPS_PORT` to another free port, keep `PUBLIC_URL` as the
public `https://` address, and set `TRUSTED_PROXIES` to the proxy's address or network. Do not leave the
plain HTTP port reachable from the internet.

**Admin console:** `/keycloak/admin` is open to everyone who has the password unless you set
`ADMIN_ALLOWED_IPS` to your own addresses.

## Update or roll back

*Stacks › your stack › Editor*: change `IMAGE_TAG`, *Update the stack*, with *Re-pull image* on.

- Back up the database first. The API migrates it on start, and going back to an older tag does **not**
  undo a migration.
- If a release changes `portainer-stack.yml` (new variable or service), paste the new file too.
- The realm is imported only into an empty Keycloak database. Realm changes in a later release must be
  made in the admin console.
- Keep the stack name: the data volumes are named after it.

## Back up

```bash
docker exec <db container> pg_dumpall -U icca > icca-backup.sql
```

Keep `APP_SECRET_KEY` with the backup: without it, stored survey platform credentials must be entered again.
