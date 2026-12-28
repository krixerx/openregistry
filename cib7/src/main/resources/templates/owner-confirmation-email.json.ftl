<#-- mail-send payload for "Send co-owner signing email" (vehicle-registration.bpmn), once per
     co-owner. `owner` holds only the partyId; the name and email are in the case record.
     Without an email it stops, so the case gets an incident. -->
<#assign record = records.get(execution)>
<#assign partyId = owner.prop("partyId").stringValue()>
<#assign party = {}>
<#list (record.additionalOwners)![] as p>
<#if (p.partyId!"") == partyId><#assign party = p></#if>
</#list>
<#if !(party.email?has_content)>
<#stop "No co-owner with partyId " + partyId + " and an email in the case record's additionalOwners">
</#if>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${(party.email!"")?json_string}", "name": "${(party.name!"")?json_string}" } ],
  "subject": "${documents.text("vehicle-owner-signing-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-owner-signing", execution)?json_string}"
}
