<#assign caseRef = execution.processInstanceId>
<#assign regCode = "1" + caseRef?replace("-", "")?substring(0, 7)>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
<#assign members>
<#list (record.boardMembers)![] as m>
- ${m.firstName!""} ${m.lastName!""} (código personal ${m.personalCode!""})
</#list>
</#assign>
<#assign capitalNumber = record.shareCapital!0>
<#assign residencyRaw = (record.applicantResidency!"citizen")>
<#if residencyRaw == "e-resident">
  <#assign residencyLabel = "Residencia electrónica">
<#elseif residencyRaw == "foreign">
  <#assign residencyLabel = "Persona fundadora extranjera">
<#else>
  <#assign residencyLabel = "Ciudadanía estonia">
</#if>
Hola, ${(record.applicantFirstName!"")} ${(record.applicantLastName!"")}:

El Registro Mercantil aprobó su OÜ de Estonia. Pague la tarifa estatal y se
emitirá el extracto de la tarjeta B.

Código del Registro Mercantil: ${regCode}
Empresa: ${(record.companyName!"")}
Capital social: ${capitalNumber?string("0.00")} EUR
Condición de la persona fundadora: ${residencyLabel}
Miembros de la junta directiva:
${members}
Decisión: ${((autoDecision!"")=="approve")?then("tabla de decisión automatizada (DMN)", "revisión manual del Registro Mercantil")}

Pague la tarifa estatal aquí:
${frontendBaseUrl}/pay/${links.payment(execution)}

Descargue la factura de la tarifa estatal aquí:
${frontendBaseUrl}/invoice/${links.invoice(execution)}

Cuando se reciba el pago, el extracto de la tarjeta B estará disponible en
la página “Mis trámites” del portal.

Atentamente,
Äriregister

<#include "/email/_footer.ftl">
