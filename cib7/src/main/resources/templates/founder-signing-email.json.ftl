<#-- mail-send payload for "Send co-founder signing email" (business-registration.bpmn), once
     per co-founder. `founder` holds only the partyId; the name and email are in the case
     record. Without an email it stops, so the case gets an incident. -->
<#assign record = records.get(execution)>
<#assign partyId = founder.prop("partyId").stringValue()>
<#assign party = {}>
<#list (record.additionalFounders)![] as p>
<#if (p.partyId!"") == partyId><#assign party = p></#if>
</#list>
<#if !(party.email?has_content)>
<#stop "No co-founder with partyId " + partyId + " and an email in the case record's additionalFounders">
</#if>
{
  "from": { "email": "process@openregistry.local", "name": "Äriregister" },
  "to": [ { "email": "${(party.email!"")?json_string}", "name": "${(party.name!"")?json_string}" } ],
  "subject": "${documents.text("business-founder-signing-subject", execution)?json_string}",
  "text": "${documents.text("business-founder-signing", execution)?json_string}"
}
