# Proposal

## Why

When something happens on a case, the portal does not say so. A certificate appears under My files, and on the case, only after the applicant refreshes the page, and no email is sent. The same goes for a case that was sent back or that waits for payment: the applicant has to go and look. GitHub issue #56.

## What Changes

- The backend records a **notification** for the applicant when one of four things happens on their case:

  | Notification | When |
  |---|---|
  | Certificate issued | the certificate is stored and can be downloaded |
  | Sent back | the application returns to the applicant for corrections |
  | Payment due | the case starts waiting for the state fee |
  | Certificate withdrawn | a civil servant withdraws the certificate |

- After sign-in the portal reads the notifications over **REST**: an unread count in the header, a list on its own page, and a highlighted line on the case.
- While the applicant is signed in and the page is in view, the portal holds an open **channel** from the backend. The channel only says that a case has changed. The content is always read over REST.
- Open pages (My cases, My files, the case page) update themselves when their case changes. The case's rosette seals itself when the case is approved.
- Both services send a **"your certificate is ready" email**, in every document language.
- Notifications are kept for 90 days.
- **BREAKING**: the backend's database baseline gets a new table, so an existing database is recreated (`docker compose down -v`).

Not in this change:

- notifications in the back office, the mobile app or over MCP;
- anything for a visitor who is not signed in;
- "all co-signers have signed": the applicant sends the case on from a page that only an emailed link opens, so the portal has nowhere to take them. That needs its own change;
- "payment received": the applicant has just paid, and the certificate follows within seconds;
- browser push messages while the portal is closed, and choosing which notifications to get;
- an email about a withdrawn certificate.

## Capabilities

### New Capabilities

- `applicant-notifications`: which events notify the applicant, who sees a notification, how it is read and how long it is kept, and the email about a certificate.
- `portal-live-updates`: how an open portal page learns that something changed, what the channel may carry, and how it relates to the sign-in session.

### Modified Capabilities

None. The rosette's rules stay as they are; only the moment an open page redraws it is new, and `portal-live-updates` covers that.

## Impact

- **backend/**: a `notifications` table in `V1__baseline.sql`, a new `notifications` package, three endpoints under `/api/notifications`, hooks in the case event ingest, the document upload and the certificate withdrawal, and `SecurityConfig`.
- **frontend/**: a header link with the count, the page `/notifications`, a line on the case page, the channel's client, background reload of three pages, texts in `en`, `ar` and `es`.
- **Both service specs**: one new email task and a gateway, their documents, and regenerated files.
- **docs/**: `security.md`, `api.md`, `architecture.md`, `frontend.md`, `deployment.md`, `service-files.md`.
- **No change** to the engine's code or Keycloak, and no new dependency. None is expected in the ingress configuration; the first task confirms that.
