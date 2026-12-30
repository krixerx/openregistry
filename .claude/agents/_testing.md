# Testing

## Test types

- **Java:** JUnit in `cib7/`, `backend/` and `document-service/`, H2 through the same Flyway migrations. `document-service/` also has one class on Postgres with Testcontainers. The checks of the service files are tagged `pack`.
- **Service examples:** examples in the spec run as tests; `process-testing` has the table.
- **Frontend and MCP:** Vitest beside the code.
- **Mobile:** `flutter test`, one file, not in CI.
- **pdf-renderer:** no tests.
- **PDF templates:** `document-renderer/test/run-tests.sh` renders every example and checks the PDFs with veraPDF.
- **E2E:** Playwright in `e2e/`, public VM by default, not in CI.
- **Security:** `security.yml`, CodeQL, image scans in `docker-publish.yml`.

## Quality gate

Done means the commands under "Quality gates" in `CLAUDE.md` pass (the same as `quality.yml`), and every security fix has a negative test. CI also checks the Keycloak theme sync.
