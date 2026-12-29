# Spec Delta

## Purpose

Makes the PDF documents the authorities issue from approved templates and data, so that they are safe, readable for everyone and fit for archiving.

## ADDED Requirements

### Requirement: Callers choose an approved template
A caller SHALL name an approved template and send its data. It SHALL NOT be able to send HTML, a template or layout. Each template SHALL state which systems may use it and which kinds of owner it is for.

#### Scenario: A caller who may not use a template
- **WHEN** the backend asks for a certificate, whose template only the engine may use
- **THEN** it gets 403 and no document is created

#### Scenario: Sending HTML
- **WHEN** a request carries an `html` field
- **THEN** it is refused as an unknown field and no document is created

#### Scenario: A wrong kind of owner
- **WHEN** a caller asks for a certificate for a company instead of a case
- **THEN** the request is refused

### Requirement: Data is checked and printed as text
The service SHALL refuse data with a missing, unknown or wrongly typed field and name the field in the answer, without its value. Every text SHALL print exactly as entered.

#### Scenario: A missing field
- **WHEN** a request for an invoice has no amount
- **THEN** it is refused with the name of the missing field

#### Scenario: Markup in a name
- **WHEN** a company name contains `<b>` or `#read("/etc/passwd")`
- **THEN** the PDF shows those characters and nothing is interpreted

### Requirement: The template decides the file name
The file name of a generated PDF SHALL come from its template, in the document's language, and MAY contain fields of the data. A caller SHALL NOT be able to set it. Characters that a file name cannot hold SHALL be replaced.

#### Scenario: A company name with a slash
- **WHEN** an invoice is made for the company `A/B: "Trade"`
- **THEN** it downloads under a valid file name

### Requirement: Names print in their own script
A generated PDF SHALL print Latin, Cyrillic, Greek, Arabic, Chinese, Japanese and Korean text. When a character cannot be printed, the document SHALL NOT be created with the character missing; the request SHALL fail.

#### Scenario: A Chinese name
- **WHEN** a co-owner's name is written in Chinese characters
- **THEN** the certificate shows the name

#### Scenario: A character no font has
- **WHEN** a text contains a character that cannot be printed
- **THEN** no document is filed, and the case step becomes an incident

### Requirement: Generated PDFs are accessible and archivable
Every generated PDF SHALL pass automatic validation against PDF/UA-1 and PDF/A-2a. It SHALL have a title and a language, mark passages in a second language, and give the QR code and the logo a text alternative.

#### Scenario: Validation
- **WHEN** each document is made in each language, with the shortest and the longest example data
- **THEN** every PDF passes both validations

### Requirement: No PDF content in the engine
For a case started after the change, the engine SHALL send data and receive a document id. The PDF SHALL never be in a process variable or in a request to or from the engine.

#### Scenario: Issuing a certificate
- **WHEN** a new case issues its certificate
- **THEN** the engine holds the document's id, and neither its database nor its history holds the PDF or the certificate's token

### Requirement: Content of requests is not kept
The document service SHALL NOT store or log the data it renders, nor a certificate's token. A failure SHALL be logged with the template, the owner and the kind of failure only.

#### Scenario: A failed certificate
- **WHEN** rendering a certificate fails
- **THEN** the service's log names the template and the case, and holds no name, personal code or token

### Requirement: The documents keep their content
The certificates and invoices of both services SHALL show the same facts, amounts, languages and verification block as before. A certificate with up to two co-owners SHALL fit on one page, and the QR code and rosette SHALL never stand on a page without text.

#### Scenario: The QR code
- **WHEN** the QR code of a new certificate is scanned
- **THEN** it opens the verification page of that certificate, and the rosettes match

#### Scenario: Two co-owners
- **WHEN** a certificate names two co-owners
- **THEN** it is one page

#### Scenario: Amounts
- **WHEN** an invoice is made from the same data as before the change
- **THEN** its amounts, numbers and references are the same
