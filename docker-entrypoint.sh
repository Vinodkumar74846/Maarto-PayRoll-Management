#!/bin/sh
set -eu

if [ -z "${DB_URL:-}" ] && [ -n "${DATABASE_URL:-}" ]; then
  case "$DATABASE_URL" in
    postgresql://*@*)
      DB_URL="$(printf '%s' "$DATABASE_URL" | sed -E 's#^postgresql://[^@]+@#jdbc:postgresql://#')"
      export DB_URL
      ;;
    *)
      echo "DATABASE_URL must be a PostgreSQL connection URL." >&2
      exit 1
      ;;
  esac
fi

exec java -jar /opt/maarto/app.jar
