# Tasks

## 1. Certificate register

- [x] 1.1 Add `data.certificates` and the four functions of design D2, with their grants, to `domain-registry/db/migration/V1__baseline.sql`. Verify in `domain-registry/test/registry_test.sql`: the token is 22 base64url characters and differs between cases; issuing twice returns the same token and date; an unknown token is `not_found`; a second withdrawal is `409` and keeps the first one's data; an empty or 501-character reason is refused.
- [x] 1.2 Prove the role split in `domain-registry/test/run-tests.sh`: anonymous can call none of the functions, the engine cannot verify or withdraw, the backend cannot issue, and `verify_certificate` answers exactly the seven fields of design D6. Verify `sh domain-registry/test/run-tests.sh` passes.
- [x] 1.3 Describe the register in `domain-registry/README.md` and `docs/architecture.md`, including what `down -v` does to printed certificates, and in `docs/deployment.md` say that a retired portal address must keep redirecting `/verify/`. Verify the function table matches the SQL.

## 2. QR code and rosette in documents

- [x] 2.1 Look up the current `com.google.zxing:core` version on Maven Central and add it to `cib7/pom.xml`. Verify `mvn -B -f cib7/pom.xml verify` passes.
- [x] 2.2 Generate the shared rosette test data from `rosettePaths.ts` (a UUID, a case number, two neighbouring case numbers) and test the TypeScript against it. Select the engine's CI job for that file in `.github/ci/paths.json`. Verify the frontend tests and `.github/ci/select.test.mjs` pass.
- [x] 2.3 Port the geometry to Java. Verify a test reads the shared file and every point is within 0.1.
- [x] 2.4 Add `marks` to the document model (design D9). Verify with tests: a `.ftlh` document renders both as `<svg>` elements, not as escaped text; the QR SVG decodes back to its URL; a process variable called `marks` does not replace it; a colour that is not a hex value is refused.
- [x] 2.5 Add the `verification` macro to `_brand.ftlh` and `marks` to `docs/service-files.md` and `docs/cib7.md`. Verify an example document renders it in `en` and `es`, and right to left.

## 3. Services issue certificates

- [x] 3.1 Test first that a document rendered in the same transaction sees a transient token unchanged, beside `TransientPdfTest`; if not, use the fallback in the design's risks. Verify the test passes and that the token is in no runtime or history table.
- [ ] 3.2 Accept `issue_certificate` as a core registry function in `PackIntegrationTest`, `FlowScenariosTest`'s stub and `docs/service-files.md`. Verify a BPMN calling `withdraw_certificate` or `verify_certificate` is still refused.
- [ ] 3.3 Teach the `service-builder` and `service-spec` skills the certificate name in the Documents table (design D5) and the `issue-certificate` task. Verify the generated `catalog` texts have the name in every language, and that `src/pack` fails when one is missing.
- [ ] 3.4 Change the vehicle registration spec: the new task, its payload and examples, the certificate tasks, the variables and the certificate's name. Run `/service-builder` and update both language files of the document. Verify `mvn -f cib7/pom.xml test -Dgroups=pack` passes, with an example proving that the payload holds no owner or co-owner name.
- [ ] 3.5 Do the same for business registration and the B-card extract, with an example proving that no founder or board member is in the payload. Verify the pack checks pass.
- [ ] 3.6 Test that a failed render followed by a retry gives a document with the token the register returned the first time. Verify the test passes for both services.
- [ ] 3.7 Test that the colour each certificate passes equals its category's colour in `tokens.css`. Verify it fails when one is changed.

## 4. Backend

- [x] 4.1 Add the certificate calls to the registry client. Verify with tests for not found, conflict and an unreachable registry.
- [x] 4.2 Add `GET /api/public/certificates/{token}`. Verify with tests: valid and withdrawn answers hold exactly the seven fields of design D6; the same 404 body for a malformed and an unknown token; 503 when the registry is down; `no-store`; no token in the logs.
- [x] 4.3 Add the two back-office endpoints. Verify with tests: applicant 403, no token 401, a civil servant's token without the back-office ingress refused, own case 403, empty and too long reason 400, second withdrawal 409, and a `withdrawnBy` in the body ignored.
- [x] 4.4 Update `docs/security.md` (rule 3's exception, the endpoint tables, the test table), `docs/api.md` and `springdoc.paths-to-match`. Verify `mvn -B -f backend/pom.xml verify` passes and the public path is in the OpenAPI description.

## 5. Frontend

- [x] 5.1 Let `Rosette` draw without an icon and with a text equivalent, leaving its present uses unchanged. Verify its tests cover both.
- [x] 5.2 Add `/verify/:token` with its states: valid, withdrawn, not in the register, check not possible, loading. Verify component tests cover each, and that the outage state says nothing about validity.
- [x] 5.3 Add the certificate card with the withdrawal form to the back office's case page: reason, a confirmation step that says it is final, and the recorded withdrawal afterwards. Verify tests cover valid, withdrawn, no certificate and a refused request.
- [x] 5.4 Write the texts in `en`, `ar` and `es` with the `arabic-ui-text` and `spanish-ui-text` skills. Verify that no text calls the rosette proof and that the key comparison test passes.
- [x] 5.5 Update `docs/frontend.md`, and run the frontend quality gate from `CLAUDE.md`. Verify it passes.

## 6. Whole flow

- [ ] 6.1 On a fresh local stack, take one case of each service to its certificate. Verify the QR code of a printed A4 page and of the PDF on a screen opens the right page on a phone (with the portal's address set to one the phone can reach), and that the rosettes match by eye.
- [ ] 6.2 Withdraw one certificate as `homer`. Verify that the open page says no longer valid after a reload, and that a changed token gives the not-in-register page.
- [ ] 6.3 Look at the page at phone width, right to left and with a screen reader, and at the certificate printed in black and white. Verify that status and details stay readable in each.
- [ ] 6.4 Send a burst to the public endpoint through nginx. Verify that it answers 429.
