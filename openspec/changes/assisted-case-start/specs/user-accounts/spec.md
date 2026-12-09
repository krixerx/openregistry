# Spec Delta

## ADDED Requirements

### Requirement: An account can carry a verified personal code

An account SHALL be able to carry one personal code, set only by an administrator or by a trusted identity provider at sign-in. The account holder SHALL NOT set or change it, and self-registration SHALL NOT ask for it. The personal code SHALL reach the platform in the user's token. Seeded applicant accounts SHALL carry a personal code.

#### Scenario: The holder opens their account
- **WHEN** Bart opens his account page
- **THEN** he sees his personal code and cannot change it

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
