# The engine image: CIB seven, the plugins, every service's engine files and the
# branding for the PDFs. Built from the repo root; the tests are skipped here.

FROM maven:3.10.2-eclipse-temurin-27 AS build
WORKDIR /build/cib7
COPY frontend/public/branding/ /build/frontend/public/branding/
COPY cib7/ .
# Maven only logs a missing resource folder, so a jar without the branding fails here.
RUN mvn -B -DskipTests clean package \
 && jar tf target/*.jar > /tmp/jar-content \
 && grep -q '^BOOT-INF/classes/branding/brand.json$' /tmp/jar-content \
 && grep -q '^BOOT-INF/classes/processes/' /tmp/jar-content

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
COPY --from=build /build/cib7/target/*.jar app.jar
RUN chown app:app /app
USER 10001:10001
ENV SERVER_PORT=8080
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
