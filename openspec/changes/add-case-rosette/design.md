# Design

## Context

My cases reads `GET /api/cases`, whose `CaseSummary` holds only the open step. The case page reads the full history. The steps to come are found by `nextSteps` in `frontend/src/api/bpmn.ts`, which follows one likely path through the model and says itself that it is not a guarantee. A pack may change the primary colour, and the portal runs in Arabic.

## Goals / Non-Goals

**Goals:** a mark that is unique per case, honest about progress, cheap to draw and independent of brand and direction.

**Non-Goals:** a security feature, a replacement for the stepper, any output outside the applicant SPA.

## Decisions

**D1. No rings for future steps.** The first sketch drew a dotted ring per remaining step. The portal can only guess these, and a send-back or a co-owner changes them. The rosette therefore has fixed ring positions and one dotted outer edge that turns solid on approval. A fast case is sealed with few rings, which is true to what happened. Alternative rejected: using `nextSteps`, which also needs the service model for every row of the list.

**D1a. Rings grow inwards, around the service's icon.** Tried in the browser, rings growing from the centre left new cases with an empty circle and early ones with a dark dot, on the very cards that ask for attention. Starting at the edge gives a full-size wreath from the first step, and the free middle keeps the service recognisable until the third ring.

**D2. The backend counts.** `CaseHistoryReader` computes `stepsDone` from the stored steps for both views, so the list and the case page cannot disagree. `toPage` currently loads only open steps; it loads all steps of the page's cases in one query and takes the open step from the same result. Alternative rejected: fetching each case's history from the list, one request per case.

**D3. Going back removes rings.** After a send-back, signatures and review happen again. Counting only tasks that first appeared before the open one handles this without naming a service or a task.

**D4. A plain SVG component.** `CaseRosette` takes `seed`, `category`, `rings`, `sealed` and `size`. A 32-bit FNV-1a hash of the seed picks the lobes and pinches per ring, except in the first ring, whose polynomial hash guarantees that neighbouring case numbers differ; ring radii and strand count are fixed. Strokes use `var(--primary)`, so a rebrand carries over, and the figure needs no mirroring. Small sizes use fewer strands with thicker lines, so 36 px stays legible. The hash is for appearance only, and two cases may on rare occasions look alike.

**D5. Same meaning of "approved" everywhere.** My cases already decides this from the status and the end event. The rule moves to one shared function that the case page uses too.

**D6. No animation.** The last restyle removed entrance animations, and the rosette does not bring them back.

## Risks / Trade-offs

- [People read it as proof of authenticity] → No text says so, and it stays off PDFs and emails until that is decided separately.
- [Losing category icons makes services harder to tell apart in My cases] → The icon stays until the third ring, the service name stays the title of each row, and the category colour stays on the card's edge.
- [A long list draws many paths] → Small rosettes use few strands and points. Check a list of 200 cases, the server's largest page.
- [Loading all steps for a page costs more than open ones] → One query on the same key; reviewers' lists use it too, so check it with a full page.
