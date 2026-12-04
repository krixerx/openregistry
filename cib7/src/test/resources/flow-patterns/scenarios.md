# Flow pattern scenarios

Run by `FlowScenariosTest.theFlowPatternsRunWithJobsAndTimers` on `flow-patterns.bpmn`.

### Scenario: an unknown person waits for the timer, then one document per item

```json
{
  "start": {"waitFor": "PT1H", "personCode": "90072800217", "items": [{"name": "first"}, {"name": "second"}]},
  "steps": [
    {"runJobs": true},
    {"expectVariables": {"personFound": "no", "personName": ""}},
    {"expectWaitingAt": "Timer_Wait"},
    {"expectCalls": {"GET /api/internal/registry/persons/90072800217": 1, "POST /api/v1/integrations/pdf-render": 0}},
    {"fireTimer": "Timer_Wait"},
    {"expectWaitingAt": "Task_Render"},
    {"runJobs": true},
    {"expectWaitingAt": "Task_Done"},
    {"expectCalls": {"POST /api/v1/integrations/pdf-render": 2, "POST /api/internal/documents/server-upload": 2}},
    {"expectVariables": {"docBytes": null, "docName": null, "docId": null}}
  ]
}
```

### Scenario: a person the registry knows

```json
{
  "start": {"waitFor": "PT1H", "personCode": "84022500208", "items": []},
  "http": {
    "GET /api/internal/registry/persons/84022500208": {"status": 200, "body": {"firstName": "Liber Luis"}}
  },
  "steps": [
    {"runJobs": true},
    {"expectVariables": {"personFound": "yes", "personName": "Liber Luis"}},
    {"expectWaitingAt": "Timer_Wait"}
  ]
}
```

### Scenario: a timer that is already due runs with the jobs

```json
{
  "start": {"waitFor": "PT0S", "personCode": "90072800217", "items": [{"name": "only"}]},
  "steps": [
    {"runJobs": true},
    {"expectWaitingAt": "Task_Done"},
    {"expectCalls": {"POST /api/v1/integrations/pdf-render": 1, "POST /api/internal/documents/server-upload": 1}}
  ]
}
```

### Scenario: two reads that differ only in the query get different answers

```json
{
  "process": "flowPatternsQuery",
  "start": {"firstKey": "90072800217", "secondKey": "84022500208"},
  "http": {
    "GET /api/v1/integrations/person-read?key=90072800217": {"status": 200, "body": {"name": "Anna"}},
    "GET /api/v1/integrations/person-read?key=84022500208": {"status": 200, "body": {"name": "Berta"}}
  },
  "steps": [
    {"runJobs": true},
    {"expectWaitingAt": "Task_DoneQ"},
    {"expectVariables": {"foundFirst": "Anna", "foundSecond": "Berta"}},
    {"expectCalls": {
      "GET /api/v1/integrations/person-read?key=90072800217": 1,
      "GET /api/v1/integrations/person-read?key=84022500208": 1,
      "GET /api/v1/integrations/person-read": 0,
      "GET /api/v1/integrations/person-read*": 2}}
  ]
}
```
