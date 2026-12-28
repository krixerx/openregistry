# Add or modify a service

Services are **spec-first**: the spec under `docs/business/services/<service>/`
is the source and the generated files live in the modules. The analyst
owns the markdown; everything else is generated from it. No one hand-edits
BPMN or a form definition.

```
  1) Analyst writes spec        2) Service builder generates              3) Check + test      4) Commit
  docs/business/services/  ─▶  cib7/…/processes/<service>/*.bpmn, *.dmn ─▶  module tests (CI) ─▶  git, one
    <service>/                  cib7/…/templates/*.json.ftl                images on a          atomic
      README.md                 cib7/…/processes/<service>/*.form          test instance        change
      forms/*.md                backend/src/main/resources/ descriptors
      service-tasks/*.md        MCP manifest (build/)
      decisions/*.md (DMN)      README.md ▶ mermaid
```

## 1. Define (analyst — markdown only)

One folder per service under `docs/business/services/<service>/`.
Two starting points:

- **Blank skeleton** — the service-builder skill's `spec-template/`
  ([here](../.claude/skills/service-builder/spec-template/)) has empty
  `README.md`, `forms/example-form.md`, `service-tasks/example-task.md`,
  and `decisions/example-decision.md` with placeholder fields and inline
  documentation on every section.
- **Worked example** —   [`vehicle-registration/`](business/services/vehicle-registration/README.md)
  is the canonical filled-in spec. Read it side-by-side with the templates
  to see what good looks like.

The folder is the **single source of truth**; if a fact isn't in the spec,
the builder won't emit anything for it. The spec also carries the service's
tests as examples (decisions, fees, submissions, form behaviour, templates,
flow scenarios), which the module test suites run.

What the spec must cover:

| File | Defines | Becomes |
|---|---|---|
| `README.md` | Flow narrative, mermaid diagram, role/authorization matrix, process variables, state fee, write policy, flow scenarios | BPMN skeleton, fee descriptor, variable policy; the mermaid block is rewritten from the generated BPMN |
| `forms/<form-id>.md` | One file per user task: form id, audience, fields (name / type / required / validation), actions, send-back behaviour, submission and behaviour examples | A Camunda form `cib7/src/main/resources/processes/<service>/<form-id>.form` with its texts, a value schema, the MCP entry; one `<bpmn:userTask camunda:formRef="<form-id>" camunda:formRefBinding="deployment">` |
| `service-tasks/<task-id>.md` | One file per integration: HTTP method + URL, headers, payload template, response mapping, async semantics, examples | One `<bpmn:serviceTask>` with the `http-connector`; its FreeMarker payload under `cib7/src/main/resources/templates/` |
| `decisions/<decision-id>.md` (optional) | DMN inputs, outputs, hit policy, rules table, examples | One `.dmn` file in `cib7/src/main/resources/processes/<service>/`; one `<bpmn:businessRuleTask camunda:decisionRef="...">` |

**Conventions the builder relies on:**

- Form ids and task ids are kebab-case and globally unique (the builder
  refuses duplicates).
- Process variable names are spelled exactly the same in `README.md`,
  every form spec, every service-task spec, and every decision spec —
  `firstName`, not `first_name` in one and `firstname` in another.
- Roles use **slash-less** Keycloak group ids (`applicant`, not `/applicant`)
  in `candidateGroups`; see the project memory on
  [cibseven-keycloak group-path stripping](cib7.md#bpmn-files).
- Large variables (PDFs, images, anything > 4 kB) are declared as `byte[]`
  in the variables table so the engine spills them to `ACT_GE_BYTEARRAY`
  — see [`docs/cib7.md` § Large process variables](cib7.md#large-process-variables-bytes-typed).
- DMN files **must** declare `historyTimeToLive` (CIB seven hard rule).

## 2. Generate (service-builder skill)

Run `/service-builder` on the service. It reads every
markdown file, validates them
against the conventions above, and rewrites the generated files in place:
`cib7/src/main/resources/processes/<service>/` (BPMN, DMN, variable policy,
value schemas, Camunda forms), `cib7/src/main/resources/templates/`,
`frontend/public/content/locales/`,
`backend/src/main/resources/` (registries, co-signing, fees, document
categories), the MCP
manifests under `docs/business/services/<service>/build/`, and the mermaid
block in the service README.

**Modifications work the same way** — edit the markdown, re-run the
builder, and the generated files are rewritten. Never hand-edit generated
files; the next builder run will overwrite the change. A need the formats
cannot express (a new field type, a TSX form, a new bean) is a code change,
not something to work around in the spec.

## 3. Check and test

- **Checks:** the module test suites check formats, security rules and the
  spec's own examples on every pull request (`quality.yml`); the JUnit ones
  are tagged `pack` (`mvn -f cib7/pom.xml test -Dgroups=pack`, and
  `cd frontend && npm test -- --run src/pack`).
- **Run it:** `docker-publish.yml` builds the images of the commit; deploy that commit to a test instance
  (`deploy/`, the Deploy to VM workflow takes the commit as input) and walk
  the happy path and at least one edge case:
  1. **PartA — start the service as `bart`**, fill each user form, watch
     the row in **My cases** advance through each step.
  2. **PartB — pick up the task as `homer`**, exercise every gateway
     branch (approve, send-back, timer-driven side effects, …).
  3. Check the **Mailpit** inbox for the notification emails the flow
     emits.
  4. Check the back office's **Incidents** page for incidents; an
     incident means the engine hit something the spec didn't cover — fix
     the spec, re-run the builder, redeploy.

Locally, `docker compose up --build` runs every service.

## 4. Commit

Commit the spec **and** the generated files in a single atomic change, so
every commit builds and passes the checks. A commit message of the
form `<service>: <what changed in the spec>` keeps `git log` readable from
the analyst's perspective.
