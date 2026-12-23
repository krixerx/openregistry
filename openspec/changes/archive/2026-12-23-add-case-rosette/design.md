# Design

## Context

My cases reads `GET /api/cases`, whose `CaseSummary` holds only the open step. The case page reads the full history. The steps to come are found by `nextSteps` in `frontend/src/api/bpmn.ts`, which follows one likely path through the model and says itself that it is not a guarantee. A pack may change the primary colour, and the portal runs in Arabic.

## Goals / Non-Goals

**Goals:** a mark that is unique per case, honest about progress, cheap to draw and independent of direction.

**Non-Goals:** a security feature, a replacement for the stepper, any output outside the applicant SPA.

## Decisions

**D1. Four fixed rings, not one per future step.** The portal can only guess the remaining steps, and a send-back or a co-owner changes them. Every rosette therefore has the same four rings, whatever the service, so pale rings say nothing about how many steps remain. Alternative rejected: using `nextSteps`, which also needs the service model for every row of the list.

**D1a. The whole pattern shows from the start.** The first build drew only the rings of finished steps, thin and at 48 to 88 px. On real data it went unnoticed: drafts had no pattern and cases under review had one thin ring. Now the unfinished rings are pale instead of absent, and the service's icon has its own free centre.

**D1b. Approval completes the pattern.** Real vehicle cases are approved after three steps, so counting alone would leave them unfinished forever. An approved case has every ring strong on a solid disc; a case that ended otherwise keeps its pale rings.

**D1c. Services have rosettes too.** A service has no steps, so its rosette is whole, shaped by the service key, and shown as a cropped white pattern on a colour band instead of a disc, which keeps it apart from a sealed case.

**D2. The backend counts.** `CaseHistoryReader` computes `stepsDone` from the stored steps for both views, so the list and the case page cannot disagree. `toPage` currently loads only open steps; it loads all steps of the page's cases in one query and takes the open step from the same result. Alternative rejected: fetching each case's history from the list, one request per case.

**D3. Going back removes rings.** After a send-back, signatures and review happen again. Counting only tasks that first appeared before the open one handles this without naming a service or a task.

**D4. A plain SVG component.** `Rosette` takes `seed`, `category`, `done`, `sealed` and `detail`; the size is CSS, so phones can differ. A 32-bit FNV-1a hash of the seed picks the lobes and pinches per ring, except in the first ring, whose polynomial hash guarantees that neighbouring case numbers differ. Lines use the service's category colour, which brands do not override, so a rebrand changes buttons and banner but not rosettes. The figure needs no mirroring. List rows use fewer strands and points (`coarse`). The hash is for appearance only, and two cases may on rare occasions look alike.

**D5. Same meaning of "approved" everywhere.** My cases already decides this from the status and the end event. The rule moves to one shared function that the case page uses too.

**D6. No animation.** The last restyle removed entrance animations, and the rosette does not bring them back.

## Risks / Trade-offs

- [People read it as proof of authenticity] → No text says so, and it stays off PDFs and emails until that is decided separately.
- [Losing category icons makes services harder to tell apart in My cases] → The icon stays in the centre, the rosette has the category's colour, and the service name stays the title of each row.
- [A long list draws many paths] → Small rosettes use few strands and points. Check a list of 200 cases, the server's largest page.
- [Loading all steps for a page costs more than open ones] → One query on the same key; reviewers' lists use it too, so check it with a full page.
