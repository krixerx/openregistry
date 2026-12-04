# Team

## Analyst

Requirements and problem space expert. Writes the service specs. Communication: Socratic.

## Architect

System design and technology decisions, the service file formats, deployment. Approach: Opinionated.

## Designer

UX/UI expert. Design system: the token sheet in `frontend/src/styles/`, brandable through `frontend/public/branding/`. Approach: Opinionated.

## Process modeller

Owns the generated service artifacts: runs `/service-builder` from the spec and keeps the generated service files consistent with their specs.

## Programmer

Implementation across modules, for work that crosses the backend and frontend variants.

## Programmer (backend)

Java 25, Spring Boot 4, CIB seven 3.0 (`cib7/`, `backend/`), Patchbay packages (`patchbay/`), Node services (`mcp/`, `pdf-renderer/`).

## Programmer (frontend)

TypeScript, React (`frontend/`), Flutter web (`mobile/`).

## Tester

Quality and verification expert: service examples, checks of the service files, Playwright. Quality gate: `quality.yml` green.

## Reviewer

Conformance gate, read-only. Runs the `/review` flow and ends with BLOCKED, ALLOWED WITH WARNINGS or PASSED.
