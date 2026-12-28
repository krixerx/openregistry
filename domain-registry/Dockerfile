# The domain registry's migrations, run on every `up` before PostgREST starts.
FROM flyway/flyway:13.15.0-alpine

# PACKAGES_REFRESH changes daily, so a cached layer cannot hide new Alpine fixes. The image
# scan flags these unused drivers; Flyway does not start without some of the others.
ARG PACKAGES_REFRESH
RUN apk upgrade --no-cache \
 && cd /flyway/drivers \
 && rm -r couchbase gcp databricks-jdbc-*.jar mssql-jdbc-*.jar

COPY db/migration /flyway/sql

USER 10001

ENV FLYWAY_LOCATIONS=filesystem:/flyway/sql \
    FLYWAY_CONNECT_RETRIES=30 \
    FLYWAY_CLEAN_DISABLED=true

CMD ["migrate"]
