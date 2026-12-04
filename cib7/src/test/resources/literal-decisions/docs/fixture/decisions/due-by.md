# Decision: due-by

**Decision id:** `due-by`
**Kind:** `literal`
**Output variable:** `dueBy`
**Output type:** `string`

## Expression

```feel
string(date and time(day + "T" + time + ":00") + duration("PT72H"))
```

## Examples

| day | time | dueBy |
|---|---|---|
| `"2026-12-07"` | `"08:30"` | `"2026-12-10T08:30:00"` |
| `"2026-02-27"` | `"23:59"` | `"2026-03-02T23:59:00"` |
