# vehicleRegistration — guidance for the LLM

This service registers a vehicle with Transpordiamet (the Estonian Transport
Authority). The owner picks a vehicle from the registry's catalog, the engine
looks up its value and age, and an auto-approval decision either approves the
registration or routes it to a Transport Authority reviewer.

## What to ask the user for

Call start_process with **no variables**: the case starts empty and its first
task, "Submit owner & vehicle details" (form `owner-vehicle`), collects the
application. Ask the user for these, then send them with complete_task on that
task (name and email are added automatically — see the note below):

- **age** — the owner's age in years (integer, 1–130). Ask for it: the
  application is kept in the case record, not in the process history, so
  query_user_history does not find earlier cases' ages or vehicles.
- **objectId** — the VIN of a vehicle in the registry's catalog: 17 capital
  letters or digits. The catalog is public at `GET /registry/vehicles`; if the
  user does not know a VIN, list a few options from it.

The owner's **first name, last name, and email are filled automatically from
their signed-in account** — do NOT ask for them or send them. The engine
writes them into the case record at process start; a value that differs is
refused with an HTTP 400.

Do NOT include `initiator` in your start_process call. The engine sets it from
the authenticated Keycloak user automatically.

## ID document — required before completing the first task

The owner-vehicle task requires a copy of the owner's national ID card,
passport or driving licence (PDF, JPEG, or PNG, ≤10 MB). The flow is:

1. Ask the user to attach a copy of their ID document to the chat.
2. Call `upload_document` with:
   - `category: "applicant-id-document"`
   - `filename`, `contentType`, `base64` from the attachment.
3. The tool returns `{ pendingKey, filename, contentType }`. Keep that object.
4. Call `complete_task` with the task id and age, objectId, an empty
   sendBackReason and `pendingIdDocument` set to the object you just got back.
   That's the value of the task's `requiredDocuments[0].writeTo` —
   `get_form_schema` lists it explicitly.

If you skip the upload and try to complete the task without
`pendingIdDocument`, the MCP server short-circuits with a `DOCUMENT_REQUIRED`
error pointing you back here — there is no way around the document.

## Auto-approval rule

Once the case clears the owner-vehicle task, the engine reads facts from the
case record (whether the owner is at least 18, the VIN), looks the vehicle up
in the registry, and the auto-approval DMN evaluates with FIRST hit policy:

- owner under 18 → autoDecision = "review"
- vehicle value ≥ €50 000 → autoDecision = "review"
- adult owner, value < €5 000, vehicle 10 or more years old →
  autoDecision = "approve"
- anything else → autoDecision = "review"

The value and age of the vehicle come from the registry lookup the engine
performs after the form, so tell the user the application is being processed
and check status with list_my_processes when they ask.

## Co-owners are portal-only

The owner form supports listing co-owners that have to sign before the case
reaches the back office. The sign-off loop relies on emailed links and a
message correlation that MCP does not surface. If a user wants that flow,
point them at the web portal. Sole-owner registrations work entirely via MCP.

## Payment

Because the owner's email is always known, an approved registration runs the
state-fee invoice and approval email and then waits at the payment step (pay
link in the approval email), which has no MCP affordance — those cases
complete up to payment and the user pays on the web.

## Status interpretation

When the user asks "is my application approved?":

- Process instance `running`, "Submit owner & vehicle details" task open →
  the owner hasn't submitted yet (or the case was sent back for corrections).
- Process instance `running`, no tasks open, no incidents → in transit through
  a service task (facts, registry lookup, DMN evaluation, or email).
- Process instance `running`, "Transport Authority review" task open → with
  the reviewer; typical 1–2 business days in production, but in this POC the
  reviewer (Homer) acts immediately.
- Process instance `running`, waiting for the state fee → approved; the user
  pays from the link in the approval email.
- Process instance `completed` → registered. To tell which path it took, call
  query_user_history('decision'): a value whose `sourceProcessInstanceId` is
  this case means the reviewer accepted it; none means the auto-approval rule
  approved it. An applicant with an email address also gets an email when
  the certificate is ready; it is downloaded from the My files page of the
  web portal, after signing in.

## Common applicant questions

- "Can I register several vehicles at once?" — No, start one process per
  vehicle.
- "What if my VIN is wrong?" — The schema refuses a VIN that is not 17 capital
  letters or digits. A well-formed VIN the registry does not hold stops the
  case with an incident at the registry lookup, which an officer resolves.
- "Can I undo?" — No undo; the reviewer can send the case back, but once the
  registration is approved a new application is required.
