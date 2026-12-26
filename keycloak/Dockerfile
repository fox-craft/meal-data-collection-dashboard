# Keycloak with the ICCA realm built in, for deployment.
# The test users (published password) are removed; only super.admin and the service account remain.
# Local development mounts the full icca-realm.json over this (docker-compose.yml).
FROM alpine:3 AS realm
RUN apk add --no-cache jq
COPY icca-realm.json /realm.json
RUN jq '.users |= map(select(.username == "super.admin" or has("serviceAccountClientId")))' /realm.json > /icca-realm.json

FROM quay.io/keycloak/keycloak:26.0
COPY --from=realm /icca-realm.json /opt/keycloak/data/import/icca-realm.json
