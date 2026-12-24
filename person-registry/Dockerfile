# openregistry-person-registry: the person registry's migrations, run once per `up` by the
# person-registry-migrate one-shot before PostgREST starts. The data model is the SQL in
# db/migration; PostgREST itself runs from its official image (deploy/docker-compose.yml).
#   docker build -t openregistry-person-registry person-registry
FROM flyway/flyway:13.13.0-alpine

COPY db/migration /flyway/sql

USER 10001

ENV FLYWAY_LOCATIONS=filesystem:/flyway/sql \
    FLYWAY_CONNECT_RETRIES=30 \
    FLYWAY_CLEAN_DISABLED=true

CMD ["migrate"]
