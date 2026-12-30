# Tech Stack

`pom.xml`, `package.json`, `pubspec.yaml` and the Dockerfiles hold the exact versions.

- **Engine (`cib7/`):** Java 25, Spring Boot 4, CIB seven 3.0, Postgres, Flyway. Maven.
- **Backend (`backend/`):** Java 25, Spring Boot 4, Postgres, Flyway. Maven.
- **Document service (`document-service/`):** Java 25, Spring Boot 4, Postgres, Flyway, RustFS S3. Maven. Internal API for the engine and the backend.
- **Document renderer (`document-renderer/`):** `pdfgenrs` (pinned image) with Typst templates and fonts, called by the document service only.
- **Frontend (`frontend/`):** TypeScript, React, Vite, plain CSS on tokens, Vitest. Node 24, npm 11 for lockfiles.
- **MCP (`mcp/`):** TypeScript, Vitest. Node 24.
- **Mobile (`mobile/`):** Flutter web, no platform folders committed.
- **Integrations (`patchbay/`):** Patchbay (`krixerx/patchbay`, pinned in `patchbay/Dockerfile`), packages as exported JSON, no code.
- **pdf-renderer (`pdf-renderer/`):** Node 24, Express, over Gotenberg.
- **Service files (`docs/service-files.md`):** BPMN, DMN, FreeMarker, form definitions and descriptors in the modules that read them, generated from the markdown specs in `docs/business/services/`.
- **Platform:** Keycloak OIDC, Graylog over GELF, nginx or Traefik ingress, Docker Compose.
