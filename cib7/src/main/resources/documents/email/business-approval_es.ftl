<#--
  Email body: business-approval, Spanish variant of business-approval.ftl. Plain text; the payload
  template templates/business-approval-email.json.ftl puts it into the Mailpit JSON.
-->
<#assign caseRef = execution.processInstanceId>
<#assign regCode = "1" + caseRef?replace("-", "")?substring(0, 7)>
<#assign fullName = (applicantFirstName!"") + " " + (applicantLastName!"")>
<#assign members>
<#list boardMembers.elements() as m>
- ${(m.prop("firstName").stringValue())!""} ${(m.prop("lastName").stringValue())!""} (código personal ${(m.prop("personalCode").stringValue())!""})
</#list>
</#assign>
<#-- shareCapital can surface as a locale-formatted String ("2,500") on some
     engine→FreeMarker paths — same defensive coercion as bcard-extract.ftlh. -->
<#assign rawCapital = (shareCapital!0)>
<#if rawCapital?is_number>
  <#assign capitalNumber = rawCapital>
<#else>
  <#assign capitalNumber = rawCapital?replace(",", "")?replace(" ", "")?replace(" ", "")?replace("$", "")?replace("€", "")?number>
</#if>
<#assign residencyRaw = (applicantResidency!"citizen")>
<#if residencyRaw == "e-resident">
  <#assign residencyLabel = "Residencia electrónica">
<#elseif residencyRaw == "foreign">
  <#assign residencyLabel = "Persona fundadora extranjera">
<#else>
  <#assign residencyLabel = "Ciudadanía estonia">
</#if>
Hola, ${(applicantFirstName!"")} ${(applicantLastName!"")}:

El Registro Mercantil aprobó su OÜ de Estonia. Se adjunta la factura de la
tarifa estatal. Pague el importe indicado y se emitirá el extracto de la
tarjeta B.

Código del Registro Mercantil: ${regCode}
Empresa: ${(companyName!"")}
Capital social: ${capitalNumber?string("0.00")} EUR
Condición de la persona fundadora: ${residencyLabel}
Miembros de la junta directiva:
${members}
Decisión: ${((autoDecision!"")=="approve")?then("tabla de decisión automatizada (DMN)", "revisión manual del Registro Mercantil")}

Pague la tarifa estatal aquí:
${frontendBaseUrl}/pay/${links.payment(execution)}

Cuando se reciba el pago, el extracto de la tarjeta B estará disponible en
la página “Mis trámites” del portal.

Atentamente,
Äriregister POC

<#include "/email/_footer.ftl">
