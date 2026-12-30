# Security controls by OWASP risk

The stack follows a written set of mandatory rules,
[`docs/security.md`](security.md), each backed by negative tests. The
table maps the main controls to the
[OWASP Top 10 (2021)](https://owasp.org/Top10/). This is a design mapping,
not a certification. No external penetration test has been done.

| OWASP risk | Controls |
|---|---|
| A01 Broken access control | Least-privilege engine grants: applicants reach only the cases they started, through per-instance grants. Civil servants work only tasks routed to their group. Every document key and case id is checked against the caller. `/api` paths fall into public, internal or JWT classes, and anything unmatched is denied. |
| A02 Cryptographic failures | Co-owner, founder and payment links are HMAC-SHA256 signed and bound to case, party, round and expiry. They are never stored and are compared in constant time. HSTS sits on the TLS routers. |
| A03 Injection | Every form has a variable allowlist (`variable-policy.json`), so clients can't set system variables. Config beans can't be shadowed by process variables. FreeMarker output is escaped with `?json_string`/`?html`, and the MCP tools frame applicant text as untrusted for the LLM. |
| A04 Insecure design | Payment counts only on a provider callback signed with HMAC that matches the server-computed amount; the demo uses a mock bank. Capability links are minted server-side, never in the browser. |
| A05 Security misconfiguration | CSP, `X-Frame-Options`, `nosniff`, `Referrer-Policy`. Rate limits on public endpoints and MCP. Engine-only endpoints return 404 at the edge. `DefaultSecretsGuard` refuses dev-default secrets when `APP_REQUIRE_REAL_SECRETS=true`. |
| A06 Vulnerable components | Pinned images, Dependabot, `npm audit` and Trivy scans. Images are published only after the quality workflow passes. |
| A07 Authentication failures | Keycloak OIDC with PKCE. Tokens are kept in memory. JWT signature, issuer and audience are checked by the engine, the backend and MCP. |
| A08 Integrity failures | Internal calls need `X-API-Key` at Patchbay, `X-Internal-Token` at the backend and a Bearer token of their own at the domain registry and the document service; the engine attaches each only to its own destination. CI deploys pin the image tag to the commit SHA. |
| A09 Logging and monitoring | Structured GELF logs with the acting user id go to Graylog, which is loopback-only. The engine history records who did what. |
| A10 SSRF | Every connector URL is built on a reserved `patchbayBaseUrl`, `backendBaseUrl`, `registryBaseUrl` or `documentsBaseUrl` bean, and the engine's checks of the service files refuse any other destination. Separate Docker networks isolate the services, and Gotenberg renders with JavaScript off and internal hosts on a deny list. |

**Code scanning:** besides the dependency, secret and image scans that run on
every push, the [`codeql`](../.github/workflows/codeql.yml) workflow runs GitHub
CodeQL static analysis (`security-extended` queries) over the Java, TypeScript
and GitHub Actions code. It runs only when started by hand from the Actions
tab (**codeql** > **Run workflow**), and its findings appear under
**Security** > **Code scanning**.

**Demo exemptions:** the seeded users and passwords, dev-default secrets,
self-signed TLS and Postgres without TLS are accepted for the
demo and listed in `docs/security.md`. Replace them before real use.
