# Deploying on an Ubuntu server

GitHub builds the images. The server only pulls and runs them with Docker Compose: it needs two files,
`docker-compose.yml` and `.env`, not the repository.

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

## Prepare the server (once)

Install Docker with Compose ([other ways to install](https://docs.docker.com/engine/install/ubuntu/)):

```bash
sudo apt update && sudo apt install -y docker.io docker-compose-v2
sudo systemctl enable --now docker
sudo mkdir -p /opt/icca && sudo chown "$USER" /opt/icca
```

Packages of a private repository are private. Create a GitHub **personal access token (classic)** with only
`read:packages` and log in. The commands below use `sudo`, so log in with `sudo` too:

```bash
sudo docker login ghcr.io -u <your GitHub username>     # paste the token as the password
```

Point the domain at the server and open ports 80 and 443.

## First deployment

1. On your own computer, in the repository: `ops/generate-secrets.sh --deploy`, then set `IMAGE_TAG`,
   `PUBLIC_URL` and `SITE_ADDRESS` in `deploy/.env`. Keep that file somewhere safe; it is not committed.
2. Copy the two files to the server:

   ```bash
   scp deploy/docker-compose.yml deploy/.env <user>@<server>:/opt/icca/
   ```

3. On the server:

   ```bash
   cd /opt/icca
   chmod 600 .env
   sudo docker compose up -d
   sudo docker compose ps
   sudo docker compose logs -f api      # Ctrl+C to stop watching
   ```

4. Sign in as `super.admin` with `SUPERADMIN_PASSWORD`; you are asked to change it.

The images contain no test users; create logins in the app. The containers restart after a reboot.

**Behind an existing reverse proxy** (for example Nginx on the same server) that handles HTTPS: set
`SITE_ADDRESS=:80`, `HTTP_PORT=127.0.0.1:8000`, `HTTPS_PORT=127.0.0.1:8443`, keep `PUBLIC_URL` as the public
`https://` address, set `TRUSTED_PROXIES=172.16.0.0/12` (how the proxy appears to the containers), and point
the proxy at `http://127.0.0.1:8000`. Ports published by Docker are **not** blocked by `ufw`, so keep the
`127.0.0.1:` prefix.

**Admin console:** `/keycloak/admin` is open to everyone who has the password unless you set
`ADMIN_ALLOWED_IPS` to your own addresses.

## Update or roll back

```bash
cd /opt/icca
nano .env                              # change IMAGE_TAG
sudo docker compose pull
sudo docker compose up -d
```

- Back up first. The API migrates the database on start, and going back to an older tag does **not** undo
  a migration.
- If a release changes `docker-compose.yml` (new variable or service), copy the new file to the server too.
- The realm is imported only into an empty Keycloak database. Realm changes in a later release must be
  made in the admin console.
- `sudo docker compose down` keeps the data; adding `-v` **deletes** it.

## Back up

```bash
cd /opt/icca
sudo docker compose exec -T db pg_dumpall -U icca > icca-backup-$(date +%F).sql
```

Copy the backup off the server. It contains personal data, so protect it. Keep `APP_SECRET_KEY` with it:
without that key, stored survey platform credentials must be entered again.
