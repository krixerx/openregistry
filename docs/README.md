# Docs

**Audience:** AI agents (Claude, Copilot, Cursor, …) and developers reading the
repo for the first time. The top-level `README.md` is the human onboarding
entry point; these docs add the deeper, structured detail an AI needs to make
correct changes without re-deriving everything from source.

**Repo shape — one repository.** The CIB seven engine module (Spring Boot, `cib7/`),
the backend, the document service, the frontend (React + Vite, `frontend/`), the mobile app, the MCP
sidecar, the integration service (`patchbay/`), the Keycloak realm (`deploy/keycloak/`), Docker orchestration
(`docker-compose.yml`, `deploy/`) and these docs (`docs/`). Each module builds one
complete image. The services are files in the modules that read them,
generated from the specs in `docs/business/services/`; `service-files.md`
lists every file and its format.

Each topic doc below starts with a **When to read this** block and a stable
table of contents so it can be opened, skimmed, and closed in one pass.
(This index file is the exception — it exists to be skimmed in full.)

---

## Map — which doc answers what

The docs are split into two layers:

- **Platform docs** (this folder): how the platform works. Cross-cutting and
  service-agnostic; they hold for every service.
- **Service docs**, one folder per service under
  [`business/services/`](business/services/): the spec of the BPMN flow,
  forms, integrations and roles, which the service-builder generates the
  service files from.

| If you need to … | Read |
|---|---|
| Understand the runtime topology, request flow, deployment model | [`architecture.md`](architecture.md) |
| Write or change a service's files, or code that reads them: where each file lives, formats, what a service may do, the checks | [`service-files.md`](service-files.md) |
| Build a citizen portal or other client on the API, or change a citizen endpoint: the OpenAPI description, Swagger UI, sign-in | [`api.md`](api.md) |
| Deploy this stack to a server (admin-facing) | [`../deploy/README.md`](../deploy/README.md) |
| Operate a deployment: backups, upgrades, consoles, production gaps | [`deployment.md`](deployment.md) |
| Deploy from GitHub Actions, or work out why a CI run failed | [`ci-cd.md`](ci-cd.md) |
| Find a service's logs, add a log statement, follow a request, reach OpenObserve | [`logging.md`](logging.md) |
| Change the statistics page, its counting rules or who may see it | [`statistics.md`](statistics.md) |
| Touch React code: pages, forms, the form registry, the REST client, auth | [`frontend.md`](frontend.md) |
| Touch Java code: Spring Boot wiring, engine config, BPMN auto-deploy, the connector, Keycloak | [`cib7.md`](cib7.md) |
| Understand the auth chain end-to-end (SPA → JWT → engine identity) | [`architecture.md` § Security posture](architecture.md#security-posture-poc) + [`cib7.md` § Authentication and authorization](cib7.md#authentication-and-authorization) + [`frontend.md` § Authentication](frontend.md#authentication) |
| Add or change an endpoint, grant, variable, token link, integration or container (mandatory rules) | [`security.md`](security.md) |
| Write, change or review Java code: style, API, errors, data access, migrations, tests | [`java-rules.md`](java-rules.md) |
| Write or change any code: the security team's general secure coding rules (mandatory) | [`secure-coding.md`](secure-coding.md) |
| Reference the original platform design (its React form binding is superseded by Camunda forms) | [`human-role-react-forms-spec.md`](human-role-react-forms-spec.md) |
| Change a specific business service (flow, forms, integrations) | its spec in [`business/services/<service>/`](business/services/), then `/service-builder` |
| Add a new business service | an accepted OpenSpec change first ([`../CONTRIBUTING.md`](../CONTRIBUTING.md)), then the spec template in `.claude/skills/service-builder/spec-template/`, copied to `docs/business/services/<service>/` |
| Regenerate a service's flow diagram from its BPMN | [`../scripts/bpmn-to-mermaid.mjs`](../scripts/bpmn-to-mermaid.mjs) |
| See the high-level overview | top-level [`../README.md`](../README.md) |
| Run the stack locally, find the test logins and consoles | [`local-stack.md`](local-stack.md) |
| Add or modify a service, step by step | [`adding-a-service.md`](adding-a-service.md) |
| See how forms, connectors, decisions, timers and PDFs work, the project layout and design choices | [`how-it-works.md`](how-it-works.md) |
| Map the security controls to the OWASP Top 10 | [`owasp-mapping.md`](owasp-mapping.md) |
| Plan a rollout of new services: hours, roles, timeline | [`delivery-estimate.md`](delivery-estimate.md) |
| Open a pull request, or decide whether one may be merged | [`../CONTRIBUTING.md`](../CONTRIBUTING.md) |

### Services

Their specs live in `docs/business/services/`.

| Service | Process key | Spec |
|---|---|---|
| Vehicle Registration | `vehicleRegistration` | [`vehicle-registration/`](../docs/business/services/vehicle-registration/) |
| Estonian OÜ Registration | `businessRegistration` | [`business-registration/`](../docs/business/services/business-registration/) |

## Conventions

- **Code style — Google.** Java follows the
  [Google Java Style Guide](https://google.github.io/styleguide/javaguide.html);
  TypeScript / React follows the
  [Google TypeScript Style Guide](https://google.github.io/styleguide/tsguide.html).
  When in doubt, match the surrounding code.
- **BPMN files** live in
  `cib7/src/main/resources/processes/<service>/` and are auto-deployed on startup, one
  deployment per folder. See [`cib7.md`](cib7.md#bpmn-files) for the rules
  and how `camunda:formRef` wires a user task to a form.
- **Form id contract.** A BPMN user task carries
  `camunda:formRef="<id>" camunda:formRefBinding="deployment"`, and `<id>.form`
  is deployed with it; any portal draws it from
  `/api/tasks/{id}/form` (the backend reads the engine's deployed form with
  the caller's Bearer).
  Details: [`frontend.md`](frontend.md#schema-driven-forms).
- **Service docs are per service.** Anything specific to
  a single business service (its flow, forms, integrations, variables, roles)
  belongs in `docs/business/services/<service>/`, not in these
  platform docs. The platform docs describe how the platform works for every service;
  the service folder describes what one service does in particular.
- **Flow diagrams are generated, not hand-written.** Each service README
  embeds a mermaid diagram between `<!-- bpmn-diagram:start -->` and
  `<!-- bpmn-diagram:end -->` markers, regenerated by the service-builder
  after changing the BPMN; don't hand-edit the block.

## How to keep these docs healthy

- Update the doc in the same PR that changes the code it describes.
- Keep each file focused on its scope — don't duplicate content across files,
  cross-link instead.
- Platform vs service-specific: if a change touches one service only, it
  belongs to that service's spec. If it changes how every service must
  behave, it is a platform change: update the doc here, and
  `service-files.md` when a file format changes.
- Headings are stable anchors. Don't rename a section without checking inbound
  links from sibling docs.
- If a section grows beyond ~80 lines, consider splitting it into its own file.
