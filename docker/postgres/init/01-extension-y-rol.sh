#!/bin/bash
set -euo pipefail

: "${DB_READONLY_PASSWORD:?DB_READONLY_PASSWORD is required}"
: "${POSTGRES_USER:?POSTGRES_USER is required}"
: "${POSTGRES_DB:?POSTGRES_DB is required}"

psql -v ON_ERROR_STOP=1 \
  --username "$POSTGRES_USER" \
  --dbname "$POSTGRES_DB" \
  -v readonly_password="$DB_READONLY_PASSWORD" \
  -v dbname="$POSTGRES_DB" \
  -v admin="$POSTGRES_USER" <<'EOSQL'
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS hstore;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

SELECT format('CREATE ROLE bi_readonly LOGIN PASSWORD %L', :'readonly_password')
WHERE NOT EXISTS (
  SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'bi_readonly'
)
\gexec

GRANT CONNECT ON DATABASE :"dbname" TO bi_readonly;
GRANT USAGE ON SCHEMA public TO bi_readonly;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO bi_readonly;
ALTER DEFAULT PRIVILEGES FOR ROLE :"admin" IN SCHEMA public
  GRANT SELECT ON TABLES TO bi_readonly;
EOSQL
