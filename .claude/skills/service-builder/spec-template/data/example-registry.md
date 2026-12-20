<!--
  Registry spec — one file per registry entity the service needs (reference
  data, lookups the engine makes). The service-builder skill (step 9b) emits
    domain-registry/db/migration/V1.<n>__<entity>.sql
  (table, seed, API functions and grants), part of the domain registry's V1
  baseline. The domain registry (PostgREST) serves it; nothing else is
  written per registry.

  Replace ALL `<…>` placeholders. Only the types, operations, access levels
  and derived rules shown here exist; anything else is a spec gap.
-->

# Registry: `<entity>`

<What the data is, where the real system would be, who reads it.>

**Entity:** `<entity>` (`[a-z][a-z0-9-]*`; functions `api.<op>_<entity with - as _>`)
**Key:** `<field>`
**List order:** `<field>` (optional; default the key)

## Fields

| Field | Type | Required | Notes |
|---|---|---|---|
| `<field>` | string, max N | key | |
| `<field>` | integer | yes | |
| `<field>` | number | yes | |
| `<field>` | boolean | no | |

## Derived fields (optional)

| Field | Rule | Notes |
|---|---|---|
| `<field>` | years since `<integer field>` | Computed when read, never stored. |

## Operations

| Operation | Access | Notes |
|---|---|---|
| list | public \| internal | A public list is read anonymously at `/registry/<entity>`. |
| lookup by `<key>` | internal | A missing key answers 404. |
| upsert by `<key>` | internal | (optional) Inserts or changes the fields sent. |
| increment `<integer field>` | internal | (optional) Hands out numbers without a race. |

`public` only for a list of harmless reference data with nothing about a
person in it (docs/security.md rule 5); everything else is `internal`,
which only the engine reaches with its registry token.

## Seed

| <field> | <field> | … |
|---|---|---|
| … | … | … |

## Changes

<Only for a change to an existing registry: what to rename, drop or retype,
and that the data loss is accepted. Without it the builder stops and asks.
Any change needs a fresh registry database: the registry has a V1 baseline
only.>
