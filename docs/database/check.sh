#!/bin/sh
# Отдельный кластер без сети, портов, паролей и томов проекта.
set -eu
cd "$(dirname "$0")"
migration=../../src/main/resources/db/migration/V1__create_tenders_and_documents.sql
test -s "$migration" && test -s schema.sql && test -s checks.sql || exit 1

cat "$migration" schema.sql checks.sql | docker run --rm -i --network none --user postgres \
    --tmpfs /tmp:rw,mode=1777 --entrypoint sh postgres:17.12-alpine -ec '
    export PGHOST=/tmp PGDATA=/tmp/cluster
    initdb -A trust --no-locale -E UTF8 >/dev/null
    pg_ctl -l /tmp/server.log -o "-c listen_addresses= -k /tmp" -w start >/dev/null
    createuser --no-superuser reviewer
    createdb --owner=reviewer er_check
    psql -X -v ON_ERROR_STOP=1 -U reviewer -d er_check -c "SELECT version(), current_user" -f -
'
