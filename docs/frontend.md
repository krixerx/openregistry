# Frontend

**When to read this:** before editing anything under `frontend/src/`; when
adding a new form, page, or REST call; when changing how a user task is rendered.

**Contents**
1. [Stack](#stack)
2. [File layout](#file-layout)
3. [Routing](#routing)
4. [Pages](#pages)
5. [Forms](#forms)
6. [REST client (`api/`)](#rest-client-api)
7. [Authentication](#authentication)
   and [Notifications and live updates](#notifications-and-live-updates)
8. [Camunda REST endpoints used](#camunda-rest-endpoints-used)
9. [How to add a new form](#how-to-add-a-new-form)
10. [Dev server, build, typecheck](#dev-server-build-typecheck)
11. [Conventions](#conventions)

---

## Stack

| | |
|---|---|
| Language | TypeScript (strict — see `tsconfig.json`) |
| Framework | React 18 |
| Router | React Router 7 (declarative mode, the `react-router` package) |
| Build / dev server | Vite 5 |
| UI components | Own CSS design system + **MUI v5** (`@mui/x-data-grid`) for the Incidents grid only |
| Styling | Plain CSS on tokens: `src/styles/tokens.css` + one sheet per area in `src/styles/` |
| Icons | `lucide-react` |
| HTTP | `fetch` (no axios / SWR / React Query) |
| Auth | `keycloak-js` (OIDC PKCE against Keycloak) |

**Design system.** The portal looks like an official register: navy ink
(`--primary`) on blue-grey paper (`--bg`), white record surfaces, archive
beige (`--archive`) for filed records, stamp red only for danger, small
radii, sentence-case labels, no gradients, no translucent surfaces and no
entrance animations. It has one light scheme. `src/styles/tokens.css`
defines every colour, the category accents, fonts (Bricolage Grotesque
headings, Source Sans 3 text, Red Hat Mono case references, Noto Sans
Arabic under `lang="ar"`) and radii. `src/styles/base.css` holds the shared
primitives (buttons, cards, pills, a `prefers-reduced-motion` cut-off); the other
files in `src/styles/` style one area each. Generated forms keep the
service-builder class contract (`field`, `field-input`, `form-banner`,
`btn btn-primary`), so restyling never requires regenerating a form.
MUI v5 renders only the `pages/IncidentsPage.tsx` DataGrid, wrapped in a
`ThemeProvider` whose palette reads the resolved token values
(`src/theme/mui.ts`), so it follows the brand colours
with no hex repeated. The branding overrides the brand tokens (see
"Branding").

There are no state libraries; state is local React state.

## File layout

```
frontend/src/
├── main.tsx                       — bootstraps React + Router + AuthProvider, imports the stylesheets
├── App.tsx                        — layout shell, role-based nav + routes
├── styles/                        — tokens, base, shell, landing, cases, forms, backoffice, public
├── theme/
│   └── mui.ts                     — MUI theme from the resolved tokens (Incidents DataGrid only)
├── vite-env.d.ts                  — Vite client types + VITE_KEYCLOAK_* env vars
├── auth/
│   ├── keycloak.ts                — keycloak-js singleton + ensureFreshToken()
│   └── AuthProvider.tsx           — login gate, useAuth() context (exposes role flags)
├── api/
│   ├── tasksApi.ts                — /api/tasks and /api/services/{key}/model client: the caller's tasks, a task's form, a service's flow model, the service list
│   ├── incidentsApi.ts            — back-office incidents and their retry (/api/backoffice/incidents)
│   ├── caseHistoryApi.ts          — /api/cases and /api/review/cases client: the case history (summaries, steps, case data)
│   ├── worklist.ts                — civil-servant worklist: review cases joined with the open tasks (/api/tasks) and incidents
│   ├── bpmn.ts                    — over a service model (/api/services/{key}/model): activity names, flow graph + nextSteps()
│   ├── documentsApi.ts            — /api/documents client (upload-url, mine, download-url)
│   ├── invoicesApi.ts             — /api/public/invoices client (invoice page)
│   ├── paymentsApi.ts             — /api/public/payments client (pay page: status + checkout)
│   ├── paymentLinkApi.ts          — /api/cases/{id}/payment-link (pay link for the signed-in applicant)
│   ├── draftCaseApi.ts            — /api/cases/drafts + DELETE /api/cases/{id} (applicant's unsubmitted cases)
│   ├── notificationsApi.ts        : /api/notifications client (list, mark read)
│   ├── mockBankApi.ts             — /api/public/mock-provider client (demo bank page)
│   ├── servicesApi.ts             — /api/public/services client (anonymous service list on the landing page)
│   ├── consentApi.ts              : /api/public/consent/<purpose> client (the consent page)
│   └── certificatesApi.ts         : certificate check (/api/public/certificates) and the back office's view and withdrawal
├── notifications/                 : citizen portal only, see "Notifications and live updates"
│   ├── stream.ts                  : the change stream's client and its session rule
│   ├── NotificationsProvider.tsx  : stream, unread count; useNotifications(), useCaseChanges()
│   ├── NotificationBell.tsx       : header link with the count, and its announcement
│   └── CaseNews.tsx               : a case's unread notifications on the case page
├── services/
│   ├── categories.ts              — PartA life-event categories (`catalog.json` maps services to them)
│   └── CategoryIcon.tsx           — Lucide icon per category
├── components/
│   ├── OfficialBanner.tsx         — "official portal" strip + demo warning and Mailpit link
│   ├── SiteFooter.tsx             — shared footer (brand and demo note)
│   ├── PublicFrame.tsx            : banner + brand bar + footer for the pages opened without signing in
│   ├── LanguageSwitcher.tsx       — buttons for the catalog's languages
│   ├── CaseDetailLayout.tsx       — shared case-detail chrome (header + sticky Documents sidebar)
│   ├── Rosette.tsx                — line pattern of a case or service, drawn by rosettePaths.ts; CaseHeaderRosette.tsx loads it for the case page
│   ├── ProcessTimeline.tsx        — "Case progress" card: milestone stepper + payment alert
│   ├── DocumentsCard.tsx          — submitted/generated documents list with presigned downloads
│   ├── CertificateCard.tsx        : a case's certificate and its withdrawal (back office)
│   └── FileUpload.tsx             — drag-and-drop upload via /api/documents presigned PUT
├── pages/
│   ├── ServicesPage.tsx           — PartA route "/" (list of live services)
│   ├── MyProcessesPage.tsx        — PartA route "/my-processes" (action-first inbox)
│   ├── MyFilesPage.tsx            — PartA route "/my-files" (documents across all own cases)
│   ├── NotificationsPage.tsx      : PartA route "/notifications"
│   ├── caseTarget.ts              : where the applicant acts on a case (My cases and notifications)
│   ├── TasksPage.tsx              — PartB route "/" (two-pane worklist)
│   ├── IncidentsPage.tsx          — PartB route "/incidents" (cross-service overview)
│   ├── PersonsPage.tsx            — PartB route "/persons" (person registry: search, add, edit contacts)
│   ├── StartCasePage.tsx          — PartB route "/start" (start a case for a person)
│   ├── StatisticsPage.tsx         — route "/statistics" for the statistics-viewer role
│   ├── AssignmentPage.tsx         — route "/assignment" for the openregistry-admin role
│   ├── statisticsRange.ts         — date-range presets and duration formatting for it
│   ├── TaskDetailPage.tsx         — shared route "/tasks/:taskId" (thin route wrapper)
│   ├── TaskDetailView.tsx         — embeddable form host (route page + worklist right pane)
│   ├── CompletedProcessPage.tsx   — shared route "/processes/:processInstanceId" (thin route wrapper)
│   ├── ProcessHistoryView.tsx     — embeddable read-only history view (route page + worklist right pane)
│   ├── ConsentPage.tsx            — public route "/consent/:purpose/:token": co-signing for every declared purpose (no Keycloak; token is the credential)
│   ├── PayPage.tsx                — public route "/pay/:token" (no Keycloak)
│   ├── InvoicePage.tsx            : public route "/invoice/:token" (the page the invoice link in an email opens)
│   ├── VerifyPage.tsx             : public route "/verify/:token" (the page a certificate's QR code opens)
│   └── MockBankPage.tsx           — public route "/mock-bank/:sessionId" (demo payment provider)
└── form-renderer/
    ├── types.ts                   — FormProps contract
    ├── DeployedForm.tsx           — loads a deployed Camunda form, registers its texts, draws it
    └── schema/                    — Camunda form reader (camundaForm.ts), form model v1
                                     (definition.ts), inputs and checks (values.ts),
                                     fields (fields.tsx), renderer (SchemaForm.tsx)
```

The `*View.tsx` files (`TaskDetailView`, `ProcessHistoryView`) hold the actual
load + render logic; their matching `*Page.tsx` files are thin route wrappers
that supply a Back button. This split is what lets the civil-servant worklist
embed the same view in its right pane while preserving the deep-link routes.

**`ProcessTimeline` (the "Case progress" card)** is embedded by both views —
above the form in `ProcessHistoryView`, below it in `TaskDetailView` — so
applicants and civil servants see the same answer to "where is this case and
how did it get here" without opening Cockpit:

- a horizontal **milestone stepper** built from the case's steps in
  `getCaseHistory()` (`GET /api/cases/{id}/history`): the human steps and wait
  states the backend recorded, not every engine activity, and not the start
  event. Completed steps show who and when, review steps get an
  **Approved / Sent back** chip from the step's `outcome`, cancelled steps read
  "Skipped", the open step pulses, and for a running case the expected
  remainder is walked forward from the open step through the BPMN
  sequence-flow graph (`flowGraph()` + `nextSteps()` in `bpmn.ts` over the
  service model from `GET /api/services/{key}/model`; one likely path,
  branching gateways resolved non-default-first). The model is read only for
  that walk, and only while the case runs. Consecutive steps of the
  same task (one wait per co-owner) collapse to one with a ×N count;
- a **kind icon** for who does the step: a person (`UserRound`, user steps)
  or an outside party the case waits for (`Hourglass`, wait steps). The icon
  fills the dot and the dot's colour still shows the state;
- a **payment-required alert** whenever the case is parked on
  `Task_WaitForPayment`; its button asks the backend for a pay link
  (`GET /api/cases/{id}/payment-link`, only for the user who started the
  case) and opens `/pay/{token}`.

**`Rosette`** is the portal's visual signature: a line pattern in the service's
colour around its icon, used on Services, My cases and the applicant's case page
header (never in the back office). `rosettePaths.ts` derives the pattern from a
seed: the case number, or the process instance id without one, so a case looks the
same everywhere; on Services it is the service key. All four rings are always
drawn. In a case, one ring from the edge inwards is strong per step done
(`stepsDone` in the case summary and history) and the others are pale; a send-back
makes rings pale again. An approved case turns into a solid seal with every ring
strong, however few steps it took. Colours are the `--cat-*` tokens, which a brand
does not override. The size is set in CSS with `--rosette-size`. In the portal's own
pages it is decoration: `aria-hidden`, with the same facts as text beside it. The
verification page draws it with an empty centre (`icon={false}`) and a text equivalent
(`label`), as the certificate prints it. No text may present it as proof that a case or
document is genuine.

The document service draws the same geometry in Java for the certificate PDF.
`src/components/rosette-vectors.json` holds seeds with their expected paths, and the tests
of both modules read it. After an intended change to `rosettePaths.ts`, regenerate it from
`frontend/` and update the Java code:

```bash
node --input-type=module -e "
const {rosettePaths}=await import('./src/components/rosettePaths.ts');
const {writeFileSync}=await import('node:fs');
const seeds=['3f2b8c1e-9a47-4d0b-bc55-6e1f0a7d2c94','BR000001','VR000417','VR000418'];
writeFileSync('src/components/rosette-vectors.json',JSON.stringify(seeds.map(seed=>({seed,detail:'fine',rings:rosettePaths(seed,'fine')})),null,2)+'\n');
"
```

## Routing

The SPA is built twice from one codebase. `VITE_PORTAL` (`src/portal.ts`, fixed at build time,
`npm run build:backoffice` or the Dockerfile's `PORTAL` argument) picks the portal: the citizen
build (`openregistry-frontend`) holds the PartA routes, the back-office build
(`openregistry-backoffice`, for the internal network only) the PartB routes, and Vite leaves the
other portal's pages out of the bundle. The back-office build signs in with the Keycloak client
`openregistry-backoffice`. The citizen portal serves anyone with the `applicant` role, staff
included, as an applicant; the back office serves staff (`civil-servant`, `statistics-viewer` or
`openregistry-admin`). An account with no place in the portal gets a text instead of routes. The
backend and engine ignore a staff role outside the back office anyway
([`security.md`](security.md) §14). `npm run dev:backoffice` serves the back office on `:5174`
and adds the ingress token, as its nginx does. The TaskDetail and CompletedProcess pages are in
both builds.

### PartA — applicant (citizen build)

| Path | Component | Purpose |
|---|---|---|
| `/` | `ServicesPage` | Pick a service and start a new instance |
| `/my-processes` | `MyProcessesPage` | The applicant's own instances + live status pill |
| `/my-files` | `MyFilesPage` | Every document of the applicant's own cases, certificates first |
| `/notifications` | `NotificationsPage` | The applicant's notifications, newest first, a page at a time |

### PartB — civil servant / back office (back-office build)

| Path | Component | Purpose |
|---|---|---|
| `/` | `TasksPage` | Two-pane worklist: filterable case list on the left, embedded form / history / incident block on the right |
| `/start` | `StartCasePage` | Civil servants only. Service picker, person search by personal code, the person's contacts, and a Start button; opens the first task of the new case. |
| `/persons` | `PersonsPage` | Civil servants only. Search a person by personal code, add one the registry lacks, edit names and contacts. `?code=` runs the search on arrival. |
| `/incidents` | `IncidentsPage` | Open engine incidents across all services; retry (the worklist also shows incidents inline; this page is the cross-service overview) |
| `/assignment` | `AssignmentPage` | Administrators only (`canAdminister`, the `openregistry-admin` realm role). Per service manual or automatic assignment of review tasks, each reviewer's availability and maximum of open tasks, and the latest automatic decisions with their reasons, through `/api/admin/assignment` (`api/assignmentApi.ts`). |
| `/statistics` | `StatisticsPage` | Case indicators against the previous period, case flow, per-service comparison, back-office team figures and open failures. Follows the `statistics-viewer` realm role (`canViewStatistics`), not `isCivilServant`; all PartB users have it through their group, and a statistics viewer without the civil-servant role lands here. See [`statistics.md`](statistics.md). |

### Public, without signing in

These routes sit in `main.tsx` outside `AuthProvider`, in both builds; the token in the URL is the
credential: `/consent/:purpose/:token`, `/pay/:token`, `/invoice/:token` and `/verify/:token` (with
`PublicFrame`), and the demo bank's `/mock-bank/:sessionId`.

### Shared

| Path | Component | Purpose |
|---|---|---|
| `/tasks/:taskId` | `TaskDetailPage` → `TaskDetailView` | Renders the React form for one task; completing it returns the user to their list (`/` for civil servants, `/my-processes` for applicants). Deep-link route; the civil-servant worklist embeds the same `TaskDetailView` in its right pane. |
| `/processes/:processInstanceId` | `CompletedProcessPage` → `ProcessHistoryView` | Read-only view of a process instance (ended OR in-flight) — last completed user task's form pre-filled from the case's last form (`GET /api/cases/{id}/last-form`). Deep-link route; the civil-servant worklist embeds the same `ProcessHistoryView` in its right pane when the selected case has no active user task. |

A catch-all `*` route redirects to `/` so the role-appropriate landing page
always wins after a logout/login. There is no per-route role check beyond
which routes are rendered — the engine's authorization filter is the real
gate.

## Pages

Each page is described in terms of the client functions it calls — for the
underlying HTTP methods and paths, see the canonical
[endpoint table](#camunda-rest-endpoints-used).

### `ServicesPage` (`src/pages/ServicesPage.tsx`) — PartA

Landing page: a heading and one list of the live services, each with its
category icon, name, one-line summary and a start button. Nothing else sits
on the page, so the services are the first thing an applicant sees. The
summary comes from the catalog texts (`catalog:services.<processDefinitionKey>.summary`,
see "Service catalog and texts"); a service the catalog does not list
shows none.

- `listServices()` (`api/servicesApi.ts`) populates the list from the
  backend's anonymous `GET /api/public/services` (the engine takes no
  anonymous call); services are ordered by
  `categoryOf(s.key)` in `CATEGORIES` order (see `services/categories.ts`).
- `startService()`: anonymous → triggers `login()`; authenticated →
  `startCase(key)` (`POST /api/forms/processes/{key}/start`, body `{}`), then
  `firstTaskId(instanceId)` (`api/firstTask.ts`) polls `listTasksByInstance`
  for up to about five seconds, because a first task can come from an
  asynchronous engine job, then navigates to `/tasks/{taskId}`. If no task
  appears, navigates to `/my-processes` instead.
- Anonymous users can browse the catalog; sign-in is only required to start.

### `MyProcessesPage` (`src/pages/MyProcessesPage.tsx`) — PartA

- `listMyCases()` (`GET /api/cases`, newest first, paged at 200 and followed
  to the end) returns every case the applicant started, with its status, end
  activity, open step, number of steps done and send-back reason. One `listTasks()` call supplies
  the engine's own task id for the applicant's open task, so a case whose
  record has not caught up with a just-completed task never links to it.
- The status comes from the case summary. The applicant's own step is
  detected by `openStep.assignee === username` (the BPMNs assign it to
  `${initiator}`), so the logic works for every service without hardcoded
  task ids:

  | Case state | `sendBackReason` | Status pill | Bucket |
  |---|---|---|---|
  | open user step assigned to me | empty / absent | **Awaiting submission** | Needs your attention |
  | open user step assigned to me | non-empty | **Sent back for corrections** | Needs your attention |
  | open wait step `Task_WaitForPayment` | — | **Payment required** (card opens `/pay/{token}` via the payment-link endpoint) | Needs your attention |
  | open wait step, any other | — | **Waiting for signatures** (step name in the meta line) | In progress |
  | open user step of the back office | — | **Under review** | In progress |
  | running, no open step | — | **Processing** | In progress |

- **Drafts.** Opening a service starts the process instance at once, so an
  abandoned form would otherwise sit in the list for good. `GET
  /api/cases/drafts` names the applicant's cases with no completed task yet;
  their card reads "Draft, not submitted yet" and carries a **Delete**
  button with an inline confirmation. `DELETE /api/cases/{id}` removes the
  case from the engine and the backend's case history, so it leaves the list entirely.
  A sent-back case is never a draft, because its first task was completed
  once. If the drafts call fails the page renders without Delete buttons.
- Finished cases are labelled **Approved** if completed with outcome `EndEvent_Approved`,
  otherwise **Ended** (cancelled cases included).
- Every row is clickable. When the applicant task is active, the row links to
  `/tasks/{taskId}` (editable form); a payment-required card fetches a pay
  link for the case and opens the public `/pay/{token}` page. Otherwise — finished OR in-flight
  with no applicant task — the row links to `/processes/{instanceId}`
  (read-only form + case-progress stepper), so an applicant can always see
  where the case is while the back office holds it.

### `MyFilesPage` (`src/pages/MyFilesPage.tsx`) — PartA

- One place to find certificates without opening each case. `GET
  /api/documents/mine` returns every document of every case the caller
  started, running or ended, newest first, each with its
  `processInstanceId`. The backend picks the cases from the engine's
  case history for the token's user, never from an id the client
  sends, and reviewers get only cases they started themselves.
- Service names come from `listMyCases` plus
  `listProcessDefinitions`; if either fails the rows still render, just
  without the service name.
- Filter chips: **Certificates and issued documents** (the `generated-*`
  categories, the default), **Uploaded by me** and **All files**, each with
  its count, plus a search over file name, category and service.
- Each row downloads through the same 60-second presigned URL as the
  case's Documents card and links to `/processes/{instanceId}`.

### `TasksPage` (`src/pages/TasksPage.tsx`) — PartB

Two-pane civil-servant worklist. Left: filterable case list. Right: the
selected case's detail (active form, read-only case view, or incident block —
whichever applies). A button in the list header collapses the list to a
narrow rail (expand button, row count, vertical title) so the detail gets the
full width; the open form keeps its state, and the choice is remembered in
`localStorage` under `ereg-worklist-collapsed`.

- `listWorklist()` (in `worklist.ts`) loads the worklist: every running case plus the
  newest 100 of any status (`GET /api/review/cases`, `civil-servant` or
  `openregistry-admin` only), newest first, joined with `listIncidents()` and `listTasks()`
  from the engine runtime. The record supplies the service, case number,
  applicant name (resolved by the engine at the start, for every service), status and open step; the runtime supplies only the open
  task's id for claiming and the incidents. Returns one `WorklistRow` per
  case. Cases without an open user task show the wait step's name inline,
  e.g. "⏳ Wait for state fee payment" — no Cockpit needed to see where a case
  is parked. A link to an older closed case (`?case=<id>`) opens it read-only
  although the list does not hold it.
- **Assisted cases.** `CaseSummary` and `WorklistRow` carry `assistedBy` (the civil servant who
  started the case for the person) and `ownerContacts` (the person's contacts at the start); both
  are null for a self-started case. An assisted row gets an "Assisted" tag, and an assisted case in
  `corrections` shows its snapshot contacts (kind, value, relation, name) above the open task.
  The task opens for the civil servant like any other, through the `civil-servant` candidate
  group. An unlinked assisted case is owned by `person:<id>`; `applicantLabel()` never shows
  that id and the case reads by the applicant's name.
- **Filters** (all multi-select, empty = show all):
  - **Service** — process definition key
  - **Task** — current user-task `taskDefinitionKey`
  - **Status** — `pending` · `incident` · `confirmed` · `rejected`
  - **Applicant name** — substring match
  - **My cases** toggle — filters to `currentTask.assignee === username`
  - **Show drafts** checkbox, off by default — drafts (active, no user task
    completed yet, so the applicant has not submitted the first form) are
    hidden from the list and its count; a draft with an open incident is
    always shown. `listWorklist()` sets `isDraft` when the open step is the
    case's first (`position` 0), since a send-back loop reopens the first task
    as a later step; this matches the backend's rule for `/api/cases/drafts`. Shown drafts carry a dashed "Draft" tag.
  - **Show payments** checkbox, off by default — cases parked on the fee
    payment receive task (`awaitingPayment`, any activity id matching
    `wait…payment`, today `Task_WaitForPayment`) are hidden the same way, since the
    applicant pays and the back office has nothing to do; one with an open
    incident is always shown.
- **Status** is computed in `statusFor()` from the case summary:
  - running + ≥1 open incident → `incident` (row gets soft red wash)
  - running, open user step held by the starter with a send-back reason → `corrections`
  - running otherwise → `pending`
  - ended with an outcome (end activity id) matching `/reject/i` → `rejected`
  - ended any other way → `confirmed` (default-confirmed because today's
    services have no terminal "rejected" end event, and a cancelled case also
    reads as confirmed; see the function's JSDoc)
- Selection lives in `?case=<processInstanceId>`. Right pane renders one of:
  - `IncidentBlock` if the selected row has open incidents (Retry buttons
    call `retryIncident(incident.id)` when the incident is `retryable`)
  - `TaskDetailView` if the row has an active user task (editable form)
  - `ProcessHistoryView` otherwise (read-only form populated from the case data)
- After a successful `completeTask`, `clearCase()` + `load()` refresh the
  list. `cache: 'no-store'` on every task fetch keeps the post-
  complete refetch from serving the browser's stale cached response.
- List header shows a **↻** refresh button + "Refreshing…" status during a
  background fetch (`aria-live="polite"`).

### `PersonsPage` and `StartCasePage` — PartB

Both routes are declared only in the civil-servant branch of `App.tsx` and linked from its nav, so
other roles are redirected to `/`; the backend enforces the `civil-servant` role on
`/api/backoffice/**` regardless. `api/personsApi.ts` is their client (`BackofficeError`).

- **`/persons`**: the personal code is posted to `POST /api/backoffice/persons/search` (never put in a
  URL). A hit shows an edit form (given name, family name, contact rows with kind, value,
  relation, the other person's name for a non-own relation, and a primary checkbox) that
  `PUT`s the whole contact list; a miss (`person_not_found`) shows an add form that `POST`s.
  Refusals (`person_exists`, `two_primary_contacts`, `invalid_*`, `not_supported`,
  `person_registry_unavailable`) render as `form-error` text from the `errors` namespace
  by code; an unknown code falls back to its HTTP status text. Texts: `persons`, `start-case` and
  `errors` in `en`, `ar` and `es`.
- **`/start`**: pick a service (`GET /api/public/services`), find the person, read their contacts.
  `missingContacts()` checks for a primary email and a primary mobile or phone; when one is
  missing the page says which, links to `/persons?code=<code>` and keeps Start disabled. Start posts
  `{serviceKey, personalCode}` to `POST /api/backoffice/cases` (with the SPA's `Accept-Language`),
  then looks up the new case's open task with `/api/tasks?processInstanceId=` (the start event
  creates the task at once, so the retries, up to about three seconds, are only a safeguard) and
  opens `/tasks/<id>`; with no task, or a failed lookup, it opens the worklist on the case. After
  the start succeeds the page never shows the start failure again and keeps Start disabled, so a
  second case cannot be started from it. A backend `missing_contacts`
  refusal shows as text with the same link.

### `IncidentsPage` (`src/pages/IncidentsPage.tsx`) — PartB

- Cross-service overview. Lists open incidents via `listIncidents()`. For
  `retryable` incidents (failed jobs), surfaces a **Retry** button that calls
  `retryIncident(incident.id)`; the backend gives the job one more attempt. The worklist also folds incidents into each case's row —
  this page is the flat "what's stuck across the whole engine" view.

### `StatisticsPage` (`src/pages/StatisticsPage.tsx`) — `statistics-viewer`

- Calls `GET /api/statistics` (`api/statisticsApi.ts`), never `/engine-rest`:
  the backend aggregates its case history and the engine's open incidents. It fetches the chosen period and
  the one of equal length before it (`previousRange`), so every indicator
  shows its change. Refreshes every 5 minutes.
- Layout: a navy hero band (`--banner-*` tokens) with
  the period buttons, service chips, task filter and a "needs attention"
  strip; then indicator tiles with sparklines (a tile picks the metric in the
  per-day chart), service mix, a case-flow Sankey, a service comparison table
  (a row focuses the page on that service), back-office team figures and the
  open failures.
- Charts are plain HTML/SVG coloured by the `--stat-*` and `--flow-*` tokens;
  every value is also in text (tiles, node labels, legends, tables, tooltips).

### `VerifyPage` (`src/pages/VerifyPage.tsx`): public

The page a certificate's QR code opens, read from `GET /api/public/certificates/{token}`
on every visit. The status is the heading, in words; a valid certificate has a solid frame
and a sealed rosette, a withdrawn one a dashed frame, the withdrawal date and four pale
rings. Below are the kind (`catalog:certificates.<service key>`, else a general word),
issuer (`issuerOf`), number, subject and issue date, for comparing with the paper. Only the
endpoint's own `404 not_found` (or a token with characters no token has) reads "not in the
register"; every other failure reads as a check that is not possible now, says nothing
about validity and offers to try again.

### `InvoicePage` (`src/pages/InvoicePage.tsx`): public

The page the invoice link in an email opens. It reads the service, the file's name and its date from
`GET /api/public/invoices/{token}` and downloads nothing by itself: only the button asks for the
download address, so a mail scanner that opens the link fetches no file. An unknown or expired link
and a failed call have different texts.

### `TaskDetailView` + `TaskDetailPage` — shared

`TaskDetailView` is the reusable form host. `TaskDetailPage` is a thin route
wrapper around it.

- Loads `getTask(taskId)` and `getTaskVariables(taskId)` in parallel.
- Unwraps `{value, type}` variables to plain values.
- Loads the task's Camunda form from `/api/tasks/{id}/form`
  (`DeployedForm`), checked against `task.camundaFormRef.key`.
- Renders the form with `task`, `data`, `onComplete`, `submitting`, `readOnly` props.
- With `readOnly`, every scalar field (text, number, email, select, date,
  time, radio, checkbox) is one `label – answer` row like the summary rows
  (`form-renderer/schema/readonly.tsx`): a radio shows only the chosen option, a
  checkbox Yes or No. Lists, files and rows keep their own read-only views.
- `onComplete` sets the assignee, calls `submitTask(...)` (`POST /api/forms/tasks/{id}`; the form's values are read with `getTaskFormValues`, `GET /api/forms/tasks/{id}`) and fires the `onCompleted` callback;
  the route page navigates back to the role's list, the worklist clears
  selection and refetches.
- `topSlot` prop lets the host inject a Back/Close button into the card head.

### `ProcessHistoryView` + `CompletedProcessPage` — shared

`ProcessHistoryView` is the reusable read-only view. `CompletedProcessPage`
is a thin route wrapper.

- Works for ended, cancelled and in-flight cases. Loads `getCaseHistory`
  (`GET /api/cases/{id}/history`), then `getServiceModel` for the
  service and end-event names.
- Renders the LAST completed user step's form with `readOnly` set, populated
  from the case data the record holds — that's the most recent snapshot of the
  case from the user's perspective.
- Header line adapts: `Submitted {date} · Currently with {step}` for in-flight,
  `Completed {date} · {outcome}` for ended.
- Same `topSlot` pattern as `TaskDetailView`.
- In the back office an ended or cancelled case also gets `CertificateCard`, so both the
  route page and the worklist pane have it. It shows the case's certificate
  (`GET /api/backoffice/cases/{id}/certificate`, nothing on 404) and withdraws a valid one:
  a reason of 1 to 500 characters, then a confirmation step that says it is final.

### `NotificationsPage` (`src/pages/NotificationsPage.tsx`) — PartA

`listNotifications()` in pages of 20. A row says what happened by the notification's
`kind` (an unknown kind gets a general sentence), with the service name, case number and
time; the texts are the core namespace `notifications`. A `sent_back` or `payment_due`
row leads where the case's row on My cases does (`pages/caseTarget.ts`, with the pay
link for a payment), any other to the case page. Following a row marks it read;
"Mark all as read" sends only the ids on the page. The case page
(`notifications/CaseNews.tsx`) shows the case's unread ones as highlighted lines, marks
them read, and keeps them until the page is left.

## Forms

### Contract — `FormProps` (`src/form-renderer/types.ts`)

```ts
export interface FormProps {
  task: CamundaTask;                                    // current task
  data: Record<string, unknown>;                        // unwrapped variables
  onComplete: (variables: CamundaVariables) => Promise<void | boolean>; // false: refused, drafts go on
  submitting: boolean;
  readOnly?: boolean;                                   // history view, no submit
}
```

A form is a React component of type `ComponentType<FormProps>`. It is
responsible for:

1. Rendering inputs / read-only fields from `data`.
2. Local validation before submit.
3. Calling `onComplete(variables)` with the **CIB seven typed variable shape**:
   `{ <name>: { value, type: 'String' | 'Integer' | 'Long' | 'Double' | 'Boolean' } }`.
4. Disabling its submit controls while `submitting` is true.
5. When `readOnly` is true (CompletedProcessPage), rendering everything
   disabled and hiding submit actions.

There is a single
component per form; "review" forms render their fields read-only and still
complete with an outcome variable.

### Existing forms

The four forms below are Camunda forms (`<form-id>.form`) in
`cib7/src/main/resources/processes/<service>/`, generated from their specs and
deployed with the process.

| Form id | Reads | Writes |
|---|---|---|
| `owner-vehicle` | `firstName`, `lastName`, `applicantEmail` (read-only, from the case record), `age`, `objectId`, `additionalOwners` (case record), `sendBackReason` (banner on re-submit) + vehicle list from `/registry/vehicles` (the domain registry's public list, anonymous) + ID upload via `/api/documents` | through `/api/forms`: `age`, `objectId` (VIN) and `additionalOwners` (`[{name, email}]`; the registry assigns party ids) into the case record, `pendingIdDocument: Json` and `sendBackReason: ''` to the engine |
| `vehicle-review` | submitted data + registry values + `sendBackReason` (read-only) | **Accept:** `decision: 'approve'` / **Send back:** `decision: 'sendback'` + `sendBackReason: String` |
| `business-details` | OÜ founding details + AoA upload + co-founders | same contract shape as `owner-vehicle`, founder semantics |
| `review-business-registration` | submitted data (read-only) | same `decision` / `sendBackReason` contract as `vehicle-review` |

## Branding

The built-in look is the default; `frontend/public/branding/`, served
at `/branding/`, overrides parts of it. The Keycloak login pages follow
the same files: compose mounts the folder into the `cib7` theme
(`login/resources/pack`), and `template.ftl` reads it at render time with the
same rules, so a rebrand reaches the portal and the login pages at once. `src/pack/brand.ts` reads it
before the first render, together with the catalog:

| File | What it sets | Built-in default |
|---|---|---|
| `tokens.json` | brand colour tokens per scheme (`primary`, `primary-hover`, `primary-ink`, `primary-soft`, `primary-soft-border`, `mesh-1`..`mesh-4`, `banner-bg`, `banner-fg`, `banner-strong`; the SPA and the login theme use `light` only, the mobile app also `dark`, and `mesh-*` is accepted but unused) and the `display` and `body` font families | `src/styles/tokens.css` |
| `brand.json` | `logo` (`light`, optional `dark`) and `favicon`, image files beside it | the Landmark mark (`components/BrandMark.tsx`), no favicon |
| `locales/<lang>/brand.json` | `name`, `sub` (header and footer), `portal` (official banner); `name` is also the page title | `src/i18n/locales/<lang>/brand.json` |

Format v1 is strict: only those token names, hex colours (`#rrggbb`), font
family names, and image file names without a path. An invalid file is
refused whole and logged; the built-in default stays, so a broken branding
file never blanks the page. Tokens become one `<style id="pack-theme">` after
`tokens.css`, with the same selectors. A brand font must be one the page
loads; today that is the Google Fonts link in `index.html` (Bricolage
Grotesque, Source Sans 3), so loading brand font files is still open.
`src/pack/brand.test.ts` checks the branding, including WCAG AA
contrast of `primary` against `primary-ink` and the page surface in both
schemes. The colour category accents and status hues are not brandable.

## Service catalog and texts

The SPA holds no service-specific code or text. Before the first render,
`main.tsx` calls `loadPack()` (`src/pack/catalog.ts`), which reads
`/content/catalog.json` (catalog format v1) and then every namespace it lists
in each of the catalog's languages, `/content/locales/<lang>/<namespace>.json`, into
i18next:

- **`catalog`**: per service a summary for the services page and a fee name
  for the payment page, per issuer a name and subtitle, and per document
  category its label (`documents.<category>`; `documentLabel()` in
  `api/documentsApi.ts` falls back to the core's label for
  `generated-certificate`, then to the code).
- **`consent`**: the wording of the co-signing page per purpose
  (`<purpose>.title`, `intro`, `consent`, `partiesHeading`, `send`,
  `sentTitle`, `sentBody`, `rejectedBody`, a label per detail and document,
  and optionally `values.<detail>` to format a value, e.g.
  `{{value, currency(EUR)}}`). It merges with the core `consent` namespace,
  which holds what every purpose shares. One page,
  `/consent/:purpose/:token`, serves every purpose; the backend's status
  response carries the descriptor's details and documents by name.
- **`names`**: translations of the English display names the engine returns
  (process, task and activity names), keyed by the English name.
  `translateBackendName()` looks them up; an unknown name, such as free text
  from a civil servant, shows as it is.
- **one namespace per form** (see below).

`catalog.json` also says which category each service belongs to
(`categoryOf()`) and which issuer bills it, with the issuer's colour tone
(`issuerOf()`, the payment header's `pay-header-primary` / `pay-header-ok`).
The catalog is strict: an unknown key or value refuses it as a whole, and so
does a missing or unreadable file. The SPA then still starts, on core texts
only, and logs why. nginx serves `/content/` and `/branding/` with
`Cache-Control: no-cache`, so a new deployment shows at the next page load.
`src/pack/pack.test.ts` checks the content: every declared language has the
same keys, and every text a
form definition uses exists.

## Languages

The SPA ships its own texts in `en`, `ar` (right-to-left) and `es`
(`src/i18n/locales/<lang>/<namespace>.json`, 14 namespaces). The services
offer a subset: `catalog.json` carries a `languages` list (default first,
must include `en`, only those three, no duplicates; absent means
`["en", "ar"]`), `["en", "es"]` today. It must equal `openregistry.languages`
in the cib7 and backend `application.yaml` (the engine's
`LanguagesAgreeTest`); the service-builder writes it from there.

Start-up order in `main.tsx`:

1. `loadPack()` reads the catalog and returns its languages (`["en"]`
   when the catalog cannot be read), loading service texts for those only.
2. `visibleLanguages()` drops the languages in `HIDDEN_LANGUAGES`
   (`src/i18n/languages.ts`, now `["ar"]`): if the catalog lists one, its texts
   are still shipped and checked, but the portal does not offer it, and since requests carry
   the portal language as `Accept-Language`, no case starts in them from the
   SPA. The login page and the mobile app are not affected.
   `applyPackLanguages()` then takes the remembered
   language (`localStorage` `openregistry.lang`) when it is offered; one that is
   not gives way to the default, not to the browser. With nothing
   remembered it takes the first offered browser language, else the default.
   It stores the result and sets `<html lang>` and `dir` (`rtl` only for
   `ar`). The detector never caches (`LANGUAGE_DETECTION`), so `openregistry.lang` is
   written only here and by `LanguageSwitcher`.
3. `loadBrand()` reads the brand texts for the same languages.

`LanguageSwitcher` lists those languages in the catalog's order and renders
nothing when there is only one. `format.ts` formats Spanish with `es-419`.
`src/i18n/coreLocales.test.ts` holds `en`, `ar` and `es` to the same keys
(plural families compare by base key, since Spanish also needs `_many`) and
fails per key as `<lang>/<namespace>.json lacks <key>`.

A case start (`POST /api/forms/processes/{key}/start`, `formsApi.ts`) and an
assisted start send `Accept-Language` set to the active language; the backend
passes it on and the engine takes the case language from it.

## Errors

Every API client throws an `ApiError` (`src/api/apiError.ts`): `IncidentsApiError`, `TasksApiError`,
`ConsentError`, `DocumentsApiError`, `PaymentError`, `StatisticsApiError` and
the small clients for drafts, payment links and services. Its error keys name the
core text in the `errors` namespace, chosen in this order: the backend's
`code` (`errors:<code>`), the engine's error `type`
(`errors:engine.<type>`), the HTTP status (`errors:http.400`, `401`, `403`,
`404`, `409`, `errors:http.5xx` for any 5xx, `errors:http.4xx` for other
4xx), and `errors:network` when no answer came. `errorKeys` gives the same
chain as a list, so a code or engine type without a text reads as its status
text, never as a raw key. Pages call `actionError(t, action, error)` from
`src/i18n/errorText.ts`, which puts the translated reason into the action's
own sentence (`errors:action.<name>`). A page keeps the caught error as a
`Failure` in state (`{ action, cause }` or `{ key }`) and calls
`failureText(t, failure)` while rendering, so a language switch re-translates
a shown error and a data-loading hook has no `t` in its dependencies (which
would reload the data and drop the form's unsaved input). The server's message, status and code
go to the browser console (`console.warn`) and stay on the error as
`serverMessage`; `noServerMessage.test.ts` fails when a component renders
`serverMessage` or an error's `message`. The sign-in failure (`AuthProvider`)
and an invalid form definition (`DeployedForm`) show a translated sentence too and
log the detail. On the consent page a service text
`consent:<purpose>.errors.<code>` is tried before the core text.

## Schema-driven forms

Forms are data, not code, and belong to the process: each form spec becomes a
Camunda form (`<form-id>.form`, a form-js schema with `openregistry`
extensions, see `docs/service-files.md`, "Form files") deployed with the BPMN
that names it by `camunda:formRef`. Any portal that renders a task gets the
same form from the engine:

- **Open task:** `form-renderer/DeployedForm.tsx` loads
  `/api/tasks/{id}/form`; the backend asks the engine's deployed-form endpoint
  with the caller's Bearer, which the engine serves only to a caller with a
  grant on the task.
- **Finished or parked case:** `ProcessHistoryView` loads
  `/api/cases/{id}/last-form`, the form of the case's last completed step from
  the case's own process version (applicants cannot read deployments), and its
  values from `getCaseFormValues` (`GET /api/forms/cases/{id}?form=<formId>`).

`form-renderer/schema/camundaForm.ts` reads the `.form` into the form model v1 and
checks it with `parseDefinition` (`form-renderer/schema/definition.ts`); a form that is
not the one the task names is refused. The texts under `openregistry.texts`
become the i18next namespace named after the form id, in every language the
form carries. `form-renderer/schema/SchemaForm.tsx` draws the model with the usual
classes (`form`, `summary`, `field`, `field-input`, `btn`, `form-error`). A
failed call shows "No form definition found."; an invalid form shows a
translated sentence and logs the detail.

- **Elements:** intro texts (with a resubmission variant and a send-back
  banner), a read-only summary (plain values, a template over several
  variables, a coded value shown as text, or a list), fields of type
  `display`, `text`, `textarea`, `number`, `email` (text and email also as
  identity fields from the account), `select` (options from a backend
  registry), `file` (one upload through `FileUpload`), `contacts`
  (repeating name and email rows), `radio` (choices with hints) and `rows`
  (repeating rows of several columns, e.g. board members), notices, and actions that complete the task with
  fixed values or field input. An action that reveals fields (for example
  "Send back…" with a reason) works in two steps: show the fields, then
  confirm or cancel.
- **Texts** are i18n keys in the form's own namespace,
  in `frontend/public/content/locales/<lang>/<namespace>.json`.
- **Strict:** an unknown key, element type or a reference to a missing field
  or action refuses the whole definition with "The form definition … is
  invalid", instead of drawing half a form.
- **Serving:** `frontend/public/content/` and `frontend/public/branding/`
  are part of the Vite build output; nginx serves them at `/content/` and
  `/branding/` (`location ^~ /content/`, an honest 404 for a missing file),
  and `npm run dev` serves them from `public/` the same way. Without a
  readable catalog the SPA starts on its own texts and the services page
  says that the service texts are missing.
- **Registry selects** can cascade (`source.parent`: only the entries that
  belong to the chosen parent, cleared when the parent changes) and pick the
  only entry by themselves (`source.pickSingle: true`: while exactly one entry
  is offered and the field is empty, e.g. a region's one office).
- **Computed defaults** (`defaultWhen`) are a fixed text per condition or
  `{when, from: <field>}`, which follows another input field while the user
  has not typed over it (a contact name starts as the name typed on an
  earlier tab and stays editable).
- **Print documents** (`printDocument`) lay their cells on a four-column grid;
  a `stamp` cell with `rows: 2` spans two grid rows, so the stamp box sits
  beside two lines of names and signatures.
- **Fixed-length values** (`fixedLength`, the personal code): a monospaced
  underlay shows an underscore for every character still missing.
- **Checks** before completing (`values.ts`) look at every field at once:
  each field that needs attention gets the error border and its message under
  it (`field-invalid`, `field-message`, `aria-invalid`), a summary above the
  buttons lists all of them, and a field's mark goes away as soon as it is
  edited. The messages cover required values, integer ranges, email, the email required once
  contacts are listed, contact rows (name, email, repeats, not the own
  email). A row cell with a `rangeMessage` shows its message as soon as its
  value is out of range, without waiting for completion. The engine checks
  the values again against the value schema.
- **Dates** follow the catalog's optional `dateFormat` (`src/i18n/dateFormat.ts`):
  a `date` field is typed and shown in it, with its separators added as the
  user types and the browser's calendar behind an icon; summaries, read-only
  answers and back-office lists show it through `packDate` and `formatDate`.
  Values stay ISO `YYYY-MM-DD`. Without `dateFormat`, the native date input
  and the locale's format are used as before.
- **All four forms are Camunda forms:** `owner-vehicle`, `vehicle-review`,
  `business-details`, `review-business-registration`. There is no React
  escape hatch: a form the model cannot express needs a change to the model.

## REST client (`api/`)

### `tasksApi.ts`

The engine has no public route, so the SPA reads tasks, task forms and a
service's flow through the backend, which forwards the caller's Bearer.

Exported types: `ProcessDefinition`, `CamundaTask`, `CamundaVariable`,
`CamundaVariables`, `CamundaVariableType`, `ModelStep`, `ServiceModel`.

Exported functions: `listProcessDefinitions` (`/api/public/services`),
`listTasks`, `listTasksByInstance` (`/api/tasks`), `getTask`
(`/api/tasks/{id}`), `getDeployedForm` (`/api/tasks/{id}/form`),
`getServiceModel` (`/api/services/{key}/model`) and `serviceNameFor`. A
refusal throws a `TasksApiError` keyed by the backend's `code` (`not_found`,
`engine_failed`). `bpmn.ts` turns a `ServiceModel` into the flow graph
(`flowGraph`) and the step names (`activityNames`).

### `incidentsApi.ts`

The back office's incidents and their retry, through the backend
(`/api/backoffice/incidents`). Exported: `Incident`, `IncidentsApiError`,
`listIncidents`, `retryIncident`. An incident carries `retryable` instead of
its job id; the retry names the incident and the backend finds the job.

`api/formsApi.ts` is the client of the backend's generic form API (`/api/forms/**`, the user's
own Bearer): `getTaskFormValues`, `saveTaskDraft`, `submitTask` (an `already_submitted` answer
is a success), `startCase` and `getCaseFormValues`. Its errors are `FormsError`s keyed by the
backend's `code`.

The SPA never reads the engine's history. Cases come from the backend through
`caseHistoryApi.ts` (below), and a test (`src/noEngineHistory.test.ts`) fails
when a non-test source file contains an engine history path.

`incidentsApi.ts` fetches with `cache: 'no-store'`: the worklist refetches
right after a retry, and a cached answer would still show the incident.

### `caseHistoryApi.ts`

Typed client for the backend's case history (all JWT, same-origin `/api`).
Types: `CaseSummary`, `CaseStep`, `CaseHistory`, `CasePage`. Functions:
`listMyCases` (`GET /api/cases`, all pages), `countMyCases`
(`GET /api/cases/count`, the nav badge in `App.tsx`), `listReviewCases`
(`GET /api/review/cases`, for `worklist.ts`) and `getCaseHistory`
(`GET /api/cases/{id}/history`, for `ProcessHistoryView` and
`ProcessTimeline`). Failures throw a `CaseHistoryError` (an `ApiError`).

### `bpmn.ts`

Helpers over the `ServiceModel` the backend returns: `activityNames` (step names
by id), `flowGraph`, and `nextSteps`, which walks one likely path forward for the
case timeline. At a gateway it takes the first flow that is not the default,
because the default is the fallback.

### Backend API clients (`documentsApi.ts`, `paymentsApi.ts`, `invoicesApi.ts`, `consentApi.ts`)

Thin typed clients for the business microservice's `/api/**` surface (same
origin, routed to `backend:8085` by Vite/nginx/Traefik). `documentsApi`
attaches the Keycloak Bearer (uploads stage via presigned PUT directly to
RustFS — the one browser call that leaves the SPA origin); the others are
deliberately unauthenticated: they serve the public token-link pages
(`/consent/<purpose>`, `/pay`, `/invoice`) and the vehicle dropdown, where
the engine-signed capability token in the URL is the credential. The SPA
treats the token as opaque and never creates one
([security rule 3](security.md#3-capability-links)). The pay page can only
start a checkout; the demo bank (`/mock-bank/:sessionId`) stands in for the
external provider, whose signed callback is what marks a fee paid
([rule 4](security.md#4-external-facts-need-proof)). `paymentLinkApi` is
the one Bearer-authenticated call here: it asks the backend for a pay link
for the signed-in applicant's own case.

## Authentication

The SPA authenticates against Keycloak using OIDC PKCE via `keycloak-js`.
Visitors who are not signed in see the services and the public pages.

### Files

| File | Responsibility |
|---|---|
| `src/auth/keycloak.ts` | Single `Keycloak` instance keyed by `VITE_KEYCLOAK_*` env (defaults: `http://localhost:8180`, realm `openregistry`, client `openregistry-frontend`). `/env.js` overrides the build's values. Exports `ensureFreshToken()` that calls `updateToken(30)` and returns the current access token. |
| `src/auth/AuthProvider.tsx` | Calls `keycloak.init({ onLoad: 'check-sso', pkceMethod: 'S256' })` once, renders a loading state until it resolves. Provides `useAuth()` which exposes `{ username, realmRoles, isApplicant, isCivilServant, logout }` — `realmRoles` is `realm_access.roles` from the access token; the booleans drive PartA/PartB routing in `App.tsx`. A user with both `applicant` and `civil-servant` roles (e.g. an admin) is treated as a civil servant. Idempotent against React 18 StrictMode double-invoke via `keycloak.didInitialize`. |
| `src/main.tsx` | Wraps `<App />` in `<AuthProvider>`; nothing inside it renders until the check for a session is done. The link pages (`/consent`, `/pay`, `/invoice`, `/verify`, `/mock-bank`) are outside it. |
| `src/App.tsx` | Reads `username`, `isCivilServant`, and `logout` from `useAuth()`; renders the Part A / Part B nav and route set accordingly. |
| `src/api/tasksApi.ts`, `src/api/incidentsApi.ts` and the other `/api` clients | Await `ensureFreshToken()` and attach `Authorization: Bearer <jwt>` to every authenticated call. |

### Flow

1. SPA loads. `<AuthProvider>` mounts and triggers `keycloak.init`.
2. Without a session the user stays anonymous until they choose to sign in or start a service, which leads to Keycloak's login form.
3. After login, Keycloak redirects back; `keycloak-js` exchanges the code (PKCE) for an access token + refresh token in memory.
4. `<AuthProvider>` flips to ready; the rest of the app renders.
5. Every authenticated request awaits `keycloak.updateToken(30)` first, so a token that's within 30s of expiry is refreshed transparently.
6. "Log out" in the header calls `keycloak.logout()` which redirects through Keycloak's end-session endpoint and back to the SPA origin.

### Session expiry and task drafts

`SessionExpiryWarning` (`src/auth/`) shows a bar five minutes before the sign-in session can no longer be renewed
(`refreshTokenParsed.exp`), with a countdown and **Continue session** (`updateToken(-1)`); after the end it offers
**Sign in again**. Texts: `components:session.*`, in `en`, `es` and `ar`. An open task form
(`SchemaForm`) saves what it holds as the task's draft 1.5 seconds after each change (`DRAFT_DELAY_MS`)
(`PUT /api/forms/tasks/{id}/draft`, `saveTaskDraft`; unchecked, `draftVariables` in `values.ts`) and opens prefilled
from them, so a session that ends while the user is away has lost nothing. A failed save shows
`common:schemaForm.draftFailed`. Saving is activity: it renews the token like any other call.

### Configuration overrides

`keycloak.ts` takes each setting from `/env.js`, else from the build
(`VITE_KEYCLOAK_URL`, `VITE_KEYCLOAK_REALM`, `VITE_KEYCLOAK_CLIENT_ID`), else the
local default. In the image `docker/40-runtime-env.sh` writes `/env.js` when the
container starts, from `KEYCLOAK_URL`, `KEYCLOAK_REALM` and `KEYCLOAK_CLIENT_ID`,
so one image serves any address without a rebuild.

An empty string counts as unset. The script and an unset Docker `ARG` both write
one, and taken as a value it would make keycloak-js redirect to the portal itself
in an endless loop.

## Notifications and live updates

`NotificationsProvider` sits inside `AuthProvider` in `main.tsx` and is active only in the
citizen build for a signed-in applicant; otherwise no notification request is made.

`notifications/stream.ts` reads `GET /api/notifications/stream` with `fetch`, the token in
the `Authorization` header. The only event, `changed`, names a case; what happened is read
over REST. The provider collects events for half a second, reads the count again and tells
the pages (`useCaseChanges`). Each time the stream opens it reports that any case may have
changed. The count is also read on every page change, so the portal works without the
stream, and the channel's failures are not shown.

The stream must not keep an idle person signed in, because renewing the token renews the
session:

- it (re)connects with the current token while that has more than 40 seconds left (more
  than the 30 at which `ensureFreshToken()` renews, so the reads that follow renew nothing);
- it renews only if the person has used the page (pointer, keyboard, return to the tab)
  since the token was issued; otherwise it waits, looking every 5 seconds whether another
  API call has renewed it;
- after a failure it pauses from 1 up to 60 seconds, 60 at once on 401 or 403;
- a hidden page closes the stream.

My cases, My files, the notifications page and the case page (with its timeline, documents,
rosette and form) reload in the background: what is shown stays while they read, and a
failed reload leaves it. `TaskDetailPage` does not subscribe, so an open form is never
reloaded.

## Task and engine endpoints used

Through the backend (`tasksApi.ts`, the caller's Bearer forwarded to the engine):

| Method + path | Used by |
|---|---|
| `GET  /api/public/services` | `listProcessDefinitions` → TasksPage (via `listWorklist`), MyProcessesPage, MyFilesPage |
| `GET  /api/services/{key}/model` | `getServiceModel` → IncidentsPage, ProcessHistoryView, ProcessTimeline, TaskDetailView |
| `GET  /api/tasks` | `listTasks` → `listWorklist` (TasksPage), MyProcessesPage |
| `GET  /api/tasks?processInstanceId={id}` | `listTasksByInstance` → `firstTaskId` (ServicesPage, StartCasePage) |
| `GET  /api/tasks/{id}` | `getTask` → TaskDetailView |
| `GET  /api/tasks/{id}/form` | `getDeployedForm` → TaskDetailView |

Back office only (`incidentsApi.ts`):

| Method + path | Used by |
|---|---|
| `GET  /api/backoffice/incidents` | `listIncidents` → IncidentsPage, TasksPage (via `listWorklist`) |
| `POST /api/backoffice/incidents/{id}/retry` | `retryIncident` → IncidentsPage, TasksPage |

No build calls the engine. A new engine read goes behind a backend endpoint.

## How to add a new form

A form belongs to its service, so it is added through the service's spec:

1. **Spec** — write `docs/business/services/<service>/forms/<form-id>.md`
   (the spec template's `forms/example-form.md`) and add the user task to
   the service README's flow.
2. **Generate** — run `/service-builder`. It writes
   the BPMN user task with `camunda:formRef="<form-id>"
   camunda:formRefBinding="deployment"`, the Camunda form
   `cib7/src/main/resources/processes/<service>/<form-id>.form` with its texts in every language,
   the variable policy and value schema, and the MCP manifest entry.
3. **Check** — the tests tagged `pack` (`mvn -f cib7/pom.xml test -Dgroups=pack`,
   `cd frontend && npm test -- --run src/pack`), which run the spec's
   Submission and Behaviour examples.
4. **Verify** — `docker compose up --build` (or a test instance),
   start a process and walk through the new task.

A form ref without its `.form` file shows "No form definition found" on the
task page; the engine deploys it without a word, but the checks of the service
files (`PackConformanceTest`, `pack.test.ts`) refuse a form ref without a `.form`
of the same folder.

## Dev server, build, typecheck

```bash
cd frontend
npm install
npm run dev        # vite dev server on :5173, proxies /api → :8101
npm run build      # production build to dist/
npm run typecheck  # tsc --noEmit
```

`npm run typecheck` is the cheapest correctness check; run it after any
TypeScript change.

## Conventions

- **Style.** Google TypeScript Style Guide; match surrounding code on naming,
  imports, and formatting.
- **Components.** Function components only. Local state with `useState` /
  `useEffect` / `useCallback`. No external state library.
- **Errors surface as text.** Pages catch thrown errors and render them in a
  `<p className="form-error">`, as the translated text for the error's key
  (see *Errors*). Don't add toasts/modals for a POC.
- **No comments restating what code does.** The existing files use JSDoc on
  exported functions and types; keep that pattern. Add comments only where the
  *why* is non-obvious (e.g. the `localName` choice in `bpmn.ts`).
- **One folder per form.** Name the folder after the form id, the component in
  PascalCase. One component file per folder is fine until you actually need
  multiple.
