# realm-configuration Specification

## Purpose

Defines how the identity realm's configuration in git (settings, roles, groups, clients, client scopes and their service accounts) reaches a running deployment: on every start, with values from the deployment's environment, and without touching the accounts people created.

## Requirements

### Requirement: The realm file is applied on every start
Every time the stack is brought up (every deploy and every `up`; a plain restart of running containers does not re-apply it), the realm's settings, roles, groups, client scopes, clients and client service accounts SHALL be brought to what the realm file in the deployed commit declares, with its placeholders resolved from the deployment's environment. The services that sign in with a realm client SHALL start only after this has succeeded.

#### Scenario: A client changes in git
- **WHEN** a commit adds a redirect URI to a client in the realm file and that commit is deployed to an existing deployment
- **THEN** after the deploy the client accepts the new redirect URI, with no manual step and no container removed

#### Scenario: A client secret changes in the environment
- **WHEN** a confidential client's secret is changed in the deployment's environment and the stack is brought up again
- **THEN** the realm holds the new secret and the service using that client obtains tokens with it

#### Scenario: The realm cannot be applied
- **WHEN** applying the realm file fails (an unresolved placeholder, a wrong admin login, an invalid file)
- **THEN** the stack does not start the services that depend on it, and the failure names the cause in the sync container's log

### Requirement: Applying the realm never touches runtime accounts
Applying the realm file SHALL NOT create, change, disable or delete any account that is not a client service account declared in the realm file, and SHALL NOT remove any account from a group.

#### Scenario: Realm update with registered users
- **WHEN** users have registered and a realm change that edits a client, adds a role and changes a realm setting is applied
- **THEN** every registered user still exists with the same id, password and groups and signs in

#### Scenario: Configuration not in git
- **WHEN** a client or client scope exists in the running realm that the realm file never declared
- **THEN** applying the realm file leaves it in place
