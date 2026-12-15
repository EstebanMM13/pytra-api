#!/bin/sh
# Dumps the Pytra database to the Railway bucket and keeps only the newest KEEP_BACKUPS dumps
# (buckets have no lifecycle rules). Runs as a Railway cron job, so it must exit when done.
set -eu

: "${DATABASE_URL:?DATABASE_URL is required}"
: "${BUCKET:?BUCKET is required}"
: "${ENDPOINT:?ENDPOINT is required}"
KEEP_BACKUPS="${KEEP_BACKUPS:-30}"

name="pytra-$(date -u +%Y-%m-%dT%H%M%SZ).dump"
file="/tmp/$name"

# Only a warning: a newer server minor rarely matters, and the restore check catches it when it does.
server_version="$(psql "$DATABASE_URL" -tAc "SELECT current_setting('server_version_num')::int" || true)"
client_version="$(pg_dump --version | sed -E 's/^[^0-9]*([0-9]+)\.([0-9]+).*$/\1 \2/' | awk '{print $1 * 10000 + $2}')"
if [ "${server_version:-0}" -gt "${client_version:-0}" ] 2>/dev/null; then
    echo "WARNING: the server (version $server_version) is newer than pg_dump ($client_version):" \
        "update the postgres image in ops/db-backup/Dockerfile and redeploy pytra-db-backup" >&2
fi

# Read before dumping, so a deploy that migrates the source during the check cannot reject a good dump.
flyway_version="$(verify-restore.sh --flyway-version "$DATABASE_URL")"
pg_dump --format=custom --file="$file" "$DATABASE_URL"
# A dump that does not restore is not a backup: on failure nothing is uploaded and no old dump is deleted.
verify-restore.sh "$file" "$DATABASE_URL" "$flyway_version"
aws s3 cp "$file" "s3://$BUCKET/$name" --endpoint-url "$ENDPOINT" --only-show-errors
echo "Uploaded $name ($(wc -c < "$file") bytes)"

# Names sort chronologically, so everything after the newest KEEP_BACKUPS is old.
aws s3 ls "s3://$BUCKET/" --endpoint-url "$ENDPOINT" \
    | awk '{print $4}' \
    | grep -E '^pytra-.*\.dump$' \
    | sort -r \
    | tail -n +"$((KEEP_BACKUPS + 1))" \
    | while read -r old; do
        aws s3 rm "s3://$BUCKET/$old" --endpoint-url "$ENDPOINT" --only-show-errors
        echo "Deleted $old"
    done
