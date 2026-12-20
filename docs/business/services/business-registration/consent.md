# Co-signing: `founder`

Every co-founder the applicant lists must sign the Articles of Association
through a link in their email before the case goes to the Business Register.
The page is the SPA's one consent page, `/consent/founder/{token}`, worded by the pack's `consent:founder.*` texts; its API is the backend's
generic co-signing endpoint `/api/public/consent/founder/{token}`.

**Purpose:** `founder` (the capability token's purpose and the URL segment)
**Process:** `businessRegistration`
**Record:** `business-applications`
**Applicant name fields:** `applicantFirstName`, `applicantLastName`

## Variables

Engine variables. The parties list holds only party ids; each party's name
comes from the case record's `additionalFounders`, matched by `partyId`.

| Role | Variable |
|---|---|
| parties | `additionalFounders` |
| confirmations | `founderSignatures` |
| rejected | `rejectedByFounder` |
| sent | `sentToRegister` |

## Messages

| Role | BPMN message |
|---|---|
| signature | `FounderSignature` |
| send | `SubmitToRegister` |

## Wording

When a co-founder rejects, the case goes back to the applicant with
`sendBackReason` set to the party and rejection texts and the co-founder's
own reason, `Co-founder rejected the registration: <reason>`. The
co-founder's name stays in the case record: no name reaches an engine
variable.

| Key | Text |
|---|---|
| party | Co-founder |
| rejection | rejected the registration |
| unknownLink | This signing link is unknown or has expired. |
| alreadyRejected | Another co-founder has already rejected this registration. |
| alreadySent | This case has already been submitted to the Business Register. |
| alreadySigned | You have already signed this registration. |
| notWaiting | This case is no longer waiting for co-founder signatures. |
| rejectedBack | This case was rejected by a co-founder and is back with the applicant. |
| notReady | Not all co-founders have signed yet. |
| notWaitingForSend | This case is not waiting on a submit-to-register signal. |

## Shown to the co-founder

What the co-founder is signing, and nothing more, read from the case
record. Board members appear by name only: their personal codes stay off
this unauthenticated page.

| Detail | Field | Type |
|---|---|---|
| `companyName` | `companyName` | string |
| `shareCapital` | `shareCapital` | number |
| `boardMembers` | `boardMembers` | names |

| Document | Id variable | Category |
|---|---|---|
| `articles` | `aoaDocumentAttachmentId` | `founder-articles-of-association` |
