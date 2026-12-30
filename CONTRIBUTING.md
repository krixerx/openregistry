# Pull request policy

A pull request is merged only when it fits the architecture described in
`CLAUDE.md` and `docs/architecture.md`, follows the rules in the conventions
skills (`.claude/skills/*-conventions`, `process-artifacts`) and
`docs/security.md`, and passes the quality gates. A pull request that brings
a new architectural element without an accepted OpenSpec change is closed,
however good the code is.

## Two kinds of change

Every pull request is either a service change or a core change. The test is
`docs/service-files.md`: a change only to the
[files a service consists of](docs/service-files.md#where-each-file-lives),
in the formats that page describes, is a service change. Anything on its list
of [what a service cannot do](docs/service-files.md#what-a-service-cannot-do),
and any change to how the platform works, is a core change.

### Service change

Allowed without an OpenSpec change when it changes an existing service:

- the spec under `docs/business/services/<service>/` (flow, forms, service
  tasks, decisions, data, consent, documents, texts);
- the files `/service-builder` generates from it, committed in the same pull
  request as the spec, never hand-edited;
- hand-designed PDF and email documents in `cib7/src/main/resources/documents/`;
- a new Patchbay integration package or a new version of one, made as
  `docs/service-files.md` § Adding an integration describes. External systems
  are reached only through Patchbay.

A **new service** starts with an OpenSpec change (`openspec-propose`) that names
the service, its parties, its forms and the integrations it needs. Once the
proposal is accepted, the service spec is written with `service-spec` and the
files are generated with `/service-builder` (`openspec-apply-change` routes this to the
`process-modeller`). If the service needs something the platform does not
offer, that part is a core change and goes into the same proposal.

### Core change

Everything else: Java, TypeScript and Dart code, configuration, the form
definition format, deployment files, CI, the skills and agents in
`.claude/`, and the platform docs.

A core change needs an accepted OpenSpec change before the implementation
pull request is opened, so a new mechanism is agreed on before anyone builds
on it. Accepted means the maintainer has merged the proposal
(`openspec/changes/<name>/` with `proposal.md`, `design.md`, `specs/` and
`tasks.md`, made with `openspec-propose`) to `main` in a pull request of its
own. The implementation pull request then follows its `tasks.md`. These
always count as needing one:

- a new HTTP endpoint, a change to `SecurityConfig`, grants, roles or the
  variable policy;
- a new file format, or a new field or field type in an existing one (form
  definitions, registries, consent, payment, documents);
- a new dependency in a `pom.xml` or `package.json`, a new module, container
  or external service;
- a new pattern where the codebase already has one (a state library, a
  component library, a second HTTP client, an engine call to anything other
  than Patchbay, the backend and the domain registry);
- a change to `docs/security.md` or to the formats in `docs/service-files.md`;
- a new or changed rule in `.claude/skills/`, or a change to `.claude/agents/`
  or `.claude/commands/`.

A small core fix may skip OpenSpec when it adds none of the above: a bug fix
or a UI adjustment inside existing components, styles and texts, with a test
where the behaviour changed. If a reviewer finds it touches one of the items
above, it needs a proposal after all.

## Rules for every pull request

- **One change per pull request**, tied to one ticket (`COL-<n>` in the
  title). Split unrelated work.
- **Based on `main` and holding only its own commits.** A pull request that
  needs another open one is a draft until that one is merged, and then is
  rebased. A pull request that contains another one's commits is not
  reviewed.
- **Google style.** Java follows the Google Java Style Guide and TypeScript
  the Google TypeScript Style Guide. `spotless:check`, the formatters and the
  linters in `quality.yml` are the check. CI runs only the quality jobs the
  pull request's files select (`docs/ci-cd.md`, "CI path filters"), so read
  its `ci-ok` job, not the list of jobs: a skipped job is not a gap, and a
  red `ci-ok` is not reviewed. The local commands in `CLAUDE.md` stay the
  full set. While GitHub Actions is turned off for this repository no `ci-ok`
  appears: run those commands yourself and paste their result into the
  description.
- **Comments** follow `.claude/rules/code-comments.md`, in configuration and
  scripts too. `node scripts/check-comments.mjs` checks the length of headers.
- **Tests** prove the change: service examples for a service change, unit or
  component tests for core code, a negative test for every security fix.
- **A PDF template** comes with its descriptor, schema and examples
  (`docs/service-files.md`, "PDF documents"); say in the description that you
  looked at the PDFs.
- **Docs** change in the same pull request as the code they describe.
- **`/review` verdict** (the project command in `.claude/commands/review.md`,
  run by the author on the branch against `main`) is PASSED or ALLOWED WITH
  WARNINGS, with the warnings answered in the description. The maintainer
  runs it again before merging. BLOCKED is not merged.
- **The description** says what changed and why, which kind of change it is,
  and links the OpenSpec change where one is needed. The template in
  `.github/pull_request_template.md` asks for this.

## Platform versions

A pull request does not change the major version of a framework, runtime or
platform component. They stay at the versions on `main`:

- runtimes: JDK 25, Node 24 and the base images built on them;
- frameworks: Spring Boot, CIB seven, React and React DOM, MUI, Vite,
  TypeScript, ESLint;
- platform services: Keycloak, PostgreSQL, Patchbay, Gotenberg, pdfgenrs, RustFS,
  Traefik and nginx;
- logging: Graylog and its stores, MongoDB (`graylog-mongodb`) and OpenSearch.

Such an upgrade is a core change. The maintainer does it through an OpenSpec
change, moving the related packages together (React with React DOM and their
types, ESLint with its plugins) and, where a data volume is involved,
upgrading it one major at a time by hand. Minor and patch updates of these are
allowed.

## Dependabot

Dependabot pull requests need no ticket, description or `/review` verdict;
the rest of the rules above apply. Minor and patch updates are merged when
`quality.yml`'s `ci-ok` is green (while GitHub Actions is turned off: when the
local gates in `CLAUDE.md` pass on the branch) and `security.yml` is no worse than on
`main` (it is not a merge gate, see `docs/ci-cd.md`). An update under
`scripts/`, `pdf-renderer/`, `mobile/` or `patchbay/` outside
`patchbay/packages/` selects no quality job; there `security.yml` and, for
the three images, the image scan on `main` are the checks. A major update of anything not
listed under Platform versions (a GitHub Action, a dev tool, a library) is
merged one at a time after its release notes are read and the checks pass
with it; if it needs code changes, it is a core change. A major update of a
platform version is closed without applying it. Two Dependabot pull requests
for the same update (one per directory) are merged together.
