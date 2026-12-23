# Handoffs

## Contracts between the modules

- From: orchestrator
- To: programmer-backend, programmer-frontend, process-modeller
- Status: open
- Task: 1.1, 2.2, 2.3, 2.4, 3.4, 3.5, 4.2, 4.3, 5.2, 5.3

Everyone builds against these shapes. Change one only by editing this entry first.

**Registry**, `POST {registryBaseUrl}/rpc/<function>`:

- `issue_certificate` with `{"case_id": "...", "row": {"serviceKey", "number", "subject", "rosetteSeed"}}` answers `{"token", "number", "issuedOn"}`. All four row fields are required strings; `issuedOn` is `YYYY-MM-DD`.
- `verify_certificate` with `{"token": "..."}` answers `{"status", "serviceKey", "number", "subject", "issuedOn", "withdrawnOn", "rosetteSeed"}`; `status` is `valid` or `withdrawn`, `withdrawnOn` is a date or null.
- `get_certificate` with `{"case_id": "..."}` answers `{"number", "subject", "issuedOn", "status", "withdrawnAt", "withdrawnBy", "withdrawnReason"}`; the last three are null while valid.
- `withdraw_certificate` with `{"case_id", "by", "reason"}` answers the same shape as `get_certificate`.
- Refusals: 404 `not_found`, 409 `withdrawn`, 400 `invalid_row`, `invalid_key`, `invalid_reason`.

**Backend**, errors in the usual envelope (`{"code", "message"}` as the other controllers answer it):

- `GET /api/public/certificates/{token}`: 200 with the `verify_certificate` fields; 404 `not_found` for an unknown and a malformed token; 503 `registry_unavailable`. A token with `;`, an encoded `/` or an encoded `%` never reaches the controller: Spring Security refuses the path with 400 and an empty body, as on every path.
- `GET /api/backoffice/cases/{processInstanceId}/certificate`: 200 with the `get_certificate` fields; 404 `not_found`; 503.
- `POST /api/backoffice/cases/{processInstanceId}/certificate/withdrawal` with `{"reason"}`: 200 with the same shape; 400 `invalid_reason`, 403 `own_case`, 404 `not_found`, 409 `already_withdrawn`, 503.

**Rosette test data**: `frontend/src/components/rosette-vectors.json`, an array of `{"seed", "detail", "rings"}`, `rings` being the four path strings of `rosettePaths(seed, detail)`. The programmer-frontend writes it, the cib7 test reads it. Certificates use `fine`.

**Document model**: `marks.qr(url)` and `marks.rosette(seed, colour)`. The macro is `<@b.verification ...>` in `_brand.ftlh`; its parameters are the token, the number, the issue date, the seed, the colour and the translated texts. The programmer-backend records the final signature here for the process-modeller.

**Process variables** of the `issue-certificate` task: `certificateToken` (transient), `certificateNumber`, `certificateIssuedOn`. The page is `${frontendBaseUrl}/verify/<token>`.

**Catalog text**: `certificates.<service key>` in the `catalog` namespace, for every language `catalog.json` declares (today `en` and `es`); the spec's Documents table names it in `en`, `ar` and `es`, like the service's other texts. The process-modeller writes it; the page falls back to a core text when it is missing.

## Languages of the certificate catalog texts

- From: programmer-frontend
- To: process-modeller, architect
- Status: done
- Task: 3.3, 3.4, 3.5, 5.2

The contracts entry asks for `certificates.<service key>` in `en`, `ar` and `es`, but
`frontend/public/content/catalog.json` lists only `en` and `es`, and `ar` is in the portal's
`HIDDEN_LANGUAGES`. Question: which languages should they be written in? If not all three, the
contracts entry needs editing. The page works either way: it shows its core word for
certificate when the key is missing, and its core texts exist in all three languages.

Answer (orchestrator): the declared languages, like every other generated text. The contracts entry is edited.

## Verification page: scenarios above unit level

- From: programmer-frontend
- To: tester
- Status: open
- Task: 6.1, 6.2, 6.3

