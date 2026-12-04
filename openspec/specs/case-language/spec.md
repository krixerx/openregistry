# case-language Specification

## Purpose

Gives every case one language, fixed when the case starts and protected like other system-owned facts, so the documents and emails the case produces are in the language the applicant used.

## Requirements

### Requirement: A case's language is set when it starts

When a process instance starts, the engine SHALL set the variable `caseLanguage` to the first of the start request's preferred languages (`Accept-Language`) that the pack offers, matched by language and ignoring region. With no match, no header or no request, it SHALL use the pack's default language. A value of the pack's languages already present at start SHALL be kept; any other SHALL be replaced. The value SHALL NOT change afterwards.

#### Scenario: A case started from the Spanish portal
- **WHEN** an applicant with Spanish active starts a service of a pack declaring `[en, es]`
- **THEN** the new case has `caseLanguage` = `es`

#### Scenario: A regional preference matches its language
- **WHEN** a start request sends `Accept-Language: es-CO, en;q=0.5` to a pack declaring `[en, es]`
- **THEN** the case has `caseLanguage` = `es`

#### Scenario: A language the pack does not offer
- **WHEN** a start request sends `Accept-Language: ar` to a pack declaring `[en, es]`
- **THEN** the case has `caseLanguage` = `en`

#### Scenario: A called process keeps its parent's language
- **WHEN** a process of a pack declaring `[en, es]` starts with `caseLanguage` = `es` already set, as passed in by a call activity, and the request sends `Accept-Language: en`
- **THEN** the case keeps `caseLanguage` = `es`

#### Scenario: An existing value the pack does not offer is replaced
- **WHEN** a process of a pack declaring `[en, es]` starts with `caseLanguage` = `fr` already set
- **THEN** the case has the language from `Accept-Language`, or the pack default

### Requirement: A client cannot write the case language

`caseLanguage` SHALL be a system-owned variable: no variable policy may list it, and the engine SHALL refuse a start or task completion that carries it, or any other client write of it, for every caller outside the administrator group.

#### Scenario: A start body sets the language
- **WHEN** an applicant starts a process with `caseLanguage` = `es` in the start variables
- **THEN** the engine answers 403 with "variable 'caseLanguage' is not writable when starting ..." and starts no case

#### Scenario: A task completion changes the language
- **WHEN** an applicant completes their task with `caseLanguage` in the variables
- **THEN** the engine answers 403 with "variable 'caseLanguage' is not writable from form ..." and the case's language is unchanged

#### Scenario: A policy lists the variable
- **WHEN** a pack's `variable-policy.json` lists `caseLanguage`
- **THEN** the engine refuses to start and the pack check fails, naming the variable as reserved

### Requirement: Documents and emails use the case language

A PDF document, an email body and an email subject SHALL be rendered from the variant in the case's language, and the brand texts and the document's `lang` and `dir` SHALL follow the same language. A case without `caseLanguage`, such as one started before this change, SHALL render in the pack's default language. For a pack that declares languages, a missing variant SHALL fail the render as an engine incident, never fall back to English.

#### Scenario: A certificate for a case submitted in Spanish
- **WHEN** the certificate is rendered for a case with `caseLanguage` = `es` in a pack declaring `[en, es]`
- **THEN** the PDF's texts are the Spanish variant's, with `lang="es"` and the pack's Spanish brand name

#### Scenario: An approval email in Spanish
- **WHEN** the approval email is sent for a case with `caseLanguage` = `es`
- **THEN** the email's subject and body are Spanish

#### Scenario: A case started before the change
- **WHEN** a document is rendered for a running case that has no `caseLanguage`
- **THEN** it renders in the pack's default language without an incident

#### Scenario: Amounts stay exact
- **WHEN** an invoice is rendered in English for the same case data as before this change
- **THEN** its amounts and numbers are identical to today's output

### Requirement: An agent-started case gets the user's language

The MCP `start_process` tool SHALL accept an optional `language` and pass it to the engine as the start request's preferred language, so the case language follows the same rule as a portal start.

#### Scenario: An agent starts a case in Spanish
- **WHEN** an agent calls `start_process` with `language` = `es` for a pack declaring `[en, es]`
- **THEN** the new case has `caseLanguage` = `es`

#### Scenario: An agent passes no language
- **WHEN** an agent calls `start_process` without `language`
- **THEN** the case has the pack's default language
