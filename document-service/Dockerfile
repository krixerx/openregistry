# The document service image. Built from the repo root; the tests are skipped here.

FROM maven:3.10.2-eclipse-temurin-25 AS build
WORKDIR /build/document-service
COPY frontend/public/branding/ /build/frontend/public/branding/
COPY document-service/ .
# Maven only logs a missing resource folder, so a jar without the branding fails here.
RUN mvn -B -DskipTests clean package \
 && jar tf target/*.jar > /tmp/jar-content \
 && grep -q '^BOOT-INF/classes/branding/brand.json$' /tmp/jar-content

FROM eclipse-temurin:25.0.5.1_2-jre
# Unprivileged, and the jar is read-only to it (docs/security.md rule 11). Pebble goes
# because nothing starts it and the image scan flags its Go libraries.
# PACKAGES_REFRESH changes daily, so a cached layer cannot hide new Ubuntu fixes.
ARG PACKAGES_REFRESH
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y --no-install-recommends \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system --gid 10001 app \
 && useradd --system --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app \
 && rm -f /usr/bin/pebble
WORKDIR /app
COPY --from=build /build/document-service/target/*.jar app.jar
# Started only when JAVA_TOOL_OPTIONS names it (docs/logging.md).
ADD --chmod=0444 --checksum=sha256:da44154cea128257779c8a782b9651fd7c0c6aa177cd3810f9a867ac8509555d \
    https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.34.0/opentelemetry-javaagent.jar \
    opentelemetry-javaagent.jar
RUN chown app:app /app
USER 10001:10001
ENV SERVER_PORT=8086
EXPOSE 8086
ENTRYPOINT ["java", "-jar", "app.jar"]
