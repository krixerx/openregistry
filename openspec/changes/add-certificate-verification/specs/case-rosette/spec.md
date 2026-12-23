# Spec Delta

## ADDED Requirements

### Requirement: The certificate and its page show the same rosette
A certificate and its verification page SHALL show the case's rosette, sealed, with the same shape and colour as each other and the same shape as in the portal. It has no service icon in its centre. For a withdrawn certificate the page SHALL show the rosette unsealed, with every ring pale.

#### Scenario: Paper and screen
- **WHEN** a valid certificate's QR code is opened
- **THEN** the rosette on the page has the shape and colour of the one on the certificate

#### Scenario: Withdrawn certificate
- **WHEN** the page of a withdrawn certificate is opened
- **THEN** its rosette has the same shape, is not sealed, and all four rings are pale

## MODIFIED Requirements

### Requirement: Where the rosette appears
The applicant's My cases cards and rows and the header of the case page SHALL show the case's rosette. The Services page SHALL show each service with a rosette derived from its service key, with every ring strong and never as a sealed disc. Certificates and their public verification page SHALL show the case's rosette; other documents and emails do not. The back office does not show rosettes.

#### Scenario: My cases
- **WHEN** an applicant opens My cases
- **THEN** every case shows its rosette

#### Scenario: Services
- **WHEN** a visitor opens Services
- **THEN** each service shows its own rosette, the same on every visit

#### Scenario: Fee invoice
- **WHEN** a state fee invoice is generated
- **THEN** it carries no rosette

### Requirement: The rosette is decoration
In the portal's own pages assistive technology SHALL ignore the rosette, and everything it shows MUST also be available as text on the case page. On the verification page the rosette SHALL have a text equivalent that says what it is for and repeats the status. No text SHALL describe it as proof that a case or a document is genuine.

#### Scenario: Screen reader
- **WHEN** a screen reader reads a case row
- **THEN** it reads the service, case number and status, and nothing about the rosette

#### Scenario: Screen reader on the verification page
- **WHEN** a screen reader reads the verification page
- **THEN** it reads that the pattern is the one printed on the certificate, and the certificate's status

#### Scenario: What the page says is proof
- **WHEN** a reader reads the verification page
- **THEN** the page bases validity on the register entry and tells the reader to compare the details, not only the pattern
