<#import "/_brand.ftlh" as b>
<#assign fullName = (applicantFirstName!"") + " " + (applicantLastName!"")>
<#assign reference = execution.processInstanceId>
<#assign regCode = "1" + reference?replace("-", "")?substring(0, 7)>
<#assign fee = stateFee>
<#assign rawCapital = (shareCapital!0)>
<#if rawCapital?is_number>
  <#assign capitalNumber = rawCapital>
<#else>
  <#assign capitalNumber = rawCapital?replace(",", "")?replace(" ", "")?replace(" ", "")?replace("$", "")?replace("€", "")?number>
</#if>
<@b.page title="Factura de la tarifa estatal" accent="#0b6e4f" issuedThrough="Emitido mediante">
  <div class="header rule">
    <div>
      <h1>Factura de la tarifa estatal</h1>
      <div class="org">Registro Mercantil de Estonia (Äriregister)</div>
    </div>
    <div class="meta">
      Factura: <strong>RF-${reference?substring(0, 8)?upper_case}</strong><br/>
      Servicio: Registro de una OÜ (vía rápida)<br/>
      Estado: <strong>Pendiente de pago</strong>
    </div>
  </div>

  <h2>Persona fundadora</h2>
  <table>
    <tr><th>Nombre completo</th><td>${fullName}</td></tr>
    <tr><th>Correo electrónico</th><td><#if applicantEmail?has_content>${applicantEmail}<#else>&mdash;</#if></td></tr>
  </table>

  <h2>Empresa</h2>
  <table>
    <tr><th>Nombre de la empresa</th><td>${(companyName!"")}</td></tr>
    <tr><th>Código de registro</th><td>${regCode}</td></tr>
    <tr><th>Capital social</th><td>&euro;${capitalNumber?string("0.00")}</td></tr>
  </table>

  <h2>Datos de pago</h2>
  <table>
    <tr><th>Beneficiario</th><td>Äriregister (Justiitsministeerium)</td></tr>
    <tr><th>IBAN</th><td>EE76 1010 2200 2401 4115</td></tr>
    <tr><th>Número de referencia</th><td>${reference}</td></tr>
  </table>

  <div class="amount-due">
    Monto a pagar
    <strong>&euro;${fee?string("0.00")}</strong>
  </div>

  <div class="footer">
    Documento generado automáticamente. Documento de prueba de concepto (POC): no requiere firma. Instancia del proceso: ${reference}.
  </div>
</@b.page>
