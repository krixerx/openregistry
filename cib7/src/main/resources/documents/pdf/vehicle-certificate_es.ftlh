<#import "/_brand.ftlh" as b>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign hasCoOwners = ((record.additionalOwners)![])?size gt 0>
<#assign rawPrice = (price!0)>
<#if rawPrice?is_number>
  <#assign vehicleValue = rawPrice>
<#else>
  <#assign vehicleValue = rawPrice?replace(",", "")?replace(" ", "")?replace(" ", "")?replace("$", "")?replace("€", "")?number>
</#if>
<@b.page title="Certificado de registro del vehículo" accent="#003c7a" issuedThrough="Emitido mediante"
  also="en" alsoIssuedThrough="Issued through">
  <div class="border">
    <div class="header">
      <div>
        <h1>Certificado de registro del vehículo<@b.also "Vehicle Registration Certificate" /></h1>
        <div class="org">Autoridad de Transporte de Estonia (Transpordiamet)<@b.also "Estonian Transport Authority" /></div>
      </div>
      <div class="meta">
        N.º de certificado<@b.also "Certificate no." />
        <strong class="code">${certificateNumber}</strong>
      </div>
    </div>

    <p class="lead">
      Se certifica que el vehículo identificado a continuación está inscrito
      en el Registro de Tráfico de Estonia a nombre de su titular.
      <@b.also "This certifies that the vehicle identified below has been entered in the Estonian Traffic Register in the name of the registered owner." />
    </p>

    <h2>Vehículo<@b.also "Vehicle" /></h2>
    <table>
      <tr><th>Marca y modelo<@b.also "Make & model" /></th><td>${(vehicleMake!"")} ${(vehicleModel!"")}</td></tr>
      <tr><th>Año de fabricación<@b.also "Year of make" /></th><td>${(vehicleYear!0)}</td></tr>
      <tr><th>Tipo de combustible<@b.also "Fuel type" /></th><td><#if vehicleFuelType?has_content>${vehicleFuelType}<#else>&mdash;</#if></td></tr>
      <tr><th>VIN</th><td>${(objectId!"")}</td></tr>
      <tr><th>Valor declarado<@b.also "Declared value" /></th><td>&euro;${vehicleValue?string("0.00")}</td></tr>
    </table>

    <h2>Titular<@b.also "Registered owner" /></h2>
    <table>
      <tr><th>Nombre completo<@b.also "Full name" /></th><td>${fullName}</td></tr>
      <tr><th>Edad<@b.also "Age" /></th><td>${(record.age!0)}</td></tr>
    </table>

    <#if hasCoOwners>
    <h2>Cotitulares<@b.also "Co-owners" /></h2>
    <ul class="party-list">
      <#list (record.additionalOwners)![] as coOwner>
        <li>${coOwner.name!""}</li>
      </#list>
    </ul>
    </#if>

    <div class="stamp">
      <div>Iniciado por: <span class="ref">${(initiator!"desconocido")}</span><@b.also "Initiator" /></div>
      <div>Instancia del proceso: <span class="ref">${execution.processInstanceId}</span><@b.also "Process instance" /></div>
    </div>
  </div>
  <@b.verification token=certificateToken number=certificateNumber
    issuedOn=certificateIssuedOn?date("yyyy-MM-dd")?string("dd/MM/yyyy")
    seed=execution.processInstanceId colour="#1f6b45"
    heading="Verifique este certificado"
    instruction="Escanee el código y compare los datos de la página con los de este certificado."
    addressLabel="La página se abre en" numberLabel="Número de certificado"
    issuedOnLabel="Fecha de emisión"
    also={
      "heading": "Check this certificate",
      "instruction": "Scan the code, then compare the details on the page with this certificate.",
      "addressLabel": "The page opens at",
      "numberLabel": "Certificate number",
      "issuedOnLabel": "Issued on"
    } />
</@b.page>
