# Tasks

## 1. Backend

- [x] 1.1 Add `stepsDone` to `CaseSummary` and `CaseHistoryView`, computed in `CaseHistoryReader` from one query for the page's steps
- [x] 1.2 Cover the four scenarios of "Number of steps done" in `CaseHistoryReaderTest`, plus a rejected co-owner signature that returns the case to submission
- [x] 1.3 Run `mvn -B -f backend/pom.xml verify`

## 2. Rosette

- [x] 2.1 Write `CaseRosette` with tests: stable shape per seed, different shapes for consecutive case numbers, ring cap, sealed and dotted edge, `aria-hidden`
- [x] 2.2 Add `stepsDone` to `caseHistoryApi.ts` and move the approved rule to a shared function

## 3. Pages

- [x] 3.1 Replace the category icon on My cases cards and rows, with the styles in `cases.css`
- [x] 3.2 Add the rosette to the `CaseDetailLayout` header from both case pages
- [x] 3.3 Look at both pages with 0 to 5 rings, sealed and unsealed, in English and right to left, at phone width and with another brand colour
- [x] 3.4 Check My cases with 200 cases
- [x] 3.5 Run the frontend quality gate from `CLAUDE.md`

## 4. Docs

- [x] 4.1 Describe the rosette and its rules in `docs/frontend.md` (`docs/api.md` does not list summary fields)

## 5. Bolder version, after the first one went unnoticed on real data

- [x] 5.1 Draw all four rings always, strong per step done, and seal approved cases as a solid disc, with tests
- [x] 5.2 Enlarge the rosette on My cases and make it the backdrop of the case header
- [x] 5.3 Turn the Services list into cards with a rosette per service
- [x] 5.4 Look at all three pages in the running stack with real cases, at desktop and phone width, and right to left
- [x] 5.5 Check My cases with 200 cases, and run the frontend quality gate
- [x] 5.6 Update `docs/frontend.md`
