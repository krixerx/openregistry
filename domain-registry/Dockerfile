# The domain registry's migrations, run on every `up` before PostgREST starts.
FROM flyway/flyway:13.13.0-alpine

COPY db/migration /flyway/sql

USER 10001

ENV FLYWAY_LOCATIONS=filesystem:/flyway/sql \
    FLYWAY_CONNECT_RETRIES=30 \
    FLYWAY_CLEAN_DISABLED=true

CMD ["migrate"]
