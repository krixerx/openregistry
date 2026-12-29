---
paths:
  - "docs/business/services/**"
  - "cib7/src/main/resources/processes/**"
  - "cib7/src/main/resources/templates/**"
  - "domain-registry/db/migration/V1.*"
  - "backend/src/main/resources/consent/**"
  - "backend/src/main/resources/payment/**"
  - "document-service/src/main/resources/documents.json"
  - "frontend/public/content/**"
---

# Service files

The specs under `docs/business/services/<service>/` are the source; the BPMN, DMN, templates, variable policies, schemas, the domain registry's per-entity SQL, the consent, payment and document descriptors, form definitions, service texts and MCP manifests are generated from them. Never hand-edit a generated file: change the spec (`service-spec`) and run `/service-builder`, then commit spec and output together. Check the result with the tests tagged `pack` (`docs/service-files.md`, "Checking the service files"). Owner: `process-modeller`.
