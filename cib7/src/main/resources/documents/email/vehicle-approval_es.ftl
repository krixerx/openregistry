<#--
  Email body: vehicle-approval, Spanish variant of vehicle-approval.ftl. Plain text; the payload
  template templates/approval-email.json.ftl puts it into the Mailpit JSON.
-->
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign payUrl = frontendBaseUrl + "/pay/" + links.payment(execution)>
<#-- price can surface as a locale-formatted String ("38,000") on some
     engine→FreeMarker paths — same defensive coercion as approval-pdf. -->
<#assign rawPrice = (price!0)>
<#if rawPrice?is_number>
  <#assign vehicleValue = rawPrice>
<#else>
  <#assign vehicleValue = rawPrice?replace(",", "")?replace(" ", "")?replace(" ", "")?replace("$", "")?replace("€", "")?number>
</#if>
Hola, ${record.firstName!""}:

Transpordiamet aprobó su registro de vehículo. Se adjunta la factura de la
tarifa estatal: pague el importe indicado para completar el registro.
Cuando se reciba el pago, se emitirá su certificado de registro del
vehículo (tehniline pass).

Titular: ${fullName}
Código del vehículo: ${objectId!""}
Valor del vehículo: €${vehicleValue?string("0.00")}

Pague la tarifa estatal aquí:
${payUrl}

Atentamente,
Transpordiamet

<#include "/email/_footer.ftl">
