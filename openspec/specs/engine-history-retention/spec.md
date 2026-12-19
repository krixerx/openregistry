# engine-history-retention Specification

## Purpose

Keeps the engine's own history small by removing an ended case's engine history one day after it ends, and makes sure nothing outside the engine depends on that history.

## Requirements

### Requirement: Engine history lives one day after a case ends

Every deployed process and decision of every service SHALL declare a history time to live of `P1D`. The `service-builder` default and the service specs SHALL say `P1D`, and the pack checks SHALL fail a service whose BPMN or DMN declares another value.

#### Scenario: A service is generated
- **WHEN** `service-builder` generates a service whose spec does not name a TTL
- **THEN** its BPMN process and every DMN decision declare `historyTimeToLive="P1D"`

#### Scenario: A service keeps the old TTL
- **WHEN** a service's BPMN declares `P30D`
- **THEN** the pack checks fail and name the file

### Requirement: History cleanup runs on its own

The engine SHALL run history cleanup automatically, with the removal-time strategy measured from the case's end, in a window that covers the whole day, so an ended case's engine history is removed within a few hours after its TTL passes. A running case's history SHALL NOT be removed.

#### Scenario: A case ended yesterday
- **WHEN** a case ended more than one day and the cleanup interval ago
- **THEN** the engine's history holds no process instance, task, activity, variable or decision rows for it

#### Scenario: A case running for a month
- **WHEN** a case started 30 days ago is still running
- **THEN** its engine history is intact

### Requirement: No reader uses engine history

No backend, SPA, mobile or MCP code SHALL call the engine's history API (`/history/*`) or read `ACT_HI_*` tables. Engine history MAY be read by Cockpit and by operators only. Running-case facts (tasks, incidents, variables) come from the engine's runtime API.

#### Scenario: The engine's history is wiped
- **WHEN** every row of the engine's history tables is deleted
- **THEN** case lists, case pages, timelines, last forms, document access, MCP profile and statistics for ended cases give the same answers as before
