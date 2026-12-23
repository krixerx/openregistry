<#--
  PDF document: vehicle-certificate, rendered to PDF by pdf-renderer through the payload
  template templates/certificate-pdf.json.ftl. Layout and house style come from
  /_brand.ftlh; values are HTML-escaped automatically (.ftlh).
-->
<#import "/_brand.ftlh" as b>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign hasCoOwners = ((record.additionalOwners)![])?size gt 0>
<#-- Same defensive coercion as vehicle-fee-invoice.ftlh — see the
     comment there for the rationale. -->
<#assign rawPrice = (price!0)>
<#if rawPrice?is_number>
  <#assign vehicleValue = rawPrice>
<#else>
  <#assign vehicleValue = rawPrice?replace(",", "")?replace(" ", "")?replace(" ", "")?replace("$", "")?replace("€", "")?number>
</#if>
<@b.page title="Vehicle Registration Certificate" accent="#003c7a"
  also="es" alsoIssuedThrough="Emitido mediante">
  <div class="border">
    <div class="header">
      <div>
        <h1>Vehicle Registration Certificate<@b.also "Certificado de registro del vehículo" /></h1>
        <div class="org">Transpordiamet &mdash; Estonian Transport Authority<@b.also "Autoridad de Transporte de Estonia" /></div>
      </div>
      <div class="meta">
        Certificate no.<@b.also "N.º de certificado" />
        <strong class="code">${certificateNumber}</strong>
      </div>
    </div>

    <p class="lead">
      This certifies that the vehicle identified below has been entered in
      the Estonian Traffic Register in the name of the registered owner.
      <@b.also "Se certifica que el vehículo identificado a continuación está inscrito en el Registro de Tráfico de Estonia a nombre de su titular." />
    </p>

    <h2>Vehicle<@b.also "Vehículo" /></h2>
    <table>
      <tr><th>Make &amp; model<@b.also "Marca y modelo" /></th><td>${(vehicleMake!"")} ${(vehicleModel!"")}</td></tr>
      <tr><th>Year of make<@b.also "Año de fabricación" /></th><td>${(vehicleYear!0)}</td></tr>
      <tr><th>Fuel type<@b.also "Tipo de combustible" /></th><td><#if vehicleFuelType?has_content>${vehicleFuelType}<#else>&mdash;</#if></td></tr>
      <tr><th>VIN</th><td>${(objectId!"")}</td></tr>
      <tr><th>Declared value<@b.also "Valor declarado" /></th><td>&euro;${vehicleValue?string("0.00")}</td></tr>
    </table>

    <h2>Registered owner<@b.also "Titular" /></h2>
    <table>
      <tr><th>Full name<@b.also "Nombre completo" /></th><td>${fullName}</td></tr>
      <tr><th>Age<@b.also "Edad" /></th><td>${(record.age!0)}</td></tr>
    </table>

    <#if hasCoOwners>
    <h2>Co-owners<@b.also "Cotitulares" /></h2>
    <ul class="party-list">
      <#list (record.additionalOwners)![] as coOwner>
        <li>${coOwner.name!""}</li>
      </#list>
    </ul>
    </#if>

    <div class="stamp">
      <div>Initiator: <span class="ref">${(initiator!"unknown")}</span><@b.also "Iniciado por" /></div>
      <div>Process instance: <span class="ref">${execution.processInstanceId}</span><@b.also "Instancia del proceso" /></div>
    </div>
  </div>
  <@b.verification token=certificateToken number=certificateNumber
    issuedOn=certificateIssuedOn?date("yyyy-MM-dd")?string("dd/MM/yyyy")
    seed=execution.processInstanceId colour="#1f6b45"
    heading="Check this certificate"
    instruction="Scan the code, then compare the details on the page with this certificate."
    addressLabel="The page opens at" numberLabel="Certificate number"
    issuedOnLabel="Issued on"
    also={
      "heading": "Verifique este certificado",
      "instruction": "Escanee el código y compare los datos de la página con los de este certificado.",
      "addressLabel": "La página se abre en",
      "numberLabel": "Número de certificado",
      "issuedOnLabel": "Fecha de emisión"
    } />
</@b.page>
