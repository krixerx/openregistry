# The pinned Patchbay release with our integration packages, imported at every start in
# the order of their folder names (README.md).

FROM alpine:3.25.1 AS packages
RUN apk add --no-cache zip
COPY packages/ /src/
RUN mkdir /import \
 && cd /src \
 && for d in */; do \
      name="${d%/}"; \
      (cd "$name" && zip -qrXD "/import/${name}.zip" .); \
    done \
 && ls /import/*.zip

FROM krixerx/patchbay:0.1.0
# The upstream image already runs as uid 10001.
COPY --from=packages /import/ /import/
ENV MAPPER_IMPORT_DIR=/import
