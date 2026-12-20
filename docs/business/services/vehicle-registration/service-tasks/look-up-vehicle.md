# Service task: `look-up-vehicle`

**Task id:** `look-up-vehicle`
**BPMN task id:** `Task_GetPrice`
**Display name:** `Look up vehicle in registry`
**Connector:** `http-connector`
**Async-before:** `true`

Reads the chosen vehicle from the vehicle registry and stores its value and details on the case for the auto-approval decision and the documents.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${registryBaseUrl}/rpc/lookup_vehicles` |
| Headers | `Content-Type: application/json`, `Accept: application/json` |

Downstream: domain registry (PostgREST), internal lookup of the `vehicles` registry (the engine adds its registry token as `Authorization: Bearer` on `/rpc/`).

## Payload (request body)

```
payload-template: look-up-vehicle.json.ftl
```

```ftl
<#--
  lookup_vehicles payload for Task_GetPrice: the key, by name.
  objectId is held to the shared vin rule by the form schema; it is still
  ?json_string-escaped, as every value in a payload is.
-->
{
  "vin": "${objectId?json_string}"
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.

```json
{
  "objectId": "WP0AB2A91KS123456"
}
```

| Path | Expected |
|---|---|
| `/vin` | `"WP0AB2A91KS123456"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `price` | number | `${S(response).prop('value').numberValue()}` |
| `vehicleMake` | `String` | `${!S(response).hasProp('make') ? '' : S(response).prop('make').stringValue()}` |
| `vehicleModel` | `String` | `${!S(response).hasProp('model') ? '' : S(response).prop('model').stringValue()}` |
| `vehicleYear` | number | `${!S(response).hasProp('year') ? 0 : S(response).prop('year').numberValue()}` |
| `vehicleFuelType` | `String` | `${!S(response).hasProp('fuelType') ? '' : S(response).prop('fuelType').stringValue()}` |
| `vehicleAgeYears` | number | `${!S(response).hasProp('ageYears') ? 0 : S(response).prop('ageYears').numberValue()}` |

## Notes

- The registry is declared in [`data/vehicles.md`](../data/vehicles.md); this call uses its internal lookup, `lookup_vehicles`, which only the engine's token may call.
- The http-connector raises nothing on a non-2xx answer, so `price` has no default: a refused or failed lookup (a VIN not in the registry answers 404 with `{"message": "not_found"}`) has no `value`, and reading it fails the task, which becomes an incident in Cockpit. The other fields keep a default, so a found vehicle with a missing detail still goes on.
- The VIN travels in the JSON body, not the URL: a connector URL holds no query, and PostgREST takes a function's parameters from the query or the body.
