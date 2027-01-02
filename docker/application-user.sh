#!/usr/bin/env bash
# Makes the user of the database that the application logs in with, or gives it the password that DB_APP_PASSWORD has now.
# Docker runs this for an empty database. For one that exists, and after a change of the password:
#   docker compose exec postgres /docker-entrypoint-initdb.d/application-user.sh
# For a server: POSTGRES_USER needs only CREATEROLE, and PGHOST and PGPASSWORD say where and how it logs in.
# What the user may do is decided in ApplicationRights, after each migration.
set -euo pipefail

: "${DB_APP_USER:?Set DB_APP_USER}" "${DB_APP_PASSWORD:?Set DB_APP_PASSWORD}"
if [ "$DB_APP_USER" = "$POSTGRES_USER" ]; then
	echo "DB_APP_USER must not be the same as DB_USER, which may do everything." >&2
	exit 1
fi

settings=(--no-psqlrc --quiet --set ON_ERROR_STOP=1 --set "app_user=$DB_APP_USER"
	--username "$POSTGRES_USER" --dbname "$POSTGRES_DB")

psql "${settings[@]}" <<'SQL'
SELECT format('CREATE ROLE %I', :'app_user')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'app_user') \gexec
ALTER ROLE :"app_user" LOGIN;
-- Only what is there, because taking away a right also needs that right.
SELECT format('ALTER ROLE %I %s', rolname, without)
FROM pg_roles,
    LATERAL (VALUES (rolsuper, 'NOSUPERUSER'), (rolcreatedb, 'NOCREATEDB'), (rolcreaterole, 'NOCREATEROLE'),
        (rolreplication, 'NOREPLICATION'), (rolbypassrls, 'NOBYPASSRLS')) AS special (has, without)
WHERE rolname = :'app_user' AND has \gexec
SQL

# \password sends only a hash, so the password is never in a statement that PostgreSQL could log. It asks twice, and
# asks the terminal if there is one. setsid takes that away, so the answers come from here.
printf '%s\n%s\n' "$DB_APP_PASSWORD" "$DB_APP_PASSWORD" |
	setsid --wait psql "${settings[@]}" --file <(echo '\password :"app_user"') 2> >(grep -v "^Enter" >&2 || true)

echo "The user $DB_APP_USER can log in now."
