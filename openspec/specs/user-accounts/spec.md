# user-accounts Specification

## Purpose

Defines the accounts people use to sign in: that anyone can register one on the login page, and that an account, and the cases and files it owns, outlives every update, redeploy, restart and realm change of the deployment.

## Requirements

### Requirement: Self-registration from the login page
The login page SHALL offer a registration link. A visitor who registers with a new username, email and password SHALL be signed in as that user and SHALL be a member of the `applicant` group, with no email verification step.

#### Scenario: A new user registers and signs in
- **WHEN** a visitor opens the SPA, follows the registration link on the login page and submits a username, email and password that no account uses yet
- **THEN** the visitor lands in the SPA signed in as that username and can start an applicant service

#### Scenario: A registered user signs in again
- **WHEN** that user signs out and signs in with the same username and password
- **THEN** the sign-in succeeds and the SPA shows the cases the user started

#### Scenario: A taken username is refused
- **WHEN** a visitor registers with a username or email an existing account already uses
- **THEN** registration is refused with an error on the form and the existing account is unchanged

### Requirement: Accounts survive every update of the deployment
Every account, whether seeded or created at runtime, SHALL keep its id, username, credentials and group memberships across a stack restart, a redeploy with new images, a recreate of the identity provider's container and a change of the deployment's environment. An account SHALL be removed only by an administrator deleting it or by deleting the deployment's data volumes.

#### Scenario: Redeploy with new images
- **WHEN** a user registers, and the deployment is then updated to images of another commit, recreating every container
- **THEN** the user signs in with the same password and sees the same cases and documents as before

#### Scenario: Identity provider recreated
- **WHEN** a user registers and the identity provider's container is removed and created again
- **THEN** the user signs in with the same password and the account has the same id

#### Scenario: Changed environment
- **WHEN** a client secret or a public URL in the deployment's environment changes and the stack is brought up again
- **THEN** the new value is in effect and every existing account still signs in

### Requirement: Seeded users are only a starting point
The seeded users SHALL be created when the realm is created on an empty database and SHALL NOT be created, reset or changed by any later start, deploy or realm change. A seeded account changed at runtime (a new password, another group) SHALL keep that change. The one-time cut-over is the only exception.

#### Scenario: A seeded password changed at runtime
- **WHEN** an operator changes `homer`'s password and the deployment is redeployed
- **THEN** `homer` signs in with the new password only

#### Scenario: Seeded accounts at the one-time cut-over
- **WHEN** a deployment whose accounts were not yet in a persistent database is cut over
- **THEN** the seeded accounts are created anew from the users file, with new ids and the seeded passwords, and only the accounts created at runtime are carried over with their ids and passwords

### Requirement: A deploy never loses accounts silently
The deploy procedure SHALL back up the identity provider's database, together with the engine's and the backend's, before it changes anything, and SHALL fail when the realm holds fewer accounts after the deploy than before it.

#### Scenario: Account count drops
- **WHEN** a deploy ends with fewer accounts in the realm than it found when it started
- **THEN** the deploy fails naming the two counts and the path of the database backup it took

#### Scenario: Old container without a persistent database
- **WHEN** a deploy would replace an identity-provider container whose accounts are not yet in the persistent database
- **THEN** the deploy exports those accounts first and imports them, with their passwords, after the new container is up, or refuses to run when the export fails and starts the old container again

### Requirement: An account can carry a verified personal code

An account SHALL be able to carry one personal code, set only by an administrator or by a trusted identity provider at sign-in. The account holder SHALL NOT set or change it, and self-registration SHALL NOT ask for it. The personal code SHALL reach the platform in the user's token. Seeded applicant accounts SHALL carry a personal code.

#### Scenario: The holder cannot change the code
- **WHEN** Bart signs in with an account an administrator gave his personal code
- **THEN** his token carries the code, no page lets him change it, and the cases started for him at the desk reach his "My cases"

#### Scenario: Self-registration
- **WHEN** a visitor registers a new account
- **THEN** the form does not ask for a personal code and the account has none

#### Scenario: An administrator sets the code
- **WHEN** an administrator sets a personal code on an account and its holder signs in again
- **THEN** the platform knows the account as the person with that code

### Requirement: Platform ids cannot be taken as usernames

A username SHALL consist only of lower-case letters, digits, `.`, `_` and `-`, so no account can take an id the platform uses for a person without an account.

#### Scenario: A username with a colon
- **WHEN** a visitor registers with the username `person:1234`
- **THEN** registration is refused with an error on the username field
