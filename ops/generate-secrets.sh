#!/usr/bin/env bash
# Secret keys made of two random UUIDs without hyphens (64 hexadecimal characters).
#
#   ops/generate-secrets.sh         print one key
#   ops/generate-secrets.sh --env   create .env if needed and fill in the secrets still at their example values
#   ops/generate-secrets.sh --deploy   the same for deploy/stack.env, the variables of the production stack
set -euo pipefail

uuid() {
  if command -v uuidgen >/dev/null; then uuidgen; else cat /proc/sys/kernel/random/uuid; fi
}

secret() {
  local a b
  a=$(uuid)
  b=$(uuid)
  printf '%s%s\n' "$a" "$b" | tr -d '-' | tr 'A-F' 'a-f'
}

# the value of KEY in an env file, without any trailing comment
value() {
  sed -n "s/^$1=//p" "$2" | sed -E 's/[[:space:]]+#.*//; s/[[:space:]]+$//'
}

case "${1:-}" in
  "") secret; exit ;;
  --env) file=.env ;;
  --deploy) file=deploy/stack.env ;;
  *) echo "usage: $0 [--env|--deploy]" >&2; exit 2 ;;
esac

cd "$(dirname "$0")/.."
[ -f "$file" ] || cp "$file.example" "$file"

for key in DB_PASSWORD KEYCLOAK_DB_PASSWORD KEYCLOAK_ADMIN_PASSWORD KEYCLOAK_WEB_CLIENT_SECRET \
           KEYCLOAK_PROVISIONER_SECRET NEXTAUTH_SECRET APP_SECRET_KEY SUPERADMIN_PASSWORD; do
  if ! grep -q "^$key=" "$file"; then
    echo "$key is not in $file; add it and run again" >&2
    continue
  fi
  current=$(value "$key" "$file")
  if [ -n "$current" ] && [ "$current" != "$(value "$key" "$file.example")" ]; then
    echo "$key kept (already set)"
    continue
  fi
  new=$(secret)
  # Keycloak requires a capital letter in this one
  [ "$key" = SUPERADMIN_PASSWORD ] && new="Icca-$new"
  sed -i.bak "s|^$key=[^ #]*|$key=$new|" "$file"
  echo "$key generated"
done
rm -f "$file.bak"
