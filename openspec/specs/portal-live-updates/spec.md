# portal-live-updates Specification

## Purpose

Lets an open page of the citizen portal learn at once that one of the applicant's cases has changed, without a refresh and without weakening the sign-in session.

## Requirements

### Requirement: A channel while signed in
While an applicant is signed in and using a portal page that is in view, the citizen portal SHALL hold a channel on which the backend reports changes to that applicant's cases. While the channel is open, a change SHALL reach the page within five seconds of being stored in the backend. The channel MAY lapse on a page nobody has touched, and SHALL return when the page is used again. A visitor who is not signed in, and the back office, SHALL have no channel.

#### Scenario: Certificate arrives on an open page
- **WHEN** `bart` has the portal open and their certificate is stored
- **THEN** the header's unread count goes up without a refresh

#### Scenario: An untouched page
- **WHEN** the channel of an untouched page has lapsed, a case changes, and the applicant then uses the page
- **THEN** the channel opens again and the page shows the current state

#### Scenario: Not signed in
- **WHEN** a request opens the channel without a valid access token
- **THEN** the backend refuses it with 401

#### Scenario: Back office
- **WHEN** a civil servant works in the back office
- **THEN** no channel is opened

### Requirement: The channel carries no content
The channel SHALL carry only the id of the case that changed, and only to that case's applicant. What happened SHALL be read through the REST endpoints, which check access on every request. The access token SHALL NOT appear in the channel's address.

#### Scenario: Someone else's case
- **WHEN** another applicant's case changes
- **THEN** nothing is sent on `bart`'s channel

#### Scenario: Reading the logs
- **WHEN** an administrator reads the ingress' access log
- **THEN** it holds no access token

### Requirement: Nothing is lost when the channel breaks
Each time the channel opens, the page SHALL read the current state over REST. After an interruption the portal SHALL try again with growing pauses. Without a channel the portal SHALL keep working: the count is read again whenever the applicant moves to another page.

#### Scenario: The backend restarts
- **WHEN** the backend restarts and a certificate is stored before the page has reconnected
- **THEN** the notification appears once the channel is open again

#### Scenario: The channel cannot be opened
- **WHEN** a network in between blocks the channel
- **THEN** the portal shows no error, and the count is right after the next page change

#### Scenario: Returning to the tab
- **WHEN** the applicant returns to a tab that was out of view while a case changed
- **THEN** the page shows the current state

### Requirement: The channel does not prolong the session
Holding or reopening the channel SHALL NOT keep an idle person signed in. The warning before the session ends SHALL appear as it would without the channel. After the applicant signs out, the page SHALL close the channel. The backend SHALL close every channel after 30 minutes at the latest.

#### Scenario: Idle applicant
- **WHEN** an applicant leaves a page in view, does nothing, and no case of theirs changes
- **THEN** the session warning appears and the session ends at the usual time

#### Scenario: A long visit
- **WHEN** an applicant has been using the portal for an hour
- **THEN** changes still reach the page without a refresh

### Requirement: Open pages update themselves
My cases, My files and the case page SHALL show a change to a case they display without a refresh. What is on the page SHALL stay visible while it updates, and focus and scroll position SHALL be kept. A form the applicant is filling in SHALL NOT be reloaded. No pop-up message SHALL appear.

#### Scenario: Watching the case being approved
- **WHEN** the applicant has the case page open after paying, and the case ends approved
- **THEN** the certificate appears among the documents and the rosette becomes sealed

#### Scenario: Filling in a form
- **WHEN** another case changes while the applicant is filling in a form
- **THEN** the entries and the focus stay as they are, and only the header's count changes

#### Scenario: Screen reader
- **WHEN** the unread count goes up while a screen reader is in use
- **THEN** the new count is announced without interrupting or moving the focus
