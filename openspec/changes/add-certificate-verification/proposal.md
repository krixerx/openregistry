# Proposal

## Why

A certificate from the portal is a PDF that anyone can edit. Someone who is handed one (a buyer, a bank, a police officer) cannot check whether it is genuine, or whether it still holds, without asking the authority. Nothing in the system records that a certificate exists, so it can never stop being valid either. GitHub issue #55.

## What Changes

- Every issued certificate gets an entry in a new **certificate register**: number, service, what it was issued for, issue date and status.
- The certificate PDFs of both services carry a **QR code**, the web address to check, the issue date and the case's **rosette**.
- The QR code opens a **public page without sign-in** that says whether the certificate is valid, shows the entry to compare with the paper, and redraws the rosette.
- The page shows the vehicle (make, model, VIN) or the company name, because a genuine QR code can be copied onto a forged certificate. It names no person.
- A civil servant can **withdraw** a certificate on the ended case in the back office, with a reason. This is final, and the public page then says the certificate is no longer valid.
- The rosette, until now kept off documents, appears on certificates. It stays a recognition aid: the register's answer is the proof, and no text says otherwise.
- **BREAKING**: the domain registry's baseline changes, so an existing database is recreated (`docker compose down -v`), as for every registry change.

Not in this change:

- the mobile wallet's own QR code, which today holds plain identifiers and no link;
- telling the applicant that a certificate was issued or withdrawn (#56);
- ending a certificate automatically when a newer one is issued for the same vehicle;
- QR codes on certificates issued earlier;
- a digital signature inside the PDF.

## Capabilities

### New Capabilities

- `certificate-register`: what is recorded when a certificate is issued, and how a certificate is withdrawn.
- `certificate-verification`: what the certificate carries for checking, and what the public page answers and reveals.

### Modified Capabilities

- `case-rosette`: the rosette also appears on certificates and the verification page, where it has a text equivalent.

## Impact

- **domain-registry/**: a hand-written `certificates` table and its functions in `V1__baseline.sql`, with tests.
- **Both service specs**: a new service task that issues the certificate, changed certificate tasks and documents, regenerated files.
- **cib7/**: QR code and rosette drawing for documents. New dependency: `com.google.zxing:core`.
- **backend/**: one public endpoint, two back-office endpoints, a registry client for certificates.
- **frontend/**: public page `/verify/:token`, a certificate card on the back office's case page, texts in `en`, `ar` and `es`.
- **docs/**: `security.md` (a link without expiry, the new endpoints), `service-files.md`, `api.md`, `architecture.md`, `frontend.md`, `cib7.md`, `deployment.md`, `domain-registry/README.md`.
- **.claude/skills/** `service-builder` and `service-spec`: the certificate's name and the new task. **.github/ci/paths.json**: the shared rosette test data selects both modules' checks.
- **No change** to the ingress: `/api/public/` is already rate-limited, and the page is served by the portal's existing fallback.
