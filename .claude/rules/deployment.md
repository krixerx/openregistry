---
paths:
  - "docker-compose*.yml"
  - "deploy/**"
  - "keycloak/**"
  - "traefik/**"
  - "**/Dockerfile*"
  - "**/nginx.conf"
  - ".github/workflows/**"
---

# Deployment files

Load `deployment-conventions` before changing these. Owner: `architect`. Smoke tests in `deploy.sh` must not name a service.
