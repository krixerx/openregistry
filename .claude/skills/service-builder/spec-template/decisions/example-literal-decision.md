<!--
  Literal decision spec: a computed value, one FEEL
  expression, for what a decision table cannot say (dates, list counts,
  joined text). Filename = decision id (kebab-case, must match
  camunda:decisionRef in the BPMN).

  The service-builder skill emits a DMN at
  cib7/src/main/resources/processes/<service>/<decision-id>.dmn with ONE decision
  whose <literalExpression> is the Expression block below, verbatim. The
  BPMN runs it as a business rule task with
  camunda:mapDecisionResult="singleEntry" and
  camunda:decisionRefBinding="deployment".

  Replace ALL `<…>` placeholders.
-->

# Decision: `<decision-id>`

**Decision id:** `<decision-id>`
**Kind:** `literal`
**Display name:** `<Name shown in Cockpit>`
**Output variable:** `<outputVar>` (the BPMN task's `camunda:resultVariable`)
**Output type:** `string` | `integer` | `long` | `double` | `boolean`
**History TTL:** `P30D` (must match the BPMN's process-level TTL)

## Inputs

| Variable | Type | Meaning |
|---|---|---|
| `<varName>` | String | `<what it is>` |
| `<listVar>` | Json (list) | a form's `rows` value: a FEEL list of contexts (`<listVar>[sex = "F"]`, `count(<listVar>)`) |

## Expression

Plain FEEL, no `external` function, no other expression language (the
engine's checks refuse both). Keep dates as text: compute with
`date and time(...)`, `duration(...)`, and return `string(...)`. The output
must be a string, number or boolean: a list or a context cannot be stored
as a process variable.

```feel
<FEEL expression>
```

## Examples

Required (`DecisionExamplesTest` evaluates each row against the DMN). One
column per input variable, one for the output; JSON literals in backticks,
a list or object for a Json variable. An expression that reads `now()`
gets examples far in the past and the future, so they never change.

| `<varName>` | `<outputVar>` |
|---|---|
| `"<value>"` | `"<result>"` |
