# Services

The specs of every OpenRegistry service: `vehicleRegistration` and
`businessRegistration`, in `en` and `es`. Each spec is the source of the
files generated from it, which live in the modules that read them;
[`docs/service-files.md`](../../service-files.md) lists every file and its
format. A new service is a new folder here.

## Where the files are

| Path | What |
|---|---|
| `docs/business/services/<service>/` | the specs, and `build/` (MCP manifests) |
| `cib7/src/main/resources/processes/`, `templates/`, `documents/` | BPMN, DMN, variable policies, form schemas, payload templates, PDF and email documents |
| `domain-registry/db/migration/V1.<n>__<entity>.sql` | the registries: table, seed, API functions and grants |
| `backend/src/main/resources/consent/`, `payment/` | co-signing, fees |
| `document-service/src/main/resources/documents.json` | document categories |
| `frontend/public/content/` | catalog, form definitions, texts in every language |
| `frontend/public/branding/` | logo, colours, portal name |
| `deploy/keycloak/openregistry-users-0.json` | the realm's users (they join the realm's groups) |

## Changing a service

Specs first: edit the markdown under `docs/business/services/<service>/`,
run `/service-builder` in Claude Code, and commit the spec with what it
generated as one change. Never hand-edit a generated file. Then run the
checks of the service files:

```bash
mvn -f cib7/pom.xml test -Dgroups=pack && mvn -f backend/pom.xml test -Dgroups=pack
cd frontend && npm test -- --run src/pack
```

A merge to `main` publishes the images (`docker-publish.yml`),
`openregistry-<module>` tagged with the commit's short SHA.
