# Spec Delta

## MODIFIED Requirements

### Requirement: Pack documents exist in every declared language

When `pack.yaml` declares `languages`, every PDF document and email document of the pack SHALL exist as the English base file and one variant per other declared language, named `<name>_<lang>` with the same extension. A shared partial (a file whose name starts with `_`) MAY have no variant; when it has one, it SHALL have one for every declared language other than English.

#### Scenario: A missing document variant fails the check
- **WHEN** a pack declares `[en, es]` and has `vehicle-certificate.typ` but no `vehicle-certificate_es.typ`
- **THEN** the pack check fails and names the document and the language

#### Scenario: A partial translated for some languages only fails the check
- **WHEN** a pack declares `[en, ar, es]` and has `email/_footer_es.ftl` but no `email/_footer_ar.ftl`
- **THEN** the pack check fails and names the partial and `ar`
