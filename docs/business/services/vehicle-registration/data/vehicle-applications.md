# Case record: `vehicle-applications`

The application of one vehicle registration case: what the owner submits on
`owner-vehicle`, who the owner is, and what the engine records about the fee
and the outcome. It lives in the domain registry, not in engine variables, so
the owner's name, age, email and co-owners never reach the engine's history.
The backend writes the form fields when the form is submitted, the engine
writes the owner and engine fields, and the review form, the co-owner page,
the emails and the PDFs read it. The engine routes only on the facts below.

**Entity:** `vehicle-applications`
**Kind:** case record of `vehicleRegistration` (key `caseId`, the process instance id)

## Fields

| Field | Type | Required | Written by | Notes |
|---|---|---|---|---|
| `age` | integer | yes | form `owner-vehicle` | Only its fact `ownerAdult` reaches the engine. |
| `objectId` | string, max 17 | yes | form `owner-vehicle` | The VIN of a vehicle in the `vehicles` registry. |
| `additionalOwners` | list, max 20, of `name` string 200, `email` string 254; parties | no | form `owner-vehicle` | Each row gets `partyId` p1, p2, … by position when submitted. |
| `firstName` | string, max 100 | no | owner given name | |
| `lastName` | string, max 100 | no | owner family name | |
| `applicantEmail` | string, max 254 | no | owner email | |
| `feeAmount` | number | no | engine | After `Task_QuoteFee`. |
| `feeCurrency` | string, max 3 | no | engine | |
| `feeVersion` | string, max 40 | no | engine | The payment rule's version, so a later fee change does not rewrite this case. |
| `outcome` | string, max 20 | no | engine | `approved` at the end event. |

## Facts

| Fact | Rule | Type |
|---|---|---|
| `ownerAdult` | `age` at least 18 | boolean |
| `objectId` | = `objectId` | string |
| `applicantHasEmail` | `applicantEmail` is an email | boolean |
| `additionalOwners` | party ids of `additionalOwners` | list |

`objectId` is a vehicle identifier, not personal data: the engine needs it
for the registry lookup.
