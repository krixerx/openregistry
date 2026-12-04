# ui-language Specification

## Purpose

Decides which languages the portal and the login page offer, which one is active, which text direction applies, and that every core screen and pack form shows its texts in the active language.

## Requirements

### Requirement: The language switcher offers exactly the pack's languages

The portal's language switcher SHALL list the pack's languages in the order the pack declares them, each labelled in its own language (English, العربية, Español), and no other language.

#### Scenario: A pack declaring English and Spanish
- **WHEN** the portal runs with a pack declaring `[en, es]`
- **THEN** the language switcher shows English and Español only

#### Scenario: A pack without a declaration
- **WHEN** the portal runs with a pack that declares no languages
- **THEN** the language switcher shows English and العربية, as today

#### Scenario: The pack cannot be read
- **WHEN** the portal cannot load the pack's catalog
- **THEN** it runs in English only and the switcher offers no other language

### Requirement: The active language is one the pack offers

At start the portal SHALL choose the language the user picked before, else the browser's preferred language, provided the pack offers it; otherwise it SHALL use the pack's default language. A remembered choice the pack does not offer SHALL be replaced by the default.

#### Scenario: A remembered language the pack does not offer
- **GIVEN** the user picked Arabic earlier in this browser
- **WHEN** the portal starts with a pack declaring `[en, es]`
- **THEN** it renders in English, the pack's default, with `dir="ltr"`, and remembers English

#### Scenario: The browser prefers Spanish
- **GIVEN** no remembered choice and a browser preferring `es-MX`
- **WHEN** the portal starts with a pack declaring `[en, es]`
- **THEN** it renders in Spanish

### Requirement: Text direction follows the language

The document's `lang` SHALL be the active language and its `dir` SHALL be `rtl` for Arabic and `ltr` for English and Spanish.

#### Scenario: Switching to Spanish
- **WHEN** the user switches from Arabic to Español
- **THEN** `<html>` has `lang="es"` and `dir="ltr"`

### Requirement: Core screens and pack forms render without English fallback

With Spanish active, every core screen and every form of a pack that declares Spanish SHALL show Spanish texts; dates, numbers and amounts SHALL be formatted for Spanish. No text key SHALL fall back to its English text.

#### Scenario: A pack form in Spanish
- **WHEN** an applicant opens a task of a pack declaring `[en, es]` with Spanish active
- **THEN** every label, hint, message and action of the form is the pack's Spanish text

#### Scenario: A core screen in Spanish
- **WHEN** a civil servant opens the task list with Spanish active
- **THEN** every heading, column, filter and empty-state text is Spanish

### Requirement: Every error the portal shows is in the active language

Every error on a core screen, public or signed-in, SHALL be shown as a text in the active language, chosen by the backend's error code, else the engine's error type, else the HTTP status, else a network failure. The page SHALL say which action failed. The server's own message SHALL NOT be shown on the page.

#### Scenario: An expired consent link in Spanish
- **WHEN** a co-signer opens an expired consent link with Spanish active
- **THEN** the page says in Spanish that the link is unknown or has expired

#### Scenario: A pack's own wording for a consent refusal
- **WHEN** a pack ships `consent:owner.errors.already_rejected` and an owner opens a link another owner has rejected, with Spanish active
- **THEN** the page shows the pack's Spanish text, which names the owner

#### Scenario: An engine refusal on a signed-in screen
- **WHEN** an applicant with Spanish active completes a task and the engine answers 403 `VariablePolicyViolation`
- **THEN** the page says in Spanish that the task could not be completed and why, and shows no English text

#### Scenario: A code the portal does not know
- **WHEN** a backend endpoint answers 409 with a code the portal has no text for, with Arabic active
- **THEN** the page shows the Arabic text for a 409 conflict, and the server's message appears only in the browser console

#### Scenario: No answer
- **WHEN** a request fails without an answer, with Spanish active
- **THEN** the page shows the Spanish network error text

### Requirement: The login page offers the pack's languages

The Keycloak login and registration pages SHALL offer the pack's languages and no other, and SHALL open in the language the portal passed when it sent the user there.

#### Scenario: Login from the Spanish portal
- **WHEN** a user with Spanish active clicks Sign in, on a pack declaring `[en, es]`
- **THEN** the login page renders in Spanish and its language menu lists English and Español only
