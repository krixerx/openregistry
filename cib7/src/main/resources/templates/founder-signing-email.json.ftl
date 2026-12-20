<#--
  mail-send payload (Patchbay integration, v1) for the "Send co-founder signing email"
  service task inside SubProcess_FounderSignatures in
  business-registration.bpmn.

  Scope: this template runs inside one multi-instance subprocess iteration.
  The per-iteration element variable `founder` is a SpinJsonNode holding only
  the partyId (the fact Task_LoadApplicationFacts read from the case record).
  The co-founder's name and email are the entry of the record's
  additionalFounders list with the same partyId. With no such entry, or one
  without an email, the template stops before sending, so the case gets an
  incident instead of a mail to an empty address.

  The signing token is minted by links.consent(execution, "founder", partyId) in
  the body document and never stored: an HMAC over case, party, consentRound
  and expiry (docs/security.md rule 3).

  The body is the pack document documents/email/business-founder-signing.ftl;
  the subject is documents/email/business-founder-signing-subject.ftl.
-->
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
