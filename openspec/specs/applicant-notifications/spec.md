# applicant-notifications Specification

## Purpose

Tells applicants about the events on their own cases that matter to them, in the portal and for a certificate also by email, so that they do not have to keep checking.

## Requirements

### Requirement: Events that notify the applicant
The backend SHALL record one notification for the applicant when a certificate is stored on their case, when the case returns to them for corrections, when the case starts waiting for the state fee, and when their certificate is withdrawn. No other event SHALL create a notification. The rules SHALL be the same for every service.

#### Scenario: Certificate issued
- **WHEN** the certificate of `bart`'s case has been stored
- **THEN** `bart` has a notification that the certificate is ready, and the certificate can already be downloaded

#### Scenario: Sent back by a reviewer
- **WHEN** `homer` sends `bart`'s application back with a reason
- **THEN** `bart` has a notification that the application needs corrections

#### Scenario: Rejected by a co-signer
- **WHEN** a co-owner rejects the application and it returns to `bart`
- **THEN** `bart` has the same kind of notification as after a reviewer's send-back

#### Scenario: Payment due
- **WHEN** an approved case starts waiting for its state fee
- **THEN** its applicant has a notification that a payment is due

#### Scenario: Certificate withdrawn
- **WHEN** a civil servant withdraws the certificate of `bart`'s case
- **THEN** `bart` has a notification that the certificate is no longer valid, without the reason or the civil servant's name

#### Scenario: First form of a new case
- **WHEN** an applicant starts a case and its first form opens
- **THEN** no notification is created

### Requirement: One event gives one notification
A repeated or parallel delivery of the same event SHALL NOT create a second notification. An event that happens again on the same case SHALL create a new one. A change that is refused or not stored SHALL NOT leave a notification. When the engine repeats a call whose notification is missing, the notification SHALL be created then.

#### Scenario: The engine repeats a call
- **WHEN** the engine stores the same certificate twice because the first answer was lost
- **THEN** the applicant has one notification

#### Scenario: A withdrawal is refused
- **WHEN** the register refuses to withdraw a certificate
- **THEN** the applicant gets no notification about it

#### Scenario: Sent back twice
- **WHEN** a case is sent back, corrected and sent back again
- **THEN** the applicant has two notifications about it

### Requirement: Applicants see only notifications about their own cases
The backend SHALL give a signed-in person only the notifications of cases they are the applicant of, whatever roles they hold. The person SHALL come from the access token, never from the request. A request without a valid token SHALL get 401.

#### Scenario: Another applicant
- **WHEN** another applicant reads their notifications
- **THEN** none of them is about `bart`'s cases

#### Scenario: Marking someone else's notification
- **WHEN** a caller marks as read a notification that is not theirs
- **THEN** it stays unread, and the answer is the same as for an id that does not exist

#### Scenario: A civil servant
- **WHEN** `homer` reads their notifications in the citizen portal
- **THEN** they get only those of cases they applied for themselves

#### Scenario: An assisted case
- **WHEN** a case that a civil servant started for a person moves to that person's account
- **THEN** the person also sees the notifications the case already had

### Requirement: Notifications are read after sign-in
The backend SHALL give the caller their notifications newest first, one page at a time, for all cases or for one, together with the number of unread ones. Each SHALL name its kind, service, case, time and whether it has been read. It SHALL hold no ready-made text and no data from the application.

#### Scenario: Signing in after an absence
- **WHEN** a certificate was issued while `bart` was signed out, and `bart` signs in
- **THEN** the header shows one unread notification

#### Scenario: Not signed in
- **WHEN** a visitor opens the portal without signing in
- **THEN** no notifications are requested and none are shown

#### Scenario: Changing the language
- **WHEN** the applicant changes the portal's language
- **THEN** existing notifications are shown in the new language

### Requirement: Unread count and list in the citizen portal
The citizen portal's header SHALL show a signed-in applicant the number of unread notifications and lead to a list of all of them. Each entry SHALL say in words what happened, on which service and case, and when, and SHALL lead to the place where the applicant can act on it. The back office SHALL show no notifications.

#### Scenario: Opening a certificate notification
- **WHEN** the applicant opens the notification about a certificate
- **THEN** they are on the case page, where the certificate can be downloaded

#### Scenario: Opening a sent-back notification
- **WHEN** the applicant opens the notification about corrections while the case still waits for them
- **THEN** they are on the form to correct

#### Scenario: No notifications
- **WHEN** an applicant without notifications opens the list
- **THEN** the page says that there are none

#### Scenario: Back office
- **WHEN** a civil servant signs in to the back office
- **THEN** it shows no notification count, and requests no notifications

### Requirement: The case shows its news
The case page SHALL show the case's unread notifications as highlighted lines above its other content. Opening the page SHALL mark them as read, and they SHALL stay visible until the applicant leaves the page.

#### Scenario: Opening the case directly
- **WHEN** the applicant opens a case with an unread certificate notification from My cases
- **THEN** the case page shows the line, and the header's count goes down

### Requirement: A notification stops being unread
A notification SHALL become read when the applicant opens it, opens its case, or marks all as read. A notification that asks the applicant to do something SHALL also become read once that has been done. Marking all as read SHALL affect only the notifications the applicant was shown.

#### Scenario: Paid from the email
- **WHEN** the applicant pays through the link in the email without opening the notification
- **THEN** the payment notification is no longer unread

#### Scenario: One arrives while marking
- **WHEN** a new notification arrives just before the applicant marks all as read, and the page has not shown it
- **THEN** the new one stays unread

### Requirement: Notifications are kept for 90 days
A notification SHALL be listed and counted for 90 days after it was created, read or not, and SHALL be deleted after that. The case, its history and its documents SHALL NOT be affected.

#### Scenario: Old notification
- **WHEN** 91 days have passed since a certificate notification
- **THEN** it is neither listed nor counted, and the certificate is still under My files

### Requirement: Email when the certificate is ready
Every service that issues a certificate SHALL email the applicant once the certificate is stored, when the application has an email address, in the case's document language. The email SHALL name the service and the certificate number and say where in the portal to find the certificate. It SHALL NOT carry the certificate or a link that opens it without signing in.

#### Scenario: Certificate of a Spanish case
- **WHEN** the certificate of a case in Spanish has been stored
- **THEN** the applicant gets one email in Spanish that the certificate is ready

#### Scenario: No email address
- **WHEN** the application has no email address
- **THEN** no email is sent and the case ends normally

#### Scenario: The mail system is down
- **WHEN** the email cannot be sent
- **THEN** the certificate and its notification exist all the same, and the failure is shown among the incidents
