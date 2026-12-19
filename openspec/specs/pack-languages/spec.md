# pack-languages Specification

## Purpose

Lets a service pack state which languages it serves, and lets the core prove before deployment that every text and document of the pack exists in each of them.

## Requirements

### Requirement: A pack declares its languages

A pack's `pack.yaml` MAY hold `languages`, a list of language codes. The list SHALL include `en`, SHALL hold no duplicates and SHALL use only languages the core ships texts for (`en`, `ar`, `es`). Its first entry is the pack's default language. The engine and the backend SHALL refuse to start with a list that breaks these rules and SHALL name the rule broken.

#### Scenario: A valid declaration is accepted
- **WHEN** a pack with `platform: "3.1"` and `languages: [en, es]` is started
- **THEN** the engine and the backend start, and the pack's languages are English and Spanish with English as the default

#### Scenario: A declaration without English is refused
- **WHEN** a pack declares `languages: [es]`
- **THEN** the engine and the backend refuse to start with a message saying the list must include `en`

#### Scenario: A language without core texts is refused
- **WHEN** a pack declares `languages: [en, fr]`
- **THEN** the engine and the backend refuse to start with a message naming `fr` and the languages the core supports

#### Scenario: A declaration needs platform API 3.1
- **WHEN** a pack declares `languages` and states `platform: "3.0"`
- **THEN** the pack check fails and says the key needs platform API `3.1`

### Requirement: A pack without a declaration keeps today's behaviour

A pack whose `pack.yaml` has no `languages` SHALL be served in `en` and `ar` with `en` as the default, and SHALL render every document from its single English file, exactly as on platform API `3.0`.

#### Scenario: A 3.0 pack runs unchanged
- **WHEN** a pack built for platform API `3.0`, with no `languages` and no document variants, runs on a `3.1` core
- **THEN** it starts, the portal offers English and Arabic, and its documents render as before

### Requirement: The SPA's copy of the languages matches the manifest

The pack's `frontend/catalog.json` SHALL carry the same `languages`, in the same order, as `pack.yaml` when `pack.yaml` declares them, and SHALL carry none when it does not. The pack check SHALL fail on any difference.

#### Scenario: Catalog and manifest disagree
- **WHEN** `pack.yaml` declares `[en, es]` and `catalog.json` declares `[en, ar, es]`
- **THEN** the pack check fails and names both lists

### Requirement: Pack texts exist in every declared language

For every namespace the catalog lists and for the brand texts, the pack SHALL ship one file per declared language, and all files of a namespace SHALL have the same keys, plural forms compared by their base key. Every `.form` file SHALL hold texts for every declared language, with the same keys in each. Every text key a form uses, every BPMN display name, every document category label, every catalog service and issuer text and every consent text SHALL exist in every declared language.

#### Scenario: A missing Spanish key fails the check with its name
- **WHEN** a pack declares `[en, es]` and the Spanish texts of `owner-vehicle.form` lack the key `fields.age.label` that its English texts have
- **THEN** the checks tagged `pack` fail with a message naming `es`, `owner-vehicle` and `fields.age.label`

#### Scenario: A form uses a key it has no text for
- **WHEN** a component of `owner-vehicle.form` uses the key `fields.age.hint` and no language of the form has that key
- **THEN** the checks tagged `pack` fail and name the form and the key

#### Scenario: Languages the pack does not declare are not required
- **WHEN** a pack declares `[en, es]` and ships no `ar` texts
- **THEN** the checks tagged `pack` pass on texts

#### Scenario: Files for an undeclared language are refused
- **WHEN** a pack declares `[en, es]` and ships `frontend/public/content/locales/ar/`, or a `.form` file with `ar` texts
- **THEN** the checks tagged `pack` fail and name the undeclared language

### Requirement: Pack documents exist in every declared language

When `pack.yaml` declares `languages`, every PDF document and email document of the pack SHALL exist as the English base file and one variant per other declared language, named `<name>_<lang>` with the same extension. A shared partial (a file whose name starts with `_`) MAY have no variant; when it has one, it SHALL have one for every declared language other than English.

#### Scenario: A missing document variant fails the check
- **WHEN** a pack declares `[en, es]` and has `pdf/vehicle-certificate.ftlh` but no `pdf/vehicle-certificate_es.ftlh`
- **THEN** the pack check fails and names the document and the language

#### Scenario: A partial translated for some languages only fails the check
- **WHEN** a pack declares `[en, ar, es]` and has `email/_footer_es.ftl` but no `email/_footer_ar.ftl`
- **THEN** the pack check fails and names the partial and `ar`

### Requirement: Core texts exist in every core language

The core SHALL ship every core text namespace in `en`, `ar` and `es` with the same keys, and its tests SHALL fail on a missing key, naming the language, the namespace and the key.

#### Scenario: A core key missing in Spanish fails the core tests
- **WHEN** `frontend/src/i18n/locales/es/tasks.json` lacks a key that `en/tasks.json` has
- **THEN** the frontend test suite fails with a message naming `es`, `tasks` and the key
