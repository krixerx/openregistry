# Spec Delta

## Purpose

Lets an applicant open the state fee invoice from the email, also when they have no account in the portal, without sending the document itself by email.

## ADDED Requirements

### Requirement: The invoice email links to the invoice
The email about the state fee SHALL contain a link to the invoice and SHALL NOT carry it as an attachment. The payment link SHALL stay in the email.

#### Scenario: An approved application
- **WHEN** an application is approved and its state fee is due
- **THEN** the applicant's email has a link to the invoice and one to the payment, and no attachment

### Requirement: The link works without sign-in
The link SHALL open a page that names the service, the file and its date, and lets the reader download the invoice without signing in. Opening the page SHALL NOT start the download.

#### Scenario: An applicant without an account
- **WHEN** a person whose case a civil servant started opens the link
- **THEN** they can download the invoice

#### Scenario: After paying
- **WHEN** the applicant opens the link after the fee is paid or the case has ended
- **THEN** they can still download the invoice

### Requirement: The link gives only this invoice, for a limited time
The link SHALL work for 30 days and SHALL open no other document or action. An expired, unknown, changed or other kind of link SHALL get the same answer.

#### Scenario: After 30 days
- **WHEN** someone opens the link on day 31
- **THEN** the page says that the link is not valid, as it does for an unknown one

#### Scenario: A payment link used for the invoice
- **WHEN** someone puts the token of a payment or co-signing link into the invoice address
- **THEN** the answer is the same as for an unknown link

#### Scenario: Trying many links
- **WHEN** one address sends many requests in a short time
- **THEN** it is rate-limited like other public addresses
