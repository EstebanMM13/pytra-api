# Keep the full version at or above the server's (backup.sh warns when it falls behind): since 18.7 the
# server stores an internal column option (pg_attver) that an older pg_dump writes into dumps and an
# older Postgres then refuses to restore.
FROM postgres:18.7-alpine

# su-exec runs the throwaway restore-check cluster as the postgres user.
RUN apk add --no-cache aws-cli su-exec

COPY backup.sh verify-restore.sh /usr/local/bin/
RUN chmod +x /usr/local/bin/backup.sh /usr/local/bin/verify-restore.sh

CMD ["/usr/local/bin/backup.sh"]
