# case-rosette

## ADDED Requirements

### Requirement: A rosette belongs to one case
The portal SHALL derive the shape of a case's rosette only from its case number, or from its process instance id when it has no case number. The same case MUST get the same shape on every page, in every language and on every visit.

#### Scenario: Same case on two pages
- **WHEN** an applicant sees a case on My cases and then opens it
- **THEN** both rosettes have the same shape and the same number of rings

#### Scenario: Neighbouring case numbers
- **WHEN** two cases have consecutive case numbers and at least one step done
- **THEN** their rosettes differ in shape

#### Scenario: Case without a case number
- **WHEN** a case has no case number
- **THEN** its rosette is derived from its process instance id

### Requirement: Rings show the steps done
The rosette SHALL draw one ring per step done, at most five, from the edge inwards. The service's category icon SHALL fill the middle while at most two rings are drawn. While the case is not approved, its outer edge SHALL be a faint dotted circle. The rosette MUST NOT show how many steps remain.

#### Scenario: Draft
- **WHEN** a case has been started and nothing has been submitted
- **THEN** its rosette has no rings, only the dotted edge around the service's icon

#### Scenario: More than five steps done
- **WHEN** a case has six steps done
- **THEN** its rosette has five rings

### Requirement: An approved case is sealed
The rosette of an approved case SHALL have a solid closing ring in place of the dotted edge. A case that ended in any other way MUST keep the dotted edge.

#### Scenario: Approved
- **WHEN** a case ends approved
- **THEN** its rosette is sealed

#### Scenario: Ended without approval
- **WHEN** a case was cancelled or ended without approval
- **THEN** its rosette keeps its rings and is not sealed

### Requirement: Where the rosette appears
The applicant's My cases cards and rows and the header of the case page SHALL show the case's rosette. The service list keeps its category icons, because a service has no case yet. The back office does not show rosettes.

#### Scenario: My cases
- **WHEN** an applicant opens My cases
- **THEN** every case shows its rosette in place of the category icon tile

### Requirement: The rosette is decoration
Assistive technology SHALL ignore the rosette, and everything it shows MUST also be available as text on the case page. No text SHALL describe it as proof that a case or a document is genuine.

#### Scenario: Screen reader
- **WHEN** a screen reader reads a case row
- **THEN** it reads the service, case number and status, and nothing about the rosette
