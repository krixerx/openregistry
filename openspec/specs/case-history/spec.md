# case-history Specification

## Purpose

Keeps a lasting, summarized record of every case in the backend, independent of the engine's short-lived history, so applicants, civil servants, statistics and agents can see a case and how it went long after the engine has forgotten it.

## Requirements

### Requirement: One case history record per case

The backend SHALL keep one case history record per top-level process instance, with the steps and data of its called sub-processes folded in. It holds: the case id (process instance id), the case number when the case has one, the service key, the process definition it ran on, the username that started it, the case language, start time, end time, case status, end outcome, the final case data and its last change time. Its shape SHALL NOT depend on any service.

#### Scenario: A case starts
- **WHEN** `bart` starts a vehicle registration
- **THEN** the backend holds a record with service `vehicleRegistration` (the process definition key), starter `bart`, the start time, status `running` and no end time

#### Scenario: Two services share the model
- **WHEN** a business registration and a vehicle registration have both ended
- **THEN** both are held in the same record shape, with nothing service-specific outside the final case data

### Requirement: Case status

A case history record's status SHALL be one of `running`, `completed` or `cancelled`. `completed` SHALL mean the process reached an end event; `cancelled` SHALL mean it was ended without reaching one (an administrator cancelled it, or a deletion that keeps the case). The outcome SHALL name the end event the case reached, when it reached one.

#### Scenario: A case is approved
- **WHEN** a vehicle registration reaches its "registered" end event
- **THEN** its record has status `completed`, the end time, and the outcome naming that end event

#### Scenario: An administrator cancels a running case
- **WHEN** an administrator deletes a running case in Cockpit
- **THEN** its record has status `cancelled` and the end time, and keeps its steps and data

### Requirement: Human steps of a case

A case history record SHALL hold an ordered list of steps: one per user task instance and per receive task instance (a wait for a person to act outside a form: payment, co-signing), and no step for service tasks, gateways, script tasks or events. A step SHALL hold its task key, display name, form ref, status (`open`, `completed`, `cancelled`), assignee, candidate group, created, assigned and ended times, and an outcome where the task decides one.

#### Scenario: A review sends the case back
- **WHEN** `homer` completes the review task with the decision `sendback` and a send-back reason
- **THEN** the case's review step has status `completed`, assignee `homer`, its created and ended times, and outcome `sendback`

#### Scenario: A task is repeated
- **WHEN** an applicant corrects a sent-back case and the review task is created again
- **THEN** the record holds two review steps in order, the first completed and the second open

#### Scenario: Service tasks are left out
- **WHEN** a case sends an email and renders a PDF between two user tasks
- **THEN** the record's steps hold only the two user tasks

#### Scenario: The case waits for payment
- **WHEN** a case reaches the state fee payment wait state
- **THEN** the record holds an open payment step until the payment arrives, then a completed one

### Requirement: Final case data

A case history record SHALL hold the case's data as one JSON object, holding the latest value of each variable the service's variable policy lets a form write, plus the system-owned case facts the views need (decision, send-back reason, case number, payment received). It SHALL NOT hold any other variable, in particular no capability link, token, secret or consent token.

#### Scenario: The applicant corrects a field
- **WHEN** an applicant submits `plateNumber` `ABC123` and later corrects it to `ABC124`
- **THEN** the record's case data holds `plateNumber` `ABC124` only

#### Scenario: A capability link variable is set
- **WHEN** the process sets a variable holding a co-signer's capability link
- **THEN** the record's case data does not contain it, and no backend table holds its value

#### Scenario: A document is uploaded
- **WHEN** a form writes a document reference variable
- **THEN** the case data holds the reference, not the document's content

### Requirement: Reading a case's history

The backend SHALL serve a case's history record, with its steps and case data, under a JWT path, to its starter and to holders of the `civil-servant` or `openregistry-admin` realm role. Any other caller, and any unknown case id, SHALL get 404 with the same body.

#### Scenario: The applicant reads an ended case
- **WHEN** `bart` asks for the history of their case that ended 40 days ago
- **THEN** they get the record, its steps and its case data

#### Scenario: Another applicant asks
- **WHEN** another applicant asks for the history of `bart`'s case
- **THEN** the answer is 404, identical to the answer for an id that does not exist

#### Scenario: A civil servant reads a case
- **WHEN** `homer` asks for the history of any case
- **THEN** they get the record

### Requirement: Listing my cases

The backend SHALL list the cases the caller started, running and ended, newest first, paged, with each case's service, status, outcome, start and end time, the open step if any and the send-back reason if the case is waiting for correction. The caller's username SHALL be part of the query, not a filter on its result.

#### Scenario: An applicant lists their cases
- **WHEN** `bart` has three running and two ended cases and lists their cases
- **THEN** they get all five, newest first, and none started by anyone else

