---
name: backend-conventions
description: Rules for writing, changing or reviewing Java code in cib7/ (engine and plugins), backend/ (business API) and document-service/: identity, ownership, untrusted variables, error handling and logging, registry integrations, write races, configuration, and Spring Boot 4 tests. Use before changing a controller, filter, security config, entity, migration, delegate, application*.yaml or a Java test, and when running /review.
---

# Backend conventions

The rule table for Java changes in `cib7/`, `backend/` and `document-service/`. Where a rule is already written down in
`CLAUDE.md` or `docs/security.md`, the table points there and this file does not repeat it; read the
pointed section when your change touches the rule. Rules with a Details section below are lessons
from a sibling project (roppoc) and the team's harid backend practices that this repository had not
recorded yet.

The general Java rules (JV, API, EH, DA, DB and TS: style, controllers, errors, data access, migrations,
tests) are in `docs/java-rules.md`. Read it too before changing Java code; `/review` checks both.

Severity: **BLOCKER P1** is a security or data-integrity fault, **BLOCKER P2** a fault that breaks
behaviour, **BLOCKER P3** a quality fault; all three block a commit. **WARNING** needs a stated reason
to skip. **INFO** is advice. `/review` uses these levels.

## Rules

| ID | Severity | Rule | Where |
|---|---|---|---|
| B1 | BLOCKER P1 | No wildcard engine grants for applicants | `docs/security.md` §1 |
| B2 | BLOCKER P1 | Client-written variables pass `variable-policy.json` and the form schema; system variables are server-side only | `docs/security.md` §2 |
| B3 | BLOCKER P1 | Every id or key a caller passes is checked against the caller; unknown and forbidden both answer 404 | `docs/security.md` §6 |
| B4 | BLOCKER P1 | Every `/api` path is public, internal or JWT; `SecurityConfig` ends deny-all | `docs/security.md` §5 |
| B5 | BLOCKER P1 | Capability links minted server-side, bound and never returned to other parties | `docs/security.md` §3 |
| B6 | BLOCKER P1 | Identify a user by the username claim, never `Authentication.getName()` | [B6](#b6) |
| B7 | BLOCKER P1 | The caller's scope goes into the query, never into a filter on its answer | [B7](#b7) |
| B8 | BLOCKER P1 | No check-then-act on writes | [B8](#b8) |
| B9 | BLOCKER P1 | Every security fix lands with a negative test | `docs/security.md` §13 |
| B10 | BLOCKER P2 | An entity change ships a Flyway migration; a CIB seven bump ships an engine migration | [B10](#b10) |
| B11 | BLOCKER P2 | Variables over ~4 kB are `byte[]` | [B11](#b11) |
| B12 | BLOCKER P2 | A registry or integration call keeps "found", "not found" and "failed" apart; an absent record derives nothing | [B12](#b12) |
| B13 | BLOCKER P2 | Every endpoint has authorization tests: allowed role, wrong role, another person's object, no token | [B13](#b13) |
| B14 | BLOCKER P2 | A refusal test asserts status and message; an absence is asserted only after asserting success | [B14](#b14) |
| B15 | BLOCKER P2 | A test pins every property it asserts on | [B15](#b15) |
| B16 | BLOCKER P2 | Context tests pass with no Docker and no network | [B16](#b16) |
| B17 | BLOCKER P2 | Jackson 3 in `backend/` (one exception: `forms.FormSchemas`); new `cib7/` code uses Jackson 3, existing Jackson 2 code crosses into Spin only as JSON text | [B17](#b17) |
| B18 | WARNING | A request that fails leaves a log line, at a level that fits its cause | [B18](#b18) |
| B19 | WARNING | A lookup before a form is advisory; the process decides | [B19](#b19) |
| B20 | BLOCKER P3 | Fixture dates that a validity period is measured against are relative | [B20](#b20) |
| B21 | BLOCKER P3 | `MdcUserFilter` stays after Spring Security; logs and traces leave through the OpenTelemetry agent | [B21](#b21) |

## The document service

`document-service/` follows the rules above and the `spring-boot-template` plugin's `conventions`
skill. Where they differ, this holds there and nowhere else:

| Subject | In `document-service/` |
|---|---|
| Beans in tests | constructor parameters, through `junit-platform.properties`; no `@Autowired` anywhere |
| Test client | `RestTestClient` on a real port; `ApiTest` is the base class |
| Errors | Problem Details with a `code`, made only in the `errors` package; the text names fields, never values |
| Settings | records with `@ConfigurationProperties`; one that holds a secret overrides `toString` |
| B4, B13 | the callers are systems: `SecurityConfig` lists the calls of each and ends deny-all; a new call gets a test without a token and with the engine's |
| B16 | the exception is `PostgresTest`, skipped without Docker; `PostgresRunsInCiTest` fails in CI when it would be |
| Ids | UUIDs given by the application; records never change, so no `@Version` |
| Database constraints | named: `pk_`, `uk_`, `ck_`, `ix_` |

Not taken from the plugin: its group id and version, packages by layer, identity columns, `PagedModel`,
OpenAPI, Kubernetes and CircleCI.

## Details

### B6

**BLOCKER P1.** Identify a user by the username claim, never `Authentication.getName()`.

With a Keycloak JWT, `Authentication.getName()` is the `sub` claim, a UUID. Anything that stores or
compares an identity (case starter, storage prefix `pending/<user>/`, MDC `user_id`) reads the
configured username claim. `MdcUserFilter` does this and falls back to `getName()` only for
client-credentials tokens, where the client id is the best answer; keep that shape. `@WithMockUser`
hides the difference, because there `getName()` *is* the username, so identity code is tested with a
real JWT whose `sub` differs from the username.

*From roppoc.*

### B7

**BLOCKER P1.** The caller's scope goes into the query, never into a filter on its answer.

When a user may only see their own cases, files or tasks, the restriction is part of the engine query
(`startedBy`, `taskAssignee`, `processInstanceIds`) or the SQL, not a `stream().filter(...)` over
everything. Filtering afterwards loads every user's data into a response meant for one, and its cost
grows with the whole deployment instead of with the answer.

*From roppoc.*

### B8

**BLOCKER P1.** No check-then-act on writes.

A query that checks existence or state followed by a separate write can be invalidated between the
two. Use the affected row count of a conditional update or delete, a unique constraint, `@Version`
optimistic locking (the backend already has two), or a row lock. Pre-checks are fine for reads.

**Detect:** `existsBy...`/`findBy...` followed by `save`/`delete` on the same entity with no
constraint, version or lock behind it.

*From the harid backend practices, adapted to JPA.*

### B12

**BLOCKER P2.** Keep "found", "not found" and "failed" apart; an absent record derives nothing.

A call to a registry or an outside system has at least three outcomes, and collapsing a timeout into
"not found" tells a citizen their input is wrong during an outage. When the record is absent, derived
fields stay `null`; a default (`false`, `0`) is a statement about a person nobody could find, and a
decision table may refuse or approve them on it.

*From roppoc.*

### B13

**BLOCKER P2.** Every endpoint has authorization tests.

For each endpoint: each allowed role (applicant, civil servant, `statistics-viewer` where relevant),
a role that is not allowed (403), an allowed role reaching **another person's** object (404, B3), and
no token (401). Capability endpoints add an expired, wrong-party and wrong-round token. This is the
concrete shape of `docs/security.md` §13 for endpoints.

*From the harid integration-test practices.*

### B14

**BLOCKER P2.** A refusal test asserts status and message; an absence is asserted only after success.

- For a 4xx, assert the status **and** part of the body, so the test proves it hit the refusal it was
  written for.
- Assert success before asserting that a body does **not** contain something. A "does not contain the
  officer's name" check passes against a 404 while the leak is live; this happened in roppoc.
- Compare statuses with `HttpStatus` constants; use `containsExactly` when the expected set is known.

*From harid and roppoc.*

### B15

**BLOCKER P2.** A test pins every property it asserts on.

An exported OS environment variable outranks every `application*.yaml`, including
`application-test.yaml`. A developer shell with a deploy value exported (`INTERNAL_TOKEN`,
`PATCHBAY_API_KEY`, client secrets) arms the app under test with it while the test still presents the
literal, and the failure points at the security chain. Set asserted values in
`@SpringBootTest(properties = ...)` or `@TestPropertySource`, which the shell cannot beat. Never add a
`src/test/resources/application.yaml`: it replaces the main file instead of layering onto it.

*From roppoc.*

### B16

**BLOCKER P2.** Context tests pass with no Docker and no network.

CI runners have neither the compose stack nor spare cores. A test that boots the full context and
dials Keycloak, Patchbay or Postgres at startup passes on a developer machine with the stack up and
fails on the runner. Disable such clients through test properties, or use Testcontainers in a test
that skips without Docker.

*From roppoc.*

### B17

**BLOCKER P2.** Jackson 3 in `backend/`; new `cib7/` code uses Jackson 3, existing Jackson 2 code crosses into Spin only as JSON text.

Spring Boot 4 configures Jackson 3 (`tools.jackson.databind.ObjectMapper`); its read failures are
unchecked. `backend/` uses it throughout, with one exception: `forms.FormSchemas` runs the engine's
form schemas through `json-schema-validator` 2.x, which needs Jackson 2. It is the only backend
class that may import `com.fasterxml.jackson`, and values cross into it and its failures out as
JSON text and strings, never as a Jackson node. Since CIB seven 3.0 the Spin JSON dataformat is built on
Jackson 3 too. `cib7/`'s policy, consent and document code still uses `com.fasterxml.jackson`, which
reaches it only through `json-schema-validator` 2.x; it hands Spin JSON text
(`SpinValues.jsonValue(String)`, `toString()`), never a Jackson node, and a new class must keep it that
way or use Jackson 3. Boot 4 tests use `MockMvcTester` or `RestTestClient` (no `TestRestTemplate`)
and `@MockitoBean`.

*From roppoc, adjusted to this repository's two modules.*

### B18

**WARNING.** A request that fails leaves a log line, at a level that fits its cause.

`com.openregistry.backend.errors.ApiExceptionHandler` answers every refusal Spring raises (and any unexpected
exception) with the `{code, message}` envelope and logs it: 5xx at ERROR with the stack trace, 404 at
DEBUG, other 4xx at WARN. A 404 is usually an unmatched path or a registry miss, often anonymous, so
WARN per request would be noise and a cheap log flood. A controller that words its own refusal returns
a `ResponseEntity` and bypasses the handler, so when that refusal matters for operations or security
(ownership refusals, capability-link failures, policy rejections), log it at WARN with the reason,
without the token or other secrets. The handler logs the route pattern, never the raw path, because a
public path carries a capability token; for the same reason an exception thrown on `/api/public/**`
must not put a path value in its message, since a 5xx logs it. A failure that leaves no log costs more
to find than the bug costs to fix.

*From roppoc.*

### B19

**WARNING.** A lookup before a form is advisory; the process decides.

A lookup that prefills a form may warn but must not block submission. The BPMN/DMN that judges the
submission decides, and it must handle the "not found" branch. A gate in the browser moves a decision
out of the model and makes that branch unreachable.

*From roppoc.*

### B20

**BLOCKER P3.** Fixture dates are relative.

Test and seed data that a validity period is measured against (document expiry, consent round
expiry, payment deadlines) use offsets from today, not calendar dates, or the happy path starts failing
on a schedule.

*From roppoc.*

### B10

**BLOCKER P2.** An entity change ships a Flyway migration; a CIB seven bump ships an engine migration.

**An entity change needs a backend migration.** Hibernate runs with
`ddl-auto: validate`, so a new or changed column without a
`backend/src/main/resources/db/migration/V<n>__*.sql` stops the backend at
startup.

**A CIB seven upgrade needs a Flyway migration.** `schema-update` is `false`:
the engine only checks that the schema version equals its own and refuses
to start otherwise (`true` would create missing tables but never apply an
upgrade). Bumping `cibseven.version` therefore means adding a
`V<n>__CibSeven...` Java migration next to `V1__Baseline` that runs the
new jar's `db/upgrade/<db>_engine_<from>_to_<to>.sql`.
`ProcessEngineAfterFlywayDetector` (registered in `META-INF/spring.factories`)
makes the engine wait for Flyway; without it the engine may build first.

### B11

**BLOCKER P2.** Variables over ~4 kB are `byte[]`.

**Variables over ~4 kB must be `byte[]`.** The engine schema (H2 and Postgres
alike) stores String/Text variables in a `VARCHAR(4000)` column, so a large String fails during the history flush. PDFs
and similar payloads are decoded to `byte[]` with the `pdf` helper bean
(`PdfHelper.java`) so they spill to `ACT_GE_BYTEARRAY`, and re-encoded to base64
in the FreeMarker payload at send time.

### B21

**BLOCKER P3.** `MdcUserFilter` stays after Spring Security; logs and traces leave through the OpenTelemetry agent.

**`JAVA_TOOL_OPTIONS` in the compose file is what sends logs and traces.** It starts the
OpenTelemetry agent that each Java image holds; the code has no appender and no exporter. A bare
`mvn spring-boot:run` logs to the console only, on purpose. The agent sends only the MDC keys the
compose file names, so a new key needs adding there (`docs/logging.md`).

**`user_id` in logs comes from the MDC, set after Spring Security.**
`MdcUserFilter` is registered at servlet order `-99`, one step after Spring
Security's chain at `-100`. Move it earlier and it silently sees an empty
`SecurityContext` and logs no user at all.
