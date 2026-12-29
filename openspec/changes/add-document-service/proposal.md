# Proposal

## Why

Work on documents is spread over the engine, the backend, Patchbay and `pdf-renderer`. The engine carries finished PDFs as base64, the engine and the backend call each other, and only a process can create a document. GitHub issue #79. A trial there showed that `pdfgenrs` can replace Gotenberg with a much smaller image, and that its PDFs pass the automatic checks for accessible (PDF/UA-1) and archivable (PDF/A-2a) documents, which today's fail.

## What Changes

- A new **document service** owns the document records, the files in RustFS, the upload and download links, and the approved PDF templates. The engine and the backend call it. It calls neither of them.
- PDFs are made by **`pdfgenrs`** from Typst templates. A caller names an approved template and sends data, never HTML. Each template says who may use it.
- The engine gets back a document id. **No PDF content passes through the engine** for new cases.
- A document belongs to an **owner**: a case, a person or a company. A process is no longer required.
- A repeated request returns the same document.
- The state fee invoice email **links to the invoice** instead of attaching it. The link works without sign-in for 30 days, also after the fee is paid.
- The backend stays the only public entrance and decides who may see a document. It no longer holds storage credentials.
- **BREAKING**: `POST /api/documents/{case}/attachments` and the upload scope `process` are removed. The portal, the mobile app and the MCP sidecar do not use them. A file reaches a case only through a form.
- The backend learns that a certificate is ready from the engine's case events, not from the upload call.
- Existing document records move to the new service with their ids. The files stay where they are.
- `pdf-renderer`, Gotenberg and Patchbay's `pdf-render` are **removed once the last case on an old process version has ended**.

Not in this change:

- the email texts, which stay in the engine;
- a public endpoint for documents without a process: the service and the backend's client support them, and the endpoint comes with the first real document that needs one;
- a queue for creating many documents at once;
- digital signatures and long-term archiving;
- the engine's calls to the backend about the state fee and case events.

## Capabilities

### New Capabilities

- `document-records`: who owns a document, who may ask for one, how repeated requests behave, and how uploads and downloads are controlled.
- `generated-documents`: how a PDF is made from an approved template and data, and what every generated PDF must satisfy.
- `invoice-link`: how an applicant gets the state fee invoice from the email without signing in.

### Modified Capabilities

- `applicant-notifications`: a missing certificate notification is made good by the repeated case event, not by a repeated engine call.
- `case-history`: the case data also holds the id of the issued certificate's document.
- `pack-languages`: PDF templates are Typst files and follow the same rule of one variant per language.

## Impact

- **document-service/** (new, Java and Spring Boot) with its own database `openregistry_documents`, and **document-renderer/** (new image: `pdfgenrs`, our templates and fonts).
- **backend/**: a client for the service replaces its storage code; a public invoice endpoint; the form gateway checks who staged an upload.
- **cib7/**: one new outbound destination with its own credential, new payload templates, an `invoice` link; PDF rendering, the QR code and the rosette are copied to the new service and leave the engine in the last phase.
- **Both service specs** and their generated files: the PDF, storage and invoice email steps.
- **frontend/**: a public page `/invoice/:token`, texts in `en`, `ar` and `es`. No change to **mobile/** or **mcp/**: the calls they use in `/api/documents` stay as they are.
- **deploy/**: two containers, networks, secrets, database, backups. **.github/**: images and path filters.
- **docs/**, the skills that describe PDF documents, and the review rules, which so far name only `cib7/` and `backend/` as Java modules.
- **New dependency**: `ghcr.io/navikt/pdfgenrs` (MIT).
- **Overlap**: `add-certificate-verification` is still open. Its rules for certificates stay valid; only the place where the QR code and the rosette are drawn changes. It should be archived before this change is.
