# case-history

## ADDED Requirements

### Requirement: Number of steps done
A case summary and a case's history SHALL carry the number of steps done. The number counts distinct tasks, so repeated or parallel steps of one task count once. A task counts when its latest step that was not cancelled is completed, none of its steps is open, and that step did not send the case back. While a step is open, only tasks that first appeared before the open step's task count.

#### Scenario: Waiting for payment
- **WHEN** the submission and the review are completed and the payment step is open
- **THEN** the number of steps done is 2

#### Scenario: Several co-owners
- **WHEN** one of two parallel co-owner signature steps is completed and the other is open
- **THEN** the signature does not count as done

#### Scenario: Sent back for corrections
- **WHEN** a reviewer sends the case back and the submission step opens again
- **THEN** the number of steps done is 0

#### Scenario: Between steps
- **WHEN** the submission is completed and no step is open
- **THEN** the number of steps done is 1
