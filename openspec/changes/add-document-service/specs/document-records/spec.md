# Spec Delta

## Purpose

Keeps one record of every uploaded and generated document, says whom it belongs to and who asked for it, and controls how files get in and out of storage.

## ADDED Requirements

### Requirement: Every document has an owner
Every document SHALL belong to exactly one owner, which is a case, a person or a company. A process SHALL NOT be required. A person SHALL be named by the person registry's id, never by the personal code. The record SHALL name the category, file name, content type, time, the system that filed it, and the user who uploaded or requested it when there is one.

#### Scenario: A certificate of a case
- **WHEN** the engine creates the certificate of `bart`'s case
- **THEN** the document belongs to that case, and its record names the engine as the system that filed it

#### Scenario: A document without a process
- **WHEN** the backend creates a document for a person from a template that allows it
- **THEN** the document belongs to that person, and its record holds no case and names the user who asked

### Requirement: Only known systems reach the document service
The document service SHALL answer only the engine and the backend, each proving itself with its own secret. It SHALL take the caller from that secret, never from the request. Only a health check that reveals nothing else SHALL work without a secret. It SHALL have no public route, and it SHALL call neither the engine nor the backend.

#### Scenario: No secret or a wrong one
- **WHEN** a request comes without a secret or with an unknown one
- **THEN** it gets 401 and nothing is created or revealed

#### Scenario: The engine asks for a download link
- **WHEN** a request with the engine's secret asks for a download link or a list of documents
- **THEN** it gets 403

#### Scenario: From outside
- **WHEN** someone requests the document service through any public address
- **THEN** there is no route to it

### Requirement: The backend decides who sees a document
A person SHALL reach a document only through the backend, which SHALL check their right to the owner before it asks for a record or a link. An unknown document and one of another owner SHALL get the same answer. Storage keys SHALL never be sent to a client.

#### Scenario: Someone else's document
- **WHEN** an applicant asks for the download link of a document of another person's case
- **THEN** the answer is the same 404 as for an id that does not exist

#### Scenario: Own document
- **WHEN** `bart` asks for the download link of a document of their own case
- **THEN** they get a link that works for 60 seconds

### Requirement: A repeated request gives the same document
A repeated or parallel request for the same owner and purpose SHALL return the first document and SHALL NOT create a second record or leave a second file. This SHALL hold also when the data differs between the requests. A request whose request key belongs to a document made from another template SHALL be refused.

#### Scenario: The answer was lost
- **WHEN** the engine asks twice for the same certificate because the first answer was lost
- **THEN** both answers name the same document

#### Scenario: Two requests at once
- **WHEN** two requests for the same invoice arrive at the same time
- **THEN** one document exists, and both answers name it

#### Scenario: Two documents from one template
- **WHEN** a caller asks for two documents of one owner from the same template and gives each its own request key
- **THEN** two documents exist

#### Scenario: Another template under the same key
- **WHEN** an owner has a document and a caller asks, under the same request key, for one from another template
- **THEN** the request is refused, and the first document is neither returned nor changed

### Requirement: Uploads are limited
A user SHALL be able to stage only PDF, JPEG and PNG files of at most 10 MB, in a category an applicant may upload. A staged file that is not filed within a day SHALL be deleted.

#### Scenario: A file that is too large
- **WHEN** a user asks for an upload link for a file of 11 MB
- **THEN** the request is refused, and storage refuses a file larger than the link was made for

#### Scenario: Passing off a certificate
- **WHEN** a request files an uploaded file in a category only the system may create
- **THEN** it is refused

### Requirement: A form accepts only the sender's own upload
The backend SHALL refuse a form, a draft or a case start that names a staged upload of anyone but the caller, before any value reaches the engine or the case record.

#### Scenario: Another person's upload
- **WHEN** an applicant sends a form that names a file staged by someone else
- **THEN** the form is refused, and the file stays unfiled

#### Scenario: Through a draft
- **WHEN** an applicant saves a draft that names a file staged by someone else
- **THEN** the draft is refused

#### Scenario: An assisted case
- **WHEN** a civil servant uploads a file and sends the form of a case they started for a person
- **THEN** the file is filed under the case, with the civil servant as uploader

### Requirement: Existing documents stay available
Documents filed before the document service existed SHALL keep their ids, owners and files, and SHALL be listed and downloaded as before.

#### Scenario: An old certificate
- **WHEN** `bart` opens a certificate issued before the change
- **THEN** it is in their files with the same date and downloads as before

#### Scenario: Two old records of one file
- **WHEN** the old records hold the same file twice
- **THEN** both are moved with their own ids, and the move does not stop

#### Scenario: The document service is down after the move
- **WHEN** the backend restarts while the document service is down and every old record has been moved
- **THEN** the backend starts, and everything but documents works

#### Scenario: A co-signer decides while the document service is down
- **WHEN** a co-signer's page has a document and the document service cannot be reached
- **THEN** the page answers 503 before the decision, so nobody signs without seeing the document, and a decision that was stored is answered as a success

#### Scenario: The move is repeated
- **WHEN** the move of the old records runs a second time
- **THEN** no record is added or changed

#### Scenario: A case on an old process version
- **WHEN** a case that started before the change issues its certificate afterwards
- **THEN** the certificate is filed, listed and announced like any other
