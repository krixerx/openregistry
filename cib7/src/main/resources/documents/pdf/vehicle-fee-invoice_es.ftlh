<#import "/_brand.ftlh" as b>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign rawPrice = (price!0)>
<#if rawPrice?is_number>
  <#assign vehicleValue = rawPrice>
<#else>
  <#assign vehicleValue = rawPrice?replace(",", "")?replace(" ", "")?replace(" ", "")?replace("$", "")?replace("€", "")?number>
</#if>
<#assign fee = stateFee>
<#assign reference = execution.processInstanceId>
<@b.page title="Factura de la tarifa estatal" accent="#003c7a" issuedThrough="Emitido mediante">
  <div class="header rule">
    <div>
      <h1>Factura de la tarifa estatal</h1>
      <div class="org">Autoridad de Transporte de Estonia (Transpordiamet)</div>
    </div>
    <div class="meta">
      Factura: <strong>SF-${reference?substring(0, 8)?upper_case}</strong><br/>
      Servicio: Registro del vehículo<br/>
      Estado: <strong>Pendiente de pago</strong>
    </div>
  </div>

  <h2>Titular</h2>
  <table>
    <tr><th>Nombre completo</th><td>${fullName}</td></tr>
    <tr><th>Edad</th><td>${(record.age!0)}</td></tr>
    <tr><th>Correo electrónico</th><td><#if (record.applicantEmail!"")?has_content>${record.applicantEmail}<#else>&mdash;</#if></td></tr>
  </table>

  <h2>Vehículo</h2>
  <table>
    <tr><th>Marca y modelo</th><td>${(vehicleMake!"")} ${(vehicleModel!"")}</td></tr>
    <tr><th>Año</th><td>${(vehicleYear!0)} <#if (vehicleAgeYears!0) gt 0>(antigüedad en años: ${vehicleAgeYears})</#if></td></tr>
    <tr><th>Tipo de combustible</th><td><#if vehicleFuelType?has_content>${vehicleFuelType}<#else>&mdash;</#if></td></tr>
    <tr><th>VIN</th><td>${(objectId!"")}</td></tr>
    <tr><th>Valor declarado</th><td>&euro;${vehicleValue?string("0.00")}</td></tr>
  </table>

  <h2>Datos de pago</h2>
  <table>
    <tr><th>Beneficiario</th><td>Transpordiamet</td></tr>
    <tr><th>IBAN</th><td>EE89 3300 3334 1110 3007</td></tr>
    <tr><th>Número de referencia</th><td>${reference}</td></tr>
  </table>

  <div class="amount-due">
    Monto a pagar
    <strong>&euro;${fee?string("0.00")}</strong>
  </div>

  <div class="footer">
    Documento generado automáticamente: no requiere firma. Instancia del proceso: ${reference}.
  </div>
</@b.page>
