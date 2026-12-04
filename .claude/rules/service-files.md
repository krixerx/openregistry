---
paths:
  - "docs/business/services/**"
  - "cib7/src/main/resources/processes/**"
  - "cib7/src/main/resources/templates/**"
  - "backend/src/main/resources/registry/**"
  - "backend/src/main/resources/db/registry/**"
  - "backend/src/main/resources/consent/**"
  - "backend/src/main/resources/payment/**"
  - "backend/src/main/resources/documents.json"
  - "frontend/public/content/**"
---

# Service files

The specs under `docs/business/services/<service>/` are the source; the BPMN, DMN, templates, variable policies, schemas, registry, consent, payment and document descriptors, form definitions, service texts and MCP manifests are generated from them. Never hand-edit a generated file: change the spec (`service-spec`) and run `/service-builder`, then commit spec and output together. Check the result with the tests tagged `pack` (`docs/service-files.md`, "Checking the service files"). Owner: `process-modeller`.
