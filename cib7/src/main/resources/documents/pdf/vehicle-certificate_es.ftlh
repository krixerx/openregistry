<#import "/_brand.ftlh" as b>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign hasCoOwners = ((record.additionalOwners)![])?size gt 0>
<#assign rawPrice = (price!0)>
<#if rawPrice?is_number>
  <#assign vehicleValue = rawPrice>
<#else>
  <#assign vehicleValue = rawPrice?replace(",", "")?replace(" ", "")?replace(" ", "")?replace("$", "")?replace("€", "")?number>
</#if>
<@b.page title="Certificado de registro del vehículo" accent="#003c7a" issuedThrough="Emitido mediante">
  <div class="border">
    <div class="header">
      <div>
        <h1>Certificado de registro del vehículo</h1>
        <div class="org">Autoridad de Transporte de Estonia (Transpordiamet)</div>
      </div>
      <div class="meta">
        N.º de certificado
        <strong class="code">${certificateNumber}</strong>
      </div>
    </div>

    <p class="lead">
      Se certifica que el vehículo identificado a continuación está inscrito
      en el Registro de Tráfico de Estonia a nombre de su titular.
    </p>

    <h2>Vehículo</h2>
    <table>
      <tr><th>Marca y modelo</th><td>${(vehicleMake!"")} ${(vehicleModel!"")}</td></tr>
      <tr><th>Año de fabricación</th><td>${(vehicleYear!0)}</td></tr>
      <tr><th>Tipo de combustible</th><td><#if vehicleFuelType?has_content>${vehicleFuelType}<#else>&mdash;</#if></td></tr>
      <tr><th>VIN</th><td>${(objectId!"")}</td></tr>
      <tr><th>Valor declarado</th><td>&euro;${vehicleValue?string("0.00")}</td></tr>
    </table>

    <h2>Titular</h2>
    <table>
      <tr><th>Nombre completo</th><td>${fullName}</td></tr>
      <tr><th>Edad</th><td>${(record.age!0)}</td></tr>
    </table>

    <#if hasCoOwners>
    <h2>Cotitulares</h2>
    <ul class="party-list">
      <#list (record.additionalOwners)![] as coOwner>
        <li>${coOwner.name!""}</li>
      </#list>
    </ul>
    </#if>

    <div class="stamp">
      <div>Iniciado por: <span class="ref">${(initiator!"desconocido")}</span></div>
      <div>Instancia del proceso: <span class="ref">${execution.processInstanceId}</span></div>
    </div>
  </div>
  <@b.verification token=certificateToken number=certificateNumber
    issuedOn=certificateIssuedOn?date("yyyy-MM-dd")?string("dd/MM/yyyy")
    seed=execution.processInstanceId colour="#1f6b45"
    heading="Verifique este certificado"
    instruction="Escanee el código y compare los datos de la página con los de este certificado."
    addressLabel="La página se abre en" numberLabel="Número de certificado"
    issuedOnLabel="Fecha de emisión" />
</@b.page>
