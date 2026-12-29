# Spec Delta

## MODIFIED Requirements

### Requirement: One event gives one notification
A repeated or parallel delivery of the same event SHALL NOT create a second notification. An event that happens again on the same case SHALL create a new one. A change that is refused or not stored SHALL NOT leave a notification. When the engine repeats a call or a case event whose notification is missing, the notification SHALL be created then.

#### Scenario: The engine repeats a call
- **WHEN** the engine stores the same certificate twice because the first answer was lost
- **THEN** the applicant has one notification

#### Scenario: The backend was down when the certificate was filed
- **WHEN** a certificate is filed while the backend does not answer, and the backend comes back
- **THEN** the applicant gets one notification that the certificate is ready

#### Scenario: A withdrawal is refused
- **WHEN** the register refuses to withdraw a certificate
- **THEN** the applicant gets no notification about it

#### Scenario: Sent back twice
- **WHEN** a case is sent back, corrected and sent back again
- **THEN** the applicant has two notifications about it
