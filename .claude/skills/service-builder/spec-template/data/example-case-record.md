<!--
  Case record spec: the application one case collects, kept in the domain
  registry instead of engine variables. One per service at most. The
  service-builder skill (step 9b) emits
    domain-registry/db/migration/V1.<n>__<entity>.sql
  (table, the six case-record functions and their grants), and step 9d the
  form descriptor backend/src/main/resources/forms/<service>.yaml.

  Replace ALL `<…>` placeholders. Only the types, writers and fact rules
  shown here exist; anything else is a spec gap.
-->

# Case record: `<entity>`

<What the record holds, who writes it, who reads it.>

**Entity:** `<entity>` (`[a-z][a-z0-9-]*`; functions `api.<op>_<entity with - as _>`)
**Kind:** case record of `<processKey>` (key `caseId`, the process instance id)

## Fields

The generator adds the fixed columns (`caseId`, `status`, `operationId`,
`factsOperationId`, `processDefinitionKey`, `processDefinitionVersion`, `formId`, `submittedBy`,
`submittedAt`, `draft`, `createdAt`, `updatedAt`); do not declare them.

| Field | Type | Required | Written by | Notes |
|---|---|---|---|---|
| `<field>` | string, max N | yes | form `<form-id>` | |
| `<field>` | integer | yes | form `<form-id>` | |
| `<field>` | number | no | form `<form-id>` | |
| `<field>` | boolean | no | form `<form-id>` | |
| `<field>` | list, max N, of `<name>` string <max>, `<name>` string <max> | yes | form `<form-id>` | |
| `<field>` | list, max N, of `name` string 200, `email` string 254; parties | no | form `<form-id>` | each row gets `partyId` p1, p2, … by position when submitted |
| `<field>` | string, max 100 | no | owner given name | |
| `<field>` | string, max 100 | no | owner family name | |
| `<field>` | string, max 254 | no | owner email | |
| `<field>` | number | no | engine | <which service task writes it> |

Only one form writes record fields, and never the start. `Required` is
checked on submit; a draft may leave anything out.

## Facts

What the engine reads after the form, to route on. Never a name, an email,
a code or an age.

| Fact | Rule | Type |
|---|---|---|
| `<fact>` | = `<field>` | number |
| `<fact>` | = `<field>`, default `<literal>` | string |
| `<fact>` | `<integer field>` at least <n> | boolean |
| `<fact>` | `<field>` is an email | boolean |
| `<fact>` | count of `<list>` | integer |
| `<fact>` | party ids of `<parties list>` | list |

## Changes

<Only for a change to an existing record: what to rename, drop or retype,
and that the data loss is accepted. Without it the builder stops and asks.>
