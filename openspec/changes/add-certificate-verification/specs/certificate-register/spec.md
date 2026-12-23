# Spec Delta

## Purpose

Records every certificate the platform issues and whether it is still valid, separately from the application's case record, so that its status can be checked for as long as the certificate exists.

## ADDED Requirements

### Requirement: Every issued certificate is registered
The system SHALL record a certificate in the register before its PDF is stored on the case. The entry SHALL hold the case, the service, the certificate number, what it was issued for, the issue date and the status `valid`. A case SHALL have at most one entry.

#### Scenario: Vehicle certificate
- **WHEN** the state fee of an approved vehicle registration is paid and the certificate is generated
- **THEN** the register holds a valid entry with the certificate's number, issue date, and the vehicle's make, model and VIN

#### Scenario: Business certificate
- **WHEN** a B-card extract is generated
- **THEN** the register holds a valid entry with the registration code, issue date and the company name

#### Scenario: Register unavailable
- **WHEN** the register does not answer while a certificate is being issued
- **THEN** no certificate is stored on the case, and the step can be retried

### Requirement: Retrying does not issue a second certificate
Issuing again for a case that already has an entry SHALL return the existing entry unchanged, including its link and issue date.

#### Scenario: Rendering fails after registration
- **WHEN** the entry has been made, rendering the PDF fails and the step is retried
- **THEN** the register still holds one entry, and the stored PDF's QR code opens it

### Requirement: The register names no person
A register entry SHALL NOT hold the name, personal code, email address or username of an applicant, owner, co-owner, founder or board member. The only account it names is that of the civil servant who withdrew the certificate.

#### Scenario: Vehicle with co-owners
- **WHEN** a certificate is issued for a vehicle with two co-owners
- **THEN** the entry holds none of the owners' names or email addresses

### Requirement: A civil servant can withdraw a certificate
The back office SHALL let a civil servant withdraw a valid certificate from its case, with a reason of 1 to 500 characters. The register SHALL record the time, the reason and the signed-in civil servant. A withdrawal is final.

#### Scenario: Withdrawal
- **WHEN** a civil servant withdraws a valid certificate with a reason
- **THEN** the entry's status is withdrawn, with the date, the reason and the civil servant's username

#### Scenario: Missing reason
- **WHEN** a withdrawal is sent with an empty reason
- **THEN** it is refused and the certificate stays valid

#### Scenario: Already withdrawn
- **WHEN** a certificate that is already withdrawn is withdrawn again
- **THEN** the request is refused and the first withdrawal's date, reason and username stay

#### Scenario: No certificate
- **WHEN** a civil servant opens a case that has issued no certificate
- **THEN** no withdrawal is offered, and a request to withdraw answers 404

### Requirement: Only another civil servant may withdraw
Withdrawal SHALL be refused to anyone who is not a civil servant acting in the back office, and to a civil servant whose own application the case is.

#### Scenario: Applicant
- **WHEN** an applicant sends a withdrawal for their own case
- **THEN** it is refused and the certificate stays valid

#### Scenario: Civil servant's own case
- **WHEN** a civil servant tries to withdraw the certificate of a case they applied for
- **THEN** it is refused and the certificate stays valid