The page and the card were seen only against stubbed responses. With the real stack check: the
QR code opens `/verify/<token>` on the public ingress; a withdrawal on the back office's ended
case (route page and worklist pane) turns the reloaded page to "no longer valid"; a changed
token reads "Not in the register"; a stopped domain registry reads "The check is not possible
right now". Arabic cannot be chosen in the language switch today (`HIDDEN_LANGUAGES`); for the
right-to-left check on a dev server, run
`(await import('/src/i18n/index.ts')).default.changeLanguage('ar')` in the browser console.

## The verification block and the token variable

- From: programmer-backend
- To: process-modeller
- Status: done
- Task: 3.2 to 3.7 in tasks.md

Transients reach a document, so task 3.1 needed no fallback: the document reads `certificateToken` directly, as long as the document is rendered in the transaction that issued it (no async boundary between `issue-certificate` and `generate-certificate-pdf`).

**Outputs of the `issue-certificate` connector.** `pdf.transientName` is what makes the token transient; the other two are ordinary variables:

```xml
<camunda:outputParameter name="certificateToken">${pdf.transientName(S(response).prop('token').stringValue())}</camunda:outputParameter>
<camunda:outputParameter name="certificateNumber">${S(response).prop('number').stringValue()}</camunda:outputParameter>
<camunda:outputParameter name="certificateIssuedOn">${S(response).prop('issuedOn').stringValue()}</camunda:outputParameter>
```

`cib7/src/test/resources/transient-token/` holds a complete working example.

**Limits of the row** in `issue_certificate`: `serviceKey` 255, `number` 64, `subject` 500 and `rosetteSeed` 64 characters, all four required and not blank, no other field.

**The macro**, all parameters required, texts without defaults, so a missing one fails the render:

```ftl
<@b.verification token=certificateToken number=certificateNumber
  issuedOn=certificateIssuedOn seed=execution.processInstanceId colour="#16294a"
  heading="Check this certificate"
  instruction="Scan the code, then compare the details on the page with this paper."
  addressLabel="The page opens at" numberLabel="Certificate number"
  issuedOnLabel="Issued on" />
```

- `seed` is the same value as the row's `rosetteSeed`: the case number, or the process instance id when the service has none (both today).
- `colour` is the light value of `--cat-<category>` in `frontend/src/styles/tokens.css`, exactly `#rrggbb`.
- The macro builds the address from `frontendBaseUrl` itself and prints that address without the token.
- Call it inside `<@b.page>`, at the end of the document. It brings its own styles and stays on one page.

`cib7/src/test/resources/documents/pdf/verification-example*.ftlh` show it in `en`, `es` and `ar`. For the tests of 3.4 to 3.6, `com.openregistry.engine.documents.QrSvg.decode(html)` reads the address back out of a rendered document.

The pack check `TransientOutputs` finds a reader of a transient across an async boundary, but nothing refuses a `certificateToken` that is mapped without `pdf.transientName`, which would store the token in the runtime and history tables. Please add that check with 3.2 or 3.4 (`PackIntegrationTest` or beside `TransientOutputs`), with a negative example. `TransientTokenDocumentTest` proves only that the mapping works.

## A malformed link must read as "not in the register"

- From: programmer-backend
- To: programmer-frontend
- Status: done
- Task: 5.2 in tasks.md

A link such as `/verify/abc%2Fdef` or `/verify/abc;def` gives a 400 with an empty body from the backend, not the 404 `not_found` (see the contract above; the firewall stays as it is). `VerifyPage` shows every answer but 404 `not_found` as "check not possible right now", while the spec wants a malformed link to get the same answer as an unknown one. Check the token against `^[A-Za-z0-9_-]{22}$` before calling, and show the not-in-register state when it does not match, with a test for both examples.

## PDFs came out in US Letter

- From: process-modeller
- To: programmer-backend
- Status: done
- Task: 6.1 in tasks.md

`pdf-renderer/server.js` sent Gotenberg no paper size, so every PDF was US Letter while the
spec's scan scenario is about A4. It now asks for 210 x 297 mm, for every document.

## Spanish and Arabic texts need a native reader

- From: process-modeller, programmer-frontend
- To: analyst
- Status: open
- Task: 3.3, 3.4, 3.5, 5.4 in tasks.md

The new Spanish and Arabic texts are drafts: the verification page, the certificate card, the
verification block of both PDFs and the certificate names in the specs. The Arabic term for the
B-card extract is uncertain.
