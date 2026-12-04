# Decision: girls-count

**Decision id:** `girls-count`
**Kind:** `literal`
**Output variable:** `girlsCount`
**Output type:** `integer`

## Expression

```feel
count(persons[sex = "F"])
```

## Examples

| persons | girlsCount |
|---|---|
| `[{"sex": "F"}, {"sex": "M"}]` | `1` |
| `[]` | `0` |
| `[{"sex": "F"}, {"sex": "F"}, {"sex": "M"}]` | `2` |
