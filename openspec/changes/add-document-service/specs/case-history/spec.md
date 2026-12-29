# Spec Delta

## MODIFIED Requirements

### Requirement: Final case data

A case history record SHALL hold the case's data as one JSON object, holding the latest value of each variable the service's variable policy lets a form write, plus the system-owned case facts the views need (decision, send-back reason, case number, payment received, the id of the issued certificate's document). It SHALL NOT hold any other variable, in particular no capability link, token, secret or consent token.

#### Scenario: The applicant corrects a field
- **WHEN** an applicant submits `plateNumber` `ABC123` and later corrects it to `ABC124`
- **THEN** the record's case data holds `plateNumber` `ABC124` only

#### Scenario: A capability link variable is set
- **WHEN** the process sets a variable holding a co-signer's capability link
- **THEN** the record's case data does not contain it, and no backend table holds its value

#### Scenario: A document is uploaded
- **WHEN** a form writes a document reference variable
- **THEN** the case data holds the reference, not the document's content

#### Scenario: A certificate is issued
- **WHEN** a case issues its certificate
- **THEN** the case data holds the document's id, and not the certificate's token
