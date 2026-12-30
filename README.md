# OpenRegistry

**An open-source, AI-native platform for government services. Describe a service
in plain language, generate the working service, and let people use it on the
web, on their phone or through their own AI agent.**

Built on [CIB seven](https://cibseven.org), the open-source fork of
**Camunda 7**, with Spring Boot, React, Keycloak and Postgres.

**[Live demo](https://companylab.ai)** ·
[Quick start](#quick-start) ·
[Connect an AI agent](#connect-an-ai-agent) ·
[Documentation](docs/README.md)

[![The OpenRegistry portal, listing the services a visitor can start](docs/images/portal.png)](https://companylab.ai)

## What makes it different

- **The specification is the service.** An analyst describes a service in
  markdown. The BPMN process, DMN decisions, forms and AI tool descriptions are
  generated from that text, so the document and the running service don't drift
  apart.
- **AI agents are ordinary users.** Claude, Cursor and other MCP clients can
  start and follow cases for a signed-in person, with that person's own
  permissions. There is no shared AI account, so every action is traceable to
  someone.
- **One platform, many services.** The portal, back office, form handling and
  payments contain no code for a particular service. A new service adds files,
  not a new application.
- **You run it yourself.** It is Apache-2.0 licensed and installs from
  pre-built images on your own server, so the data stays with you.

## What you get

- **A citizen portal and a back office** (React), plus a Flutter mobile app.
  Every human task is drawn from the form deployed with its process.
- **The parts registration needs:** document uploads, co-signing by email link,
  state fee payments, PDF certificates, email notifications and registries.
- **An MCP server** with sixteen tools for AI agents.
- **Security rules backed by tests.** Keycloak single sign-on, least-privilege
  access to cases, and [controls mapped to the OWASP Top 10](docs/owasp-mapping.md).
- **Operations included.** One-command deploys with smoke tests, central logs,
  and encrypted off-host backups with a restore check.

## Try the live demo

<https://companylab.ai> runs this stack. Browse the services without an account,
or register one to start a case. The services offered there can differ from the
two in this repository.

> **Don't enter real data.** This is a shared demo: every signed-in visitor can
> read all the mail it sends in the [demo inbox](https://companylab.ai/mailpit).

## Quick start

You need Docker with a recent Compose plugin.

```bash
git clone https://github.com/krixerx/openregistry.git
cd openregistry
docker compose up --build
```

| Open | Sign in as | To |
|---|---|---|
| <http://localhost:3000> | `bart` / `bart` | apply for a service as a citizen |
| <http://127.0.0.1:3002> | `homer` / `homer` | review the case as a civil servant |

These logins are for local use only. The other consoles, and running without
Docker, are in [`docs/local-stack.md`](docs/local-stack.md). To install the
pre-built images on a server, follow [`deploy/README.md`](deploy/README.md).

## Connect an AI agent

The demo's MCP endpoint is `https://companylab.ai/mcp`. For Claude Code:

```bash
claude mcp add --transport http --client-id openregistry-mcp openregistry https://companylab.ai/mcp
```

Sign in through the browser when asked, then try *"What services are
available?"*. The agent acts as you: each call carries your own token, and there
is no shared AI account. Reviewing cases is not offered over MCP.

Claude Desktop, claude.ai, local setup and all sixteen tools are in
[`docs/mcp.md`](docs/mcp.md).

## Example services

- [**Vehicle Registration**](docs/business/services/vehicle-registration/README.md):
  co-owner signatures, a registry lookup, automatic approval by a decision
  table, officer review, a state fee and a certificate.
- [**Estonian OÜ Registration**](docs/business/services/business-registration/README.md):
  founding a private limited company, with articles of association, co-founder
  signatures, a fee and a registry extract.

```mermaid
flowchart LR
  A[Apply] --> B[Co-owners sign] --> C[Registry lookup] --> D{Auto-approve?}
  D -- yes --> F[Pay state fee]
  D -- no --> E[Officer review]
  E -- accept --> F
  E -- send back --> A
  F --> G[Certificate issued]
```

*Vehicle Registration, simplified.* To build your own, see
[Add or modify a service](docs/adding-a-service.md).

## Architecture

```mermaid
flowchart LR
  U[Portal, back office, mobile] --> B[Backend API<br/>Spring Boot]
  AI[AI agent] --> M[MCP server]
  M --> B
  M --> E
  B --> E[CIB seven engine<br/>BPMN + DMN]
  B --> R[Domain registry<br/>PostgREST]
  B --> S[Documents<br/>S3 storage]
  E --> R
  E --> P[Patchbay<br/>integrations]
  P --> X[Email, PDF, person registry]
```

Keycloak signs users in throughout. The engine has no public route.

| Folder | What it holds |
|---|---|
| [`cib7/`](cib7/) | The process engine and the services' BPMN, DMN and form files |
| [`backend/`](backend/) | The business API: tasks, forms, documents, co-signing, payments |
| [`document-service/`](document-service/) | Document records, files, categories and generated PDFs, for the backend and the engine |
| [`document-renderer/`](document-renderer/) | Typst templates to PDF, for the document service |
| [`frontend/`](frontend/) | The React portal and back office |
| [`mobile/`](mobile/) | The Flutter app for applicants |
| [`mcp/`](mcp/) | The MCP server |
| [`domain-registry/`](domain-registry/), [`person-registry/`](person-registry/) | Registries: PostgREST over Postgres |
| [`patchbay/`](patchbay/), [`pdf-renderer/`](pdf-renderer/) | Integrations with external systems, and PDF rendering |
| [`deploy/`](deploy/) | Everything a server needs to run the published images |

## Documentation

| To | Read |
|---|---|
| Understand the design | [Architecture](docs/architecture.md), [how the parts work](docs/how-it-works.md) |
| Create or change a service | [Add or modify a service](docs/adding-a-service.md), [service files](docs/service-files.md) |
| Build a client on the API | [API](docs/api.md) |
| Run it on a server | [Deploying](deploy/README.md), [operating](docs/deployment.md), [logging](docs/logging.md) |
| Check the security | [Security rules](docs/security.md), [OWASP mapping](docs/owasp-mapping.md) |

## Status

OpenRegistry is a platform at the proof-of-concept stage: two example services
run on it end to end, but it has not served real users. Before real use you must
connect a payment provider, a mail server and an eID login, remove the demo
accounts, and replace the example registries with the real ones. No external
penetration test has been done. See
[production gaps](docs/deployment.md#production-gaps).

This public repository starts from a single commit; the earlier history is in a
private one.

## Contributing

Read [`CONTRIBUTING.md`](CONTRIBUTING.md) before opening a pull request. Report
vulnerabilities as [`SECURITY.md`](SECURITY.md) describes.

## License

[Apache-2.0](LICENSE)
