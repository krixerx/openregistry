<#--
  Email body: business-sendback, Spanish variant of business-sendback.ftl. Plain text; the payload
  template templates/business-sendback-email.json.ftl puts it into the Mailpit JSON.
-->
<#assign toEmail = ((record.applicantEmail!"")?contains("@"))?then(record.applicantEmail, (initiator!"applicant") + "@openregistry.local")>
Hola, ${(record.applicantFirstName!"")} ${(record.applicantLastName!"")}:

La persona revisora del Registro Mercantil devolvió para correcciones su
registro de la OÜ de Estonia “${(record.companyName!"")}”.

Motivo: ${(sendBackReason!"")}

Abra el portal en ${(frontendBaseUrl!"http://localhost:3000")} y actualice
sus datos de constitución. El motivo de la devolución aparecerá en la parte
superior del formulario.

Atentamente,
Äriregister

<#include "/email/_footer.ftl">
