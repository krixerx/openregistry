# case-rosette Specification

## Purpose

Gives every case and service its own recognisable line pattern, and lets a case's pattern show at a glance how far the case has come, without being presented as proof of anything.

## Requirements

### Requirement: A rosette belongs to one case
The portal SHALL derive the shape of a case's rosette only from its case number, or from its process instance id when it has no case number. The same case MUST get the same shape on every page, in every language and on every visit.

#### Scenario: Same case on two pages
- **WHEN** an applicant sees a case on My cases and then opens it
- **THEN** both rosettes have the same shape and the same number of strong rings

#### Scenario: Neighbouring case numbers
- **WHEN** two cases have consecutive case numbers
- **THEN** their rosettes differ in shape

#### Scenario: Case without a case number
- **WHEN** a case has no case number
- **THEN** its rosette is derived from its process instance id

### Requirement: Strong rings show the steps done
Every rosette SHALL draw the same four rings around the service's category icon. In a case that is not approved, one ring per step done SHALL be strong, from the edge inwards, and the other rings SHALL be pale. The rosette MUST NOT show how many steps remain.

#### Scenario: Draft
- **WHEN** a case has been started and nothing has been submitted
- **THEN** its rosette shows all four rings pale

#### Scenario: One step done
- **WHEN** a case has one step done
- **THEN** the outermost ring is strong and the other three are pale

#### Scenario: More than four steps done
- **WHEN** a case that is not approved has six steps done
- **THEN** all four rings are strong and the rosette is not sealed

### Requirement: An approved case is sealed
The rosette of an approved case SHALL be a solid disc in the service's colour with every ring strong, however many steps the case took. A case that ended in any other way MUST NOT be sealed.

#### Scenario: Approved after three steps
- **WHEN** a case ends approved with three steps done
- **THEN** its rosette is sealed and all four rings are strong

#### Scenario: Ended without approval
- **WHEN** a case was cancelled or ended without approval
- **THEN** its rosette keeps its strong and pale rings and is not sealed

### Requirement: Where the rosette appears
The applicant's My cases cards and rows and the header of the case page SHALL show the case's rosette. The Services page SHALL show each service with a rosette derived from its service key, with every ring strong and never as a sealed disc. The back office does not show rosettes.

#### Scenario: My cases
- **WHEN** an applicant opens My cases
- **THEN** every case shows its rosette

#### Scenario: Services
- **WHEN** a visitor opens Services
- **THEN** each service shows its own rosette, the same on every visit

### Requirement: The rosette is decoration
Assistive technology SHALL ignore the rosette, and everything it shows MUST also be available as text on the case page. No text SHALL describe it as proof that a case or a document is genuine.

#### Scenario: Screen reader
- **WHEN** a screen reader reads a case row
- **THEN** it reads the service, case number and status, and nothing about the rosette
