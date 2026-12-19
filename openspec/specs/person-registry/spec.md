# person-registry Specification

## Purpose

Keeps the record of each person the platform serves (their personal code, name and contacts) apart from login accounts, in a registry whose data model each deployment can adapt and which can be replaced by a national population registry without changing the platform.

## Requirements

### Requirement: A person record

The registry SHALL hold at most one person per personal code, a code of exactly 11 letters or digits, with given name, family name and a list of contacts. A contact SHALL have a kind (`mobile`, `phone`, `email`), a value, a relation (`self`, `relative`, `representative`, `other`), a name when the relation is not `self`, and a primary flag; at most one contact per kind SHALL be primary.

#### Scenario: A second person with the same code
- **WHEN** a person with personal code `39001010001` exists and a civil servant creates another person with that code
- **THEN** the creation is refused as a duplicate and the existing person is unchanged

#### Scenario: A malformed personal code
- **WHEN** a civil servant searches for or creates a person with a code of 10 characters, 12 characters or one containing a symbol
- **THEN** the request is refused with an error on the personal code field and the registry is not queried or changed

#### Scenario: Secondary contacts
- **WHEN** a civil servant adds a home phone and a representative's mobile with the representative's name to Bart's record
- **THEN** Bart's record lists his own primary mobile and email, the home phone, and the representative's mobile with the name

### Requirement: Civil servants find, create and correct persons

A signed-in member of `civil-servant` SHALL be able to find a person by personal code, create a person that does not exist, and add, change or remove contacts and correct names. No other user SHALL read or change the registry, and a caller who may not SHALL NOT learn whether a person exists.

#### Scenario: Find an existing person
- **WHEN** `homer` searches for Bart's personal code
- **THEN** the back-office shows Bart's name and all his contacts

#### Scenario: Create a missing person
- **WHEN** `homer` searches for a code with no person and then creates the person with a name, an email and a mobile
- **THEN** the person exists and the next search finds them

#### Scenario: An applicant tries the registry
- **WHEN** `bart` calls the back-office person search or update with any personal code
- **THEN** the call is refused as forbidden

### Requirement: Every change is recorded

Every creation and change of a person or contact SHALL be recorded with the time, the civil servant who made it, and the values before and after. The record SHALL be kept when the contact is removed.

#### Scenario: A corrected phone number
- **WHEN** `homer` changes Bart's mobile number
- **THEN** the registry's change log holds the old and new number, `homer` and the time of the change

### Requirement: The platform reaches the registry only through its integration

The backend SHALL reach the person registry only through the Patchbay person integration, using a neutral person model, and the engine SHALL NOT call it. Replacing the integration with one that calls another registry SHALL NOT require a change to the code of the engine, the backend or the SPA. A deployment whose registry accepts no writes SHALL say so in the backend's configuration, and a create or an edit SHALL then be reported to the civil servant as a refused change.

#### Scenario: The registry is replaced
- **WHEN** a deployment imports a person integration package that reads a national registry instead of the platform's registry
- **THEN** the back-office finds persons from the national registry with the same screens and the same calls

#### Scenario: The registry refuses a write
- **WHEN** the deployment's configuration says its registry accepts no writes and a civil servant saves a change to a person
- **THEN** the back-office shows the change as refused, the person is unchanged and the registry is not called

### Requirement: The registry is never public

The person registry SHALL have no route through the ingress and SHALL accept no request without a valid token. Only the Patchbay integration on an internal network, and an administrator through an SSH tunnel to a loopback-only port, SHALL reach it. Personal codes SHALL NOT appear in the logs of the backend or the SPA.

#### Scenario: Called through the public address
- **WHEN** anyone requests any registry path through the public hostname
- **THEN** no request reaches the registry

#### Scenario: Called without a token
- **WHEN** a container on the registry's internal network calls the registry API without a token
- **THEN** the call is refused and returns no person data
