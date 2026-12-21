<#--
  mail-send payload (Patchbay integration, v1) for the "Send co-owner signing email"
  service task inside SubProcess_OwnerConfirmations in
  vehicle-registration.bpmn.

  Scope: this template runs inside one multi-instance subprocess iteration.
  The per-iteration element variable `owner` is a SpinJsonNode holding only
  the partyId (the fact Task_LoadApplicationFacts read from the case record).
  The co-owner's name and email are the entry of the record's
  additionalOwners list with the same partyId. With no such entry, or one
  without an email, the template stops before sending, so the case gets an
  incident instead of a mail to an empty address.

  The confirmation token is minted by links.consent(execution, "owner", partyId)
  in the body document and never stored: an HMAC over case, party,
  consentRound and expiry (docs/security.md rule 3).

  The body is the pack document documents/email/vehicle-owner-signing.ftl;
  the subject is documents/email/vehicle-owner-signing-subject.ftl.
-->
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
