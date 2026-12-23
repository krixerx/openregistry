# Proposal

## Why

The applicant portal has a distinct palette, but its layout is the standard list of cards with an icon tile, and nothing in it is recognisably ours. Two cases of the same service also look identical in the list. A fine line rosette, as on certificates and banknotes, fits what a registry does. Drawn from the case number, it gives every case its own mark, and it can show at a glance how far the case has come.

## What Changes

- Every case gets a **rosette** drawn from its case number: the same case always looks the same, and different cases look different.
- The whole pattern is visible from the start, pale. **A ring turns strong with each human step that is done**, and pale again when the case goes back to an earlier step. An approved case is **sealed**: the rosette becomes a solid disc with every ring strong.
- It is the main visual element of the applicant portal: large on My cases cards and rows, and the backdrop of the case page's header.
- On Services, each service becomes a card with its own rosette, drawn from the service key.
- The case list tells the portal how many steps of a case are done.
- The rosette is decoration: status and steps stay written out beside it, and nothing presents it as proof that a case or document is genuine.
- **Not in this change**: the rosette on PDF certificates, in emails, in the back office and in the mobile app; the number of steps still to come, which the portal can only guess; suggesting services from what the state knows about a person.

## Capabilities

### New Capabilities

- `case-rosette`: how the rosette of a case or service is derived, what its rings mean, where it appears, and its limits as decoration.

### Modified Capabilities

- `case-history`: a case summary and a case's history carry the number of steps done.

## Impact

- **backend/**: `CaseHistoryReader` and `CaseViews` add `stepsDone` to the case summary and the history. No migration, since the steps are already stored.
- **frontend/**: a `Rosette` component, `ServicesPage`, `MyProcessesPage`, `CaseDetailLayout`, and their styles. No new dependency.
- **docs/**: `frontend.md`, and `api.md` if it lists the summary's fields.
- The mobile app and MCP read the same endpoints; the added field does not change what they show.
