# Design

## Context

- Both services end the same way: generate the certificate (async), store it in the same transaction, record the outcome. The PDF bytes are transient variables.
- The certificate number is computed inside the document from the process instance id (`EE...` for vehicles, `1...` for companies). No certificate shows an issue date.
- Existing links (`links` bean, `CapabilityLinkVerifier`) are HMAC tokens with a mandatory expiry, signed with `LINK_SIGNING_SECRET`.
- The backend stores no domain data. The domain registry does, and its roles separate what the engine and the backend may call.
- The rosette's geometry exists only in `frontend/src/components/rosettePaths.ts`. Neither service has a case number today, so the shape comes from the process instance id.

## Goals / Non-Goals

**Goals:** a check that keeps working for the life of the paper, one source for status, and no new way into the registry from outside.

**Non-Goals:** proof that the PDF file is unaltered; reinstating a withdrawn certificate; a public search by certificate number.

## Decisions

**D1. The link is a random token kept in the register, not a signed one.** `issue_certificate` makes 128 random bits, base64url-encoded to 22 characters. The issue suggested a signature as the proof. A signature alone cannot say whether a certificate is still valid, so the register is asked anyway, and then it is the proof. The existing signed format was rejected because replacing `LINK_SIGNING_SECRET` would silently break every printed certificate; a second secret would have to be kept forever in both Java modules. The short token also gives a coarser QR code that scans better from paper. `docs/security.md` rule 3 allows random tokens but demands an expiry and a round, so it gets a written exception for this link, which grants reading only.

**D2. The register is a core table in the domain registry.** `data.certificates` and its functions go into the hand-written `V1__baseline.sql`, because the register belongs to no single service. The case record was rejected as its place: it is about the application, exists per service and is reachable only by case id. A generated register per service was rejected because the public lookup would then have to search all of them.

| Column | Content |
|---|---|
| `case_id` | key |
| `token`, `token_hash` | the token, and its SHA-256 with a unique index |
| `service_key`, `number`, `subject`, `rosette_seed` | written at issue |
| `issued_on`, `status` | set by the register; `valid` or `withdrawn` |
| `withdrawn_at`, `withdrawn_by`, `withdrawn_reason` | set by a withdrawal |

| Function | Role | Does |
|---|---|---|
| `issue_certificate(case_id, row)` | engine | inserts, or returns the existing entry unchanged; answers `token`, `number`, `issuedOn` |
| `verify_certificate(token)` | backend | the public fields only, looked up by hash; `404 not_found` |
| `get_certificate(case_id)` | backend | the entry without the token, for the back office |
| `withdraw_certificate(case_id, by, reason)` | backend | one conditional update; `404 not_found`, `409 withdrawn` |

Looking up by hash means that comparing the token leaks nothing through timing. The anonymous role gets none of these functions, so the ingress' `/registry/` route cannot reach them. One `gen_random_uuid()` has only 122 random bits, so the token is the first 16 bytes of the SHA-256 of two of them. Both functions are built into PostgreSQL 17, so no extension is needed.

**D3. A new service task, `issue-certificate`, before `generate-certificate-pdf`.** It is asynchronous, and generating and storing then run in its transaction. The token is a transient variable, like the PDF bytes, so it never reaches the engine's database or history. A retry of any of the three starts at issuing, which returns the same token. This is why the PDF that `server-upload` keeps from a first attempt always matches the register. `certificateNumber` and `certificateIssuedOn` become ordinary system-owned variables, and the documents print those instead of computing a number. Consequence: an entry can exist briefly without a stored PDF, which harms nobody.

The connector check in `PackIntegrationTest` accepts only generated registry functions today. It gets a fixed list of core functions with one entry, `issue_certificate`.

**D4. The subject is one line of text, written by each service's payload template.** For example `Skoda Octavia 1.5 TSI, VIN TMBJC23456789012X`, or the company name. The register stays free of service-specific columns. Structured fields with translated labels were rejected: make, model, VIN and company names are the same in every language. That the text names no person is checked by service examples in both specs.

**D5. The kind of certificate comes from the catalog.** The Documents table in each README already names the certificate. It gets that name in every language, generated as `certificates.<service key>` in the `catalog` texts. The page finds issuer and category the same way, from the service key. For a key the catalog no longer has, it shows a general word for certificate and no issuer.

