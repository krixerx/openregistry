# Spec Delta

## Purpose

Lets anyone who is handed a certificate check, without an account, that the authority issued it, that its content matches and that it is still valid.

## ADDED Requirements

### Requirement: Certificates carry what is needed to check them
Every certificate PDF SHALL carry a QR code that opens its verification page, the portal's web address in readable text, the certificate number, the issue date and the case's rosette, in every document language.

#### Scenario: Scanning a printed certificate
- **WHEN** a certificate is printed on A4 and its QR code is scanned with a phone camera
- **THEN** the phone opens that certificate's verification page

#### Scenario: Spanish certificate
- **WHEN** a certificate is issued for a case in Spanish
- **THEN** it carries the same elements, with their texts in Spanish

### Requirement: The verification link cannot be guessed and does not expire
The link SHALL hold at least 128 bits of randomness made on the server, and no case number, certificate number or personal data. It SHALL work for as long as the register entry exists, also after the platform's link-signing secret is changed.

#### Scenario: Old certificate
- **WHEN** a valid certificate's QR code is opened years after it was issued
- **THEN** the page shows the certificate as valid

#### Scenario: Knowing the certificate number
- **WHEN** someone knows a certificate number but not the link
- **THEN** no public page or endpoint gives them the entry

### Requirement: Anyone can check a certificate without signing in
The verification page SHALL work without an account and state in words whether the certificate is valid or no longer valid. For a withdrawn certificate it SHALL show the withdrawal date. The answer SHALL reflect the register at the moment the page is opened.

#### Scenario: Valid certificate
- **WHEN** a person who is not signed in opens the link of a valid certificate
- **THEN** the page says that the certificate is valid

#### Scenario: Withdrawn certificate
- **WHEN** a certificate has just been withdrawn and its link is opened again
- **THEN** the page says that it is no longer valid, and since when

### Requirement: The page shows what to compare, and names no person
The page SHALL show the certificate's kind, number, issuer and issue date, and the vehicle's make, model and VIN or the company's name, and ask the reader to compare them with the paper. Neither the page nor its data SHALL contain a person's name, the withdrawal reason or who withdrew it.

#### Scenario: Copied QR code
- **WHEN** a genuine QR code has been copied onto a certificate with another VIN
- **THEN** the page shows the VIN of the genuine certificate, so the difference can be seen

#### Scenario: Withdrawn with a reason
- **WHEN** the page of a certificate withdrawn with a reason is opened
- **THEN** neither the page nor the response behind it contains the reason or the civil servant's username

### Requirement: Unknown links and outages are told apart
A malformed link and a link with no entry SHALL get the same answer, that the certificate is not in the register. When the register cannot be reached, the page SHALL say that the check is not possible right now, and MUST NOT say anything about validity.

#### Scenario: Altered link
- **WHEN** one character of a genuine link is changed
- **THEN** the page says that no such certificate is in the register

#### Scenario: Register is down
- **WHEN** the register does not answer
- **THEN** the page says that the check is not possible right now and offers to try again

### Requirement: Public checks are rate-limited
The public endpoint behind the page SHALL be rate-limited per client address, like every other public path.

#### Scenario: Many requests
- **WHEN** one address sends requests far above the limit
- **THEN** the requests above the limit are answered 429

### Requirement: The page works in every portal language
The page SHALL be available in every language the portal offers, right to left where the language is, whatever language the certificate was issued in.

#### Scenario: Arabic reader, English certificate
- **WHEN** a reader with the portal in Arabic opens the link of a certificate issued in English
- **THEN** the page's texts are in Arabic and laid out right to left
