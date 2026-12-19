# process-forms Specification

## Purpose

Keeps every user task's form inside the process deployment it belongs to, so any client that opens a task gets the same form and texts from the engine without carrying its own copy.

## Requirements

### Requirement: A user task's form is deployed with its process

Every user task of a service SHALL reference its form with `camunda:formRef` and `camunda:formRefBinding="deployment"`, and the form SHALL be a `.form` file in the same engine deployment as the task's BPMN. No user task SHALL use `camunda:formKey`. A service whose BPMN names a form the deployment lacks SHALL fail its pack checks.

#### Scenario: A service is deployed
- **WHEN** the engine deploys a service folder holding `vehicle-registration.bpmn`, its DMNs, `owner-vehicle.form` and `vehicle-review.form`
- **THEN** one deployment holds all of them, and each user task's form ref resolves to a form in that deployment

#### Scenario: A task names a form the folder lacks
- **WHEN** a user task references the form `owner-vehicle` and the service folder has no `owner-vehicle.form`
- **THEN** the pack checks fail and name the task and the form

#### Scenario: A task still uses a form key
- **WHEN** a generated BPMN has a user task with `camunda:formKey`
- **THEN** the pack checks fail and name the task

### Requirement: A running case keeps the form version it started with

A task SHALL be drawn with the form from its own process definition's deployment, even after a newer version of the service is deployed.

#### Scenario: A service is redeployed with a changed form
- **WHEN** a case is waiting at `owner-vehicle` and a new deployment changes `owner-vehicle.form`
- **THEN** opening the waiting task returns the form of the case's original deployment, and a case started afterwards gets the new form

### Requirement: The form file is a Camunda Forms schema

A `.form` file SHALL be a Camunda Forms (form-js) schema with an `id` equal to the form id and a `components` list. A field form-js can express SHALL use the form-js component type and properties. A feature form-js lacks SHALL be carried in properties under the `openregistry` namespace on a built-in form-js component type, so the form-js editor opens the file.

#### Scenario: A plain number field
- **WHEN** a form spec declares a required whole-number field `age` from 1 to 130
- **THEN** the form has a `number` component with key `age` and `validate` `required`, `min` 1 and `max` 130

#### Scenario: A field form-js cannot express
- **WHEN** a form spec declares a select whose options come from the `vehicles` registry
- **THEN** the component is a `select` with key `objectId` and the registry source under its `openregistry` properties

#### Scenario: A component type form-js does not know
- **WHEN** a `.form` file has a component whose type is not a built-in form-js type
- **THEN** the pack checks fail and name the file and the component

#### Scenario: A form file without an id
- **WHEN** a `.form` file has no `id`, or an `id` other than its file name
- **THEN** the pack checks fail and name the file

### Requirement: A form carries its texts in every declared language

A `.form` file SHALL hold every text it uses in every language the pack declares, so a client needs no other file to draw the form in the case's or the user's language. Labels and messages in components SHALL be text keys resolved from those texts.

#### Scenario: An applicant opens a form in Spanish
- **WHEN** an applicant with Spanish active opens a task of a pack declaring `[en, es]`
- **THEN** every label, hint, message and action is drawn from the form's Spanish texts, with no request for a separate text file

### Requirement: Clients get an open task's form from the engine

A client SHALL obtain the form of an open task from the engine, under the grant the caller already has on that task. A caller without a grant on the task SHALL get no form. The portal SHALL NOT ship form definitions or form texts of its own.

#### Scenario: The assignee opens the task
- **WHEN** an applicant who holds a grant on task T requests T's deployed form
- **THEN** the engine returns the `.form` of T's process deployment

#### Scenario: Another applicant asks for the form
- **WHEN** an applicant without any grant on task T requests T's deployed form
- **THEN** the engine refuses the request and returns no form content

#### Scenario: The portal image holds no forms
- **WHEN** the portal image is built
- **THEN** it contains no form definition and no form text file

### Requirement: A case's last completed form is readable by those who may see the case

For a running or finished case, the backend SHALL return the form of the case's most recently completed user task, from the case's own process version, to a signed-in caller who may see that case, and SHALL refuse everyone else, without granting applicants read access to engine deployments.

#### Scenario: The initiator views a finished case
- **WHEN** the applicant who started a finished case asks for its last form
- **THEN** the backend returns the `.form` from that case's process deployment

#### Scenario: The initiator views a case waiting with a civil servant
- **WHEN** the applicant who started a case asks for its last form while the case waits at a civil servant's task
- **THEN** the backend returns the form of the applicant's own completed task

#### Scenario: A civil servant views a case
- **WHEN** a member of the civil-servant group asks for the last form of any case
- **THEN** the backend returns it

#### Scenario: Another applicant asks for a finished case's form
- **WHEN** an applicant who did not start the case and holds no grant on it asks for its last form
- **THEN** the backend refuses with the same answer as for a case that does not exist

#### Scenario: An anonymous caller asks
- **WHEN** a request for a case's last form carries no valid token
- **THEN** the backend refuses it

### Requirement: Client writes are checked against the task's form

The engine SHALL check every variable a client writes when completing or updating a task against the write policy and value schema of that task's form ref. A task whose form ref has no policy entry, or that has no form ref, SHALL accept no client-written variable.

#### Scenario: A field the form allows
- **WHEN** an applicant completes the `owner-vehicle` task with `age` 30
- **THEN** the engine accepts the write

#### Scenario: A variable outside the form's policy
- **WHEN** an applicant completes the `owner-vehicle` task with `decision` set
- **THEN** the engine refuses the completion and names `decision`

#### Scenario: A task without a known form
- **WHEN** a client completes a task whose form ref has no policy entry, with any variable
- **THEN** the engine refuses the completion

### Requirement: Agents find a task's form by its form ref

The MCP sidecar SHALL identify a task's service and form by the task's form ref key, and SHALL offer the same fields as before for that form.

#### Scenario: An agent lists tasks
- **WHEN** an agent lists the caller's open tasks
- **THEN** each task shows its form id, taken from the form ref, and the service it belongs to

#### Scenario: An agent asks for a form's schema
- **WHEN** an agent requests the schema of the `owner-vehicle` task
- **THEN** the sidecar returns the offered fields of the `owner-vehicle` form
