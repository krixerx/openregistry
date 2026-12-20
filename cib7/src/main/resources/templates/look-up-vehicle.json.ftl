<#--
  lookup_vehicles payload for Task_GetPrice: the key, by name.
  objectId is held to the shared vin rule by the form schema; it is still
  ?json_string-escaped, as every value in a payload is.
-->
{
  "vin": "${objectId?json_string}"
}