**D6. Three endpoints.**

| Path | Class | Answer |
|---|---|---|
| `GET /api/public/certificates/{token}` | public | the fields below, `Cache-Control: no-store`; one 404 for malformed and unknown; 503 `registry_unavailable` |
| `GET /api/backoffice/cases/{id}/certificate` | civil servant | number, issue date, status and withdrawal; 404 when there is none |
| `POST /api/backoffice/cases/{id}/certificate/withdrawal` | civil servant | body `{reason}`; 400, 403 `own_case`, 404, 409 `already_withdrawn` |

The public answer holds `status`, `serviceKey`, `number`, `subject`, `issuedOn`, `withdrawnOn` and `rosetteSeed`. Withdrawn is an answer, not an error. The username of a withdrawal comes from the token, never from the body, and `own_case` is the rule the form gateway already has. `SecurityConfig` needs no change, since both prefixes exist. The existing limit on `/api/public/` (10 requests a second per address in nginx, and Traefik's own) is enough, because 128 bits cannot be searched.

**D7. The browser gets the seed.** The seed is the case number, or the process instance id when there is none. The certificate already prints that id, and every endpoint that takes one checks access, so the page reveals nothing the paper does not. Sending only the 30 shape bits was rejected: it hides nothing from someone holding the paper and adds a third copy of the hash.

**D8. The rosette is drawn twice, held together by shared test data.** The engine gets a Java version of `rosettePaths`. A JSON file with seeds and their expected points is generated from the TypeScript and read by the tests of both modules, compared numerically with a tolerance of 0.1 because the two languages may round differently. `CapabilityLinks` uses the same pattern. Rejected: drawing in `pdf-renderer`, which knows nothing about documents, and storing a picture in the register.

**D9. Documents get a `marks` object.** `DocumentRenderer` puts it into the model next to `brand`, after the case's variables, so no variable can replace it. It has `marks.qr(url)` and `marks.rosette(seed, colour)`, both returning SVG as FreeMarker HTML markup output, because a `.ftlh` document would escape a plain string and print it as text. The Java code builds the SVG only from numbers and a checked hex colour. It is not a reserved bean, so BPMN and payload templates cannot reach it. A macro `verification` in `_brand.ftlh` lays out the block, and the four certificate files call it with their texts and the service's category colour. A test compares that colour with `tokens.css`. Because the category icons exist only in the frontend, the centre stays empty on paper and on the page.

**D10. QR code.** `com.google.zxing:core` encodes it, at error correction level M and at least 25 mm wide with its quiet zone. The library also contains a reader, so the tests decode what they draw. Writing an encoder ourselves was rejected.

**D11. The page is a public route like `/pay`.** `/verify/:token` sits in `main.tsx` inside `PublicFrame`, outside `AuthProvider`. The status is a heading in words, above the details and the rosette, and never shown by colour alone.

## Risks / Trade-offs

- [A forged certificate can carry a QR code to a look-alike site] → The certificate prints the portal's address next to the code. The portal cannot prevent this.
- [The portal's address changes and printed codes stop working] → `docs/deployment.md` says that the old address must keep redirecting `/verify/`.
- [Losing the domain registry's database loses every certificate's status] → It is in the same Postgres backup as the case records. The docs say that `docker compose down -v` also ends every printed certificate.
- [Anyone who sees the paper can open the page at any time] → It shows no more than the paper does, except a later withdrawal, and names no person.
- [Tokens are stored readable] → A retry needs the same token. Only `issue_certificate` returns it, only to the engine, and it opens only what the public page shows.
- [A document may not see a transient token] → Payload templates are known to read transients (`TransientPdfTest`); documents, which read the case's variables through `DocumentRenderer`, are not tested for it. Task 3.1 settles this first. If they do not, the payload template passes the token to the `documents` bean itself.
- [The applicant is not told about a withdrawal] → They see it only by opening the link. Notifications are #56.
- [Rosettes of two cases may look alike] → The page asks the reader to compare number and subject.

## Migration Plan

The registry baseline changes, so an existing stack is recreated with `docker compose down -v`. Certificates issued before have no QR code and no entry. Nothing is deployed as part of this change.
