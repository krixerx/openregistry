---
name: process-testing
description: "How a service and its files are tested here: service examples in the spec, flow scenarios, DMN examples, the checks of the service files (tests tagged `pack`), and the Playwright suite in e2e/. Use before adding or changing a service example or a check of the service files, when one fails, and when deciding what proves a service works."
---

# Testing services

The checks of the service files are ordinary tests in the module suites. The JUnit ones are tagged
`pack`, so `mvn -f cib7/pom.xml test -Dgroups=pack && mvn -f backend/pom.xml test -Dgroups=pack`
runs only those; in the frontend they are `src/pack` (`npm test -- --run src/pack`), in `mcp/`
`src/services/pack.test.ts`. The full suites (the quality gates in `CLAUDE.md`) run them all.

## Service examples are tests

Examples in the spec run as tests, written from the policy and never read off generated output
(`docs/service-files.md` holds the format):

| Spec section | Test |
|---|---|
| `decisions/<id>.md` `## Examples` | `DecisionExamplesTest` |
| README `### Fee examples` | `FeeExamplesTest` |
| `forms/<id>.md` `## Submission examples` | `SubmissionExamplesTest` |
| `forms/<id>.md` `## Behaviour examples` | `frontend/src/pack/behaviour.test.ts` |
| `service-tasks/<task>.md` `## Example` | `TemplateExamplesTest` (adds a hostile suffix; a request for a PDF is checked against the document service's schema) |
| README `## Flow scenarios` | `FlowScenariosTest` |

Each is required where its section exists; flow scenarios are recommended.

- **Decisions:** the test runs the service's DMN directly, and each row must match exactly one rule. `## Examples without <rule>` removes a demo rule first.
- **Flow scenarios:** steps are `expectTask`, `complete`, `expectVariables`, `expectWaitingAt`. The job executor is off, so a case stops at its first async step and no connector calls out. A flow scenario proves routing; a template example proves the integration payload.
- **Running cases:** `LegacyCaseTest` takes the frozen process models in `legacy-cases/` through invoice and certificate, and `LegacyFilesTest` refuses a change to a file they use.
- **`ServiceSpecsTest`** ties specs to the BPMN: one spec per service task naming its `**BPMN task id:**`, no stale specs, the spec's template block equal to the template file, and a `decisions/<id>.md` for every `decisionRef`.

## End to end

`e2e/` is Playwright and targets the public VM by default (`https://companylab.ai`); `E2E_BASE_URL`
overrides it. Set `E2E_BASE_URL` to a local stack before you write anything that starts a case,
because such a test leaves data behind on the shared VM. Today's tests only log in and navigate.
No CI job runs `e2e/`.
