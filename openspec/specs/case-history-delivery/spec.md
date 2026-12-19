# case-history-delivery Specification

## Purpose

Carries every change to a case and its human tasks from the engine to the backend's case history, reliably and in order, so the backend's record is complete before the engine removes its own history.

## Requirements

### Requirement: What the engine reports

The engine SHALL report, for every case of every service: case started; user task created, assigned, completed and cancelled; receive task entered and left; an allowed case data value changed; case ended (reaching an end event, or cancelled, which includes a deletion). Events of a called sub-process SHALL be reported under the top-level case. It SHALL report these for every path that causes them, including deletions that skip custom listeners and changes made in Cockpit.

#### Scenario: A deletion that skips listeners
- **WHEN** a running case is deleted with listeners skipped
- **THEN** the backend receives an event that ends the case and cancels its open step

#### Scenario: A reassignment in Cockpit
- **WHEN** an administrator reassigns an open task in Cockpit
- **THEN** the backend's step shows the new assignee

### Requirement: Events are self-contained

Each event SHALL carry everything the backend needs to apply it: case id, event id, a sequence number per case, the time it happened, its kind and its own facts (service key, definition, starter, task key, task name, form ref, assignee, outcome, data values). The backend SHALL NOT call the engine to complete an event.

#### Scenario: The engine forgot the case
- **WHEN** the backend applies a task-completed event for a case the engine has already cleaned up
- **THEN** the step is recorded in full without any engine call

### Requirement: Recording an event commits with the engine

An event SHALL be recorded in the engine's database in the same transaction as the change it reports. If that transaction rolls back, no event SHALL remain; if it commits, the event SHALL be delivered eventually.

#### Scenario: A task completion fails
- **WHEN** completing a task fails in a later step of the same transaction and rolls back
- **THEN** no task-completed event is recorded and the backend's step stays open

#### Scenario: The engine restarts with events pending
- **WHEN** the engine stops after committing events that were not yet delivered, and starts again
- **THEN** those events are delivered after the restart

### Requirement: Delivery is ordered and at least once

The engine SHALL deliver a case's events to the backend in sequence order, and SHALL retry with back-off while the backend is unreachable or answers with an error, without blocking or failing the process. An event SHALL be removed from the engine only after the backend confirmed it. Events of different cases MAY overtake each other.

#### Scenario: The backend is down for an hour
- **WHEN** the backend is unreachable for an hour while cases keep running
- **THEN** cases run on normally, and when the backend is back every event arrives in order per case

#### Scenario: The backend is down longer than the engine keeps history
- **WHEN** the backend is unreachable for two days and a case ended during that time
- **THEN** the case's events are still delivered when it returns, and its record is complete

### Requirement: The backend applies events idempotently

The backend SHALL apply each event at most once per case and sequence number, and SHALL answer a duplicate as accepted without changing the record. It SHALL refuse an event that skips a sequence number, so the engine resends from the gap. A refused or failed ingest SHALL answer with an error status, never as success.

#### Scenario: A duplicate after a timeout
- **WHEN** the backend applied an event but the engine timed out and sends it again
- **THEN** the backend answers accepted and the record is unchanged

#### Scenario: The backend cannot store an event
- **WHEN** the backend's database fails while storing an event
- **THEN** the backend answers with an error status and the engine keeps the event for a later retry

### Requirement: Ingest is internal

The ingest endpoint SHALL be under `/api/internal/` and SHALL require the internal token. The ingress SHALL NOT route it.

#### Scenario: A call without the token
- **WHEN** a caller posts an event without `X-Internal-Token`, or with a wrong one
- **THEN** the backend refuses it with 401 and stores nothing

#### Scenario: A browser tries the ingress
- **WHEN** a browser posts to `/api/internal/case-history/events` through the ingress
- **THEN** the ingress does not forward it

### Requirement: Only allowed data leaves the engine

A data-changed event SHALL carry only variables that the case history may hold (see the case history's final data rule). Other variable changes SHALL produce no event and SHALL NOT be written to the outbox.

#### Scenario: A system variable changes
- **WHEN** the process writes a consent token variable
- **THEN** no event carries it, and the engine's outbox never holds its value
