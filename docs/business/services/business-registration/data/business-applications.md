# Case record: `business-applications`

The application of one business registration case: what the applicant
submits on `business-details`, who the applicant is, and what the engine
records about the fee and the outcome. It lives in the domain registry, not
in engine variables, so the company, its board and the applicant's details
never reach the engine's history. The backend writes the form fields when
the form is submitted, the engine writes the owner and engine fields, and
the review form, the co-founder page, the emails and the PDFs read it. The
engine routes only on the facts below.

**Entity:** `business-applications`
**Kind:** case record of `businessRegistration` (key `caseId`, the process instance id)

## Fields

| Field | Type | Required | Written by | Notes |
|---|---|---|---|---|
| `companyName` | string, max 200 | yes | form `business-details` | Trade name, ending in "OÜ". |
| `shareCapital` | number | yes | form `business-details` | EUR. |
| `boardMembers` | list, max 20, of `firstName` string 100, `lastName` string 100, `personalCode` string 11 | yes | form `business-details` | |
| `applicantAge` | integer | yes | form `business-details` | Only its fact `applicantAdult` reaches the engine. |
| `applicantResidency` | string, max 20 | no | form `business-details` | `citizen`, `e-resident` or `foreign`. |
| `additionalFounders` | list, max 20, of `name` string 200, `email` string 254; parties | no | form `business-details` | Each row gets `partyId` p1, p2, … by position when submitted. |
| `applicantFirstName` | string, max 100 | no | owner given name | |
| `applicantLastName` | string, max 100 | no | owner family name | |
| `applicantEmail` | string, max 254 | no | owner email | |
| `feeAmount` | number | no | engine | After `Task_QuoteFee`. |
| `feeCurrency` | string, max 3 | no | engine | |
| `feeVersion` | string, max 40 | no | engine | The payment rule's version, so a later fee change does not rewrite this case. |
| `outcome` | string, max 20 | no | engine | `approved` at the end event. |

## Facts

| Fact | Rule | Type |
|---|---|---|
| `shareCapital` | = `shareCapital` | number |
| `applicantAdult` | `applicantAge` at least 18 | boolean |
| `applicantResidency` | = `applicantResidency`, default `citizen` | string |
| `applicantHasEmail` | `applicantEmail` is an email | boolean |
| `additionalFounders` | party ids of `additionalFounders` | list |
