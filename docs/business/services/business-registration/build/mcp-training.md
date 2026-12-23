# businessRegistration — guidance for the LLM

This service registers a new Estonian private limited company (OÜ). It's
the headliner of the spec-first × MCP demo: one markdown spec produces the
BPMN, React forms, DMN, this manifest, and this training markdown — and
Claude Desktop can drive the entire flow without the applicant opening a
portal.

## What to ask the user for

Call start_process with **no variables**: the case starts empty and its
first task, "Submit OÜ founding details" (form `business-details`), collects
the application. Ask the user for these, then send them with complete_task
on that task (name and email are added automatically — see the note below):

- **companyName** — the trade name. Must end in "OÜ" (limited liability).
  If the user gives "Acme" without the suffix, ask whether to append it
  before calling complete_task — the form rejects names without it and a
  schema error is more annoying than one clarifying question.
- **boardMembers** — list of board members, each with first name, last
  name, and 11-digit Estonian personal code (isikukood). Minimum one.
- **shareCapital** — share capital in EUR. Must be at least 2500 (historical
  Estonian Commercial Code minimum). Below that, ask whether the user
  meant a different company form (sole proprietorship, MTÜ non-profit).
- **applicantAge** — the applicant's age in years. Ask for it: the
  application is kept in the case record, not in the process history, so
  query_user_history does not find earlier cases' ages, company names or
  board members.

The applicant's **first name, last name, and email are filled automatically
from their signed-in account** — do NOT ask for them or send them. The engine
writes them into the case record at process start; a value that differs is
refused with an HTTP 400.

Do NOT include `initiator` in your start_process call. The engine sets it
from the authenticated Keycloak user automatically.

## MCP-path scope (what chat can and cannot do)

The chat path registers a **sole-founder OÜ only**, and two web-portal
capabilities are deliberately not reachable over MCP. Tell the user up front
when their request needs one of these — don't let them discover it after
starting the process:

- **Co-founder e-signatures** — the multi-founder flow keys off the
  application's `additionalFounders` and drives per-founder signing via public
  tracking links the engine emails out. MCP is not offered `additionalFounders`
  and has no tool to correlate the signature receive task, so every
  chat-started registration is a single-founder OÜ.
- **Articles of Association upload** — the AoA document upload has no field in
  the MCP manifest, so no AoA is attached on the chat path.

One more thing to set expectations on: because the applicant's email is now
always known (filled from their account), an approved registration generates a
state-fee invoice + approval email and then waits at a payment step
(the pay link in the approval email). There is no MCP payment tool, so over chat the
case completes up to that payment step and the user pays on the web. Everything
before payment — sole-founder registration, auto-approval, civil-servant
review, the send-back loop — works end-to-end over chat.

## Auto-approval rule

**Demo mode is on: every registration goes to civil-servant review.** The
first rule of the business-auto-approval DMN matches every case, so
autoDecision is always "review". Tell the user their application will be
reviewed by a civil servant; never promise auto-approval.

The underlying policy (inactive while demo mode is on) evaluates facts the
engine reads from the case record after the form, `applicantAdult` (age at
least 18), `shareCapital` and `applicantResidency` (`citizen` when none was
given), with FIRST hit policy:

- `shareCapital < 2500` → autoDecision = "review" (manual review)
- not an adult → autoDecision = "review"
- `applicantResidency = "foreign"` → autoDecision = "review"
- adult citizen or e-resident with `shareCapital >= 2500` → autoDecision = "approve"
- anything else → autoDecision = "review"

Auto-approved cases skip the civil-servant queue and end immediately with
an approval email. Reviewed cases route to a civil servant who can accept
or send back with a reason.

Outside demo mode you could predict the outcome from the business-details
values alone (no service-task lookup like vehicleRegistration's price).

## After start_process

The engine records the applicant's name and email and creates the "Submit
OÜ founding details" user task assigned to the applicant; start_process
answers with that task. Nothing is pre-filled from start_process.

Call complete_task on it with companyName, boardMembers, shareCapital,
applicantAge and an empty sendBackReason; name and email are already in the
case record and must not be sent. The backend stores the application in the
case record and completes the task. The engine then reads the facts, runs
the DMN, and either auto-approves (approval email sent) or routes to
civil-servant review.

If the case is sent back with a reason, the applicant returns to the same
business-details task with `sendBackReason` set. The MCP agent should:

1. Detect via query_user_history('sendBackReason') that a previous attempt
   was sent back.
2. Surface the reason to the user.
3. Offer to correct the previous submission rather than starting from
   scratch.

## Status interpretation

Use list_my_processes to check status. Map the engine state to user-facing
language:

- Process instance `running`, "Submit OÜ founding details" task open →
  applicant hasn't confirmed yet (or sent back and awaiting correction).
- Process instance `running`, no user tasks open →
  in transit through the DMN or a service task. Retry in a few seconds.
- Process instance `running`, "Business Register review" task open →
  with civil servant. Typical 1-2 business days in production; in this
  POC the reviewer (Homer) usually acts immediately.
- Process instance `completed` → either auto-approved or accepted by
  civil servant. To tell which path it took, call
  query_user_history('decision'): a value whose `sourceProcessInstanceId`
  is this case means the civil servant accepted it; none means the
  auto-approval rule approved it. The auto-approval result itself is not
  readable. An applicant with an email address also gets an email when
  the certificate is ready; it is downloaded from the My files page of the
  web portal, after signing in.

## Common applicant questions

- **"Can I register multiple OÜs at once?"** — No, one process per OÜ.
  The engine does not deduplicate; the applicant may legitimately register
  several companies in sequence.
- **"What if I don't have a personal code for one of the board members?"**
  — A real registration requires it (Estonian state ID). For non-residents
  there's a separate process (e-Residency or alien personal code) that
  the POC doesn't cover; ask the user to obtain one first.
- **"Can I change the share capital after registration?"** — Not via
  this service. Production would expose a separate `capitalChange` service.
- **"My case was sent back, can I see the reason?"** — Yes, call
  query_user_history('sendBackReason') for the user's running instance —
  the reviewer's reason is stored as a process variable and survives
  history queries.
