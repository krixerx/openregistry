<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign payUrl = frontendBaseUrl + "/pay/" + links.payment(execution)>
Hola, ${record.firstName!""}:

Transpordiamet aprobó su registro de vehículo. Pague la tarifa estatal para
completar el registro. Cuando se reciba el pago, se emitirá su certificado
de registro del vehículo (tehniline pass).

Titular: ${fullName}
Código del vehículo: ${objectId!""}
Valor del vehículo: €${price?string("0.00")}

Pague la tarifa estatal aquí:
${payUrl}

Descargue la factura de la tarifa estatal aquí:
${frontendBaseUrl}/invoice/${links.invoice(execution)}

Atentamente,
Transpordiamet

<#include "/email/_footer.ftl">
