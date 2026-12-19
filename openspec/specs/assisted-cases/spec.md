# assisted-cases Specification

## Purpose

Lets a civil servant start a service for a person from the back-office and work it with them, while the person, identified by personal code, stays the owner of the case and keeps every right they have on a case they started themselves.

## Requirements

### Requirement: Only civil servants start a case for someone else

Starting a case for a person SHALL be open only to signed-in members of `civil-servant`. Any other caller SHALL be refused and no case SHALL start.

#### Scenario: An applicant tries the back-office start
- **WHEN** `bart` calls the back-office start for any person
- **THEN** the call is refused as forbidden and no case is started

### Requirement: Contacts required before the start

A case SHALL be started for a person only with a service an applicant could start themselves, a person found in the registry, and a primary email and a primary mobile or phone on that person. When one is missing, the start SHALL be refused and the back-office SHALL lead the civil servant to add it to the person first.

#### Scenario: No phone on the person
- **WHEN** `homer` starts a vehicle registration for a person with an email but no phone
- **THEN** the start is refused naming the missing phone, and no case exists

#### Scenario: All contacts present
- **WHEN** `homer` starts a vehicle registration for Bart, whose record has a primary email and mobile
- **THEN** a case of that service starts and `homer` lands on its first form

### Requirement: The case keeps the contacts as they were at start

An assisted case SHALL keep a copy of the person's name and contacts taken at start. Its forms, notifications and back-office view SHALL use that copy, and a later change in the registry SHALL NOT change a running case.

#### Scenario: The phone changes after the start
- **WHEN** `homer` starts a case for Bart and then corrects Bart's mobile in the registry
- **THEN** the case still shows the mobile from the start, and a case started afterwards shows the new one

#### Scenario: Identity fields name the person
- **WHEN** `homer` starts a vehicle registration for Bart and opens its first form
- **THEN** the form's name and email fields show Bart's from the registry, not Homer's

### Requirement: The person owns an assisted case

An assisted case SHALL belong to the person it was started for. When an account carries that person's verified personal code, the case SHALL be in that account's case list with its progress, documents, forms and payment, exactly as if the account had started it. The operator who started it SHALL be recorded and SHALL NOT become its owner.

#### Scenario: The person has an account
- **WHEN** `bart`'s account carries his verified personal code, Bart has signed in with it, and `homer` starts a case for Bart
- **THEN** the case is in Bart's "My cases" and not in Homer's

#### Scenario: The operator is recorded
- **WHEN** a civil servant reads the case `homer` started for Bart
- **THEN** the case shows Bart as the applicant and `homer` as the operator who started it

### Requirement: A person without an account gets their cases on first sign-in

A case started for a person no account is linked to SHALL be worked in the back-office only. When an account carrying that person's verified personal code signs in, every case of that person SHALL become the account's as if it had been started by it, including open applicant forms.

#### Scenario: The person registers later
- **WHEN** `homer` starts a case for a person with no account, and later an account is given that person's personal code and signs in
- **THEN** the case is in that account's "My cases" and its open applicant form is in the account's tasks

#### Scenario: A person without an account pays the fee
- **WHEN** a case started for a person with no account is approved
- **THEN** the approval email with the pay link goes to the email copied at start, and the person can pay without signing in

#### Scenario: No account, nobody else sees it
- **WHEN** a case was started for a person with no account
- **THEN** no applicant account lists the case or can open its forms

### Requirement: Operator and applicant may fill in the applicant forms of an assisted case

In an assisted case, every applicant form, the first one and every form sent back for corrections, SHALL be open to the person's account, if any, and to every member of `civil-servant`, and SHALL be completed by whoever submits first. Fields fixed from the person's record SHALL keep the values copied at start, whoever submits. The case SHALL record who submitted each form.

#### Scenario: The operator fills in the first form
- **WHEN** `homer` submits the first form of the case he started for Bart
- **THEN** the form is completed, the case moves on, and the step records `homer` as the one who submitted it

#### Scenario: The applicant fills in a correction
- **WHEN** an assisted case is sent back for corrections and Bart submits the correction in the citizen portal
- **THEN** the correction is completed and the form is no longer open in the back-office

#### Scenario: A forged identity field
- **WHEN** `homer` submits an applicant form of an assisted case with the person's name changed
- **THEN** the submission is refused and the name stays the one copied at start

### Requirement: Civil servants never fill in a self-started case

A civil servant SHALL NOT be able to claim or complete an applicant form in a case the applicant started themselves, whether through the back-office, the engine API or the agent interface.

#### Scenario: Completing Bart's own form through the API
- **WHEN** Bart started a case himself and `homer` calls the engine to complete its first form
- **THEN** the call is refused and the form stays open for Bart only

### Requirement: Assisted cases waiting for the person are visible in the back-office

The back-office worklist SHALL mark assisted cases and SHALL list an assisted case sent back for corrections as waiting for corrections, with the person's name and every contact copied at start, so the operator can contact the person or a secondary contact, or fill in the correction.

#### Scenario: A correction is due
- **WHEN** an assisted case for Bart is sent back for corrections
- **THEN** the worklist shows it as waiting for corrections, marked as assisted, with Bart's name, email, mobile and secondary contacts, and `homer` can open the correction form

#### Scenario: A self-started case in corrections
- **WHEN** a case Bart started himself is sent back for corrections
- **THEN** the worklist shows it as waiting for corrections without an assisted mark, without contacts and without a form a civil servant can open