#### Scenario: A civil servant lists their own cases
- **WHEN** `homer` lists their cases
- **THEN** they get only the cases `homer` started, not every case

### Requirement: Listing all cases for reviewers

The backend SHALL list every case, running and ended, newest first, paged and filterable by service and status, to holders of the `civil-servant` or `openregistry-admin` realm role, with each case's service, case number, applicant name from the case data, status, outcome, open step and send-back reason. Any other caller SHALL get 403.

#### Scenario: A civil servant opens the worklist
- **WHEN** `homer` opens the worklist and 30 cases exist, 10 of them ended a week ago
- **THEN** the list holds all 30 with their applicant names and open steps

#### Scenario: An applicant asks for every case
- **WHEN** `bart` asks for the reviewers' case list
- **THEN** the answer is 403

### Requirement: Drafts come from the case history

A case SHALL count as a draft while it is running and none of its user steps is completed. The applicant's draft list and the draft delete check SHALL use the case history record.

#### Scenario: A started but unsubmitted case
- **WHEN** `bart` started a case and has not submitted its first form
- **THEN** it is in their drafts, and they may delete it

#### Scenario: A submitted case
- **WHEN** `bart`'s case has one completed user step
- **THEN** it is not a draft, and deleting it as a draft is refused

### Requirement: Case access follows the case history

Every backend check of whether a caller may access a case, started it, or acted on it (documents and staged uploads, payment link, last form, case search), SHALL use the case history record, so it gives the same answer one day or one year after the case ended. While a just-started case's record has not arrived yet, the check SHALL fall back to the engine's running instance and its `initiator` variable, and SHALL NOT read engine history.

#### Scenario: Documents of an old case
- **WHEN** `bart` downloads a certificate of their case that ended 60 days ago
- **THEN** the backend allows it, although the engine no longer knows the case

#### Scenario: A case started a moment ago
- **WHEN** `bart` uploads a document to a case started less than a second ago, before its first event reached the backend
- **THEN** the check uses the engine's running instance and its initiator, and allows it

### Requirement: The views read the backend

The SPA's case list, reviewers' worklist, case history page, case timeline, My files, last-form view and case count, the mobile app's case list, and the MCP tool that collects a user's earlier answers SHALL read cases from the backend, and SHALL NOT call `/engine-rest/history/*`. The timeline SHALL show the human steps and wait states from the record, with no list of every engine activity.

#### Scenario: The timeline of an ended case
- **WHEN** `bart` opens a case that ended three days ago
- **THEN** the timeline shows its steps with their dates, statuses and review outcomes, and the page loads without any engine history call

#### Scenario: Paying from the timeline
- **WHEN** a running case's open step is the payment wait state and its starter opens it
- **THEN** the timeline shows the pay call to action

#### Scenario: The last form of an ended case
- **WHEN** `bart` opens the read-only view of what they last submitted on a case that ended 10 days ago
- **THEN** the form of the last completed step is drawn read-only with the record's case data

### Requirement: Statistics from the case history

The statistics endpoint SHALL compute every indicator about started, completed, cancelled cases, outcomes and back-office task times from the case history records, so periods older than a day are complete. Open failures SHALL come from the engine's runtime incidents. The task filter SHALL offer the human steps (user and receive tasks) only.

#### Scenario: Statistics for the last 30 days
- **WHEN** a statistics viewer asks for the last 30 days and 200 cases ended in that period, 150 of them more than a day ago
- **THEN** the started, completed and approval figures count all 200 cases

### Requirement: A deleted draft leaves no history

When the backend deletes a draft case on the applicant's request, it SHALL remove that case's steps and data and keep only a marker, so the case appears in no list and no read, and an event for that case arriving afterwards SHALL NOT bring it back.

#### Scenario: A draft is discarded
- **WHEN** `bart` deletes a draft they never submitted
- **THEN** the case is gone from their list and its history answers 404

#### Scenario: A late event for a discarded draft
- **WHEN** the engine's `case-ended` event for that draft arrives after the delete
- **THEN** the case stays gone

### Requirement: Number of steps done
A case summary and a case's history SHALL carry the number of steps done. The number counts distinct tasks, so repeated or parallel steps of one task count once. A task counts when its latest step that was not cancelled is completed, none of its steps is open, and that step did not send the case back. While a step is open, only tasks that first appeared before the open step's task count.

#### Scenario: Waiting for payment
- **WHEN** the submission and the review are completed and the payment step is open
- **THEN** the number of steps done is 2

#### Scenario: Several co-owners
- **WHEN** one of two parallel co-owner signature steps is completed and the other is open
- **THEN** the signature does not count as done

#### Scenario: Sent back for corrections
- **WHEN** a reviewer sends the case back and the submission step opens again
- **THEN** the number of steps done is 0

#### Scenario: Between steps
- **WHEN** the submission is completed and no step is open
- **THEN** the number of steps done is 1
