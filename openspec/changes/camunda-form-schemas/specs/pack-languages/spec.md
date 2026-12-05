# Spec Delta

## MODIFIED Requirements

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
