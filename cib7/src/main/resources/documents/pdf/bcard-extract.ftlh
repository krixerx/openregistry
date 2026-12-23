<#--
  PDF document: bcard-extract, rendered to PDF by pdf-renderer through the payload
  template templates/bcard-pdf.json.ftl. Layout and house style come from
  /_brand.ftlh; values are HTML-escaped automatically (.ftlh).
-->
<#import "/_brand.ftlh" as b>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
<#assign reference = execution.processInstanceId>
<#assign capitalNumber = record.shareCapital!0>
<#assign hasFounders = ((record.additionalFounders)![])?size gt 0>
<#assign residencyRaw = (record.applicantResidency!"citizen")>
<#if residencyRaw == "e-resident">
  <#assign residencyLabel = "E-resident">
  <#assign residencyAlso = "Residencia electrónica">
<#elseif residencyRaw == "foreign">
  <#assign residencyLabel = "Foreign founder">
  <#assign residencyAlso = "Persona fundadora extranjera">
<#else>
  <#assign residencyLabel = "Estonian citizen">
  <#assign residencyAlso = "Ciudadanía estonia">
</#if>
<@b.page title="B-card extract" accent="#0b6e4f"
  also="es" alsoIssuedThrough="Emitido mediante">
  <div class="border">
    <div class="header">
      <div>
        <h1>B-card extract (B-kaart)<@b.also "Extracto de la tarjeta B (B-kaart)" /></h1>
        <div class="org">Äriregister &mdash; Estonian Business Register<@b.also "Registro Mercantil de Estonia" /></div>
      </div>
      <div class="meta">
        Registration code<@b.also "Código de registro" />
        <strong class="code">${certificateNumber}</strong>
      </div>
    </div>

    <p class="lead">
      The Estonian Business Register confirms that the company identified
      below is entered in the register as an osaühing (private limited
      company) with the share capital and management board listed.
      <@b.also "El Registro Mercantil de Estonia confirma que la empresa identificada a continuación está inscrita en el registro como osaühing (sociedad de responsabilidad limitada), con el capital social y la junta directiva que se indican." />
    </p>

    <h2>Company<@b.also "Empresa" /></h2>
    <table>
      <tr><th>Name<@b.also "Nombre" /></th><td>${(record.companyName!"")}</td></tr>
      <tr><th>Form<@b.also "Forma jurídica" /></th><td>Osaühing (OÜ)</td></tr>
      <tr><th>Share capital<@b.also "Capital social" /></th><td>&euro;${capitalNumber?string("0.00")}</td></tr>
    </table>

    <h2>Management board<@b.also "Junta directiva" /></h2>
    <ul class="party-list">
      <#list (record.boardMembers)![] as m>
        <li>${(m.firstName!"")} ${(m.lastName!"")}
            <span class="muted">(isikukood<@b.also "código personal" true /> ${(m.personalCode!"")})</span></li>
      </#list>
    </ul>

    <h2>Founder<#if hasFounders>s</#if><@b.also hasFounders?then("Personas fundadoras", "Persona fundadora") /></h2>
    <ul class="party-list">
      <li>${fullName}
          <span class="muted">&middot; applicant &middot; ${residencyLabel}<@b.also "solicitante · "+residencyAlso true /></span></li>
      <#if hasFounders>
        <#list (record.additionalFounders)![] as f>
          <li>${f.name!""}</li>
        </#list>
      </#if>
    </ul>

    <div class="stamp">
      <div>Issued by: <span class="ref">Äriregister</span><@b.also "Emitido por" /></div>
      <div>Process instance: <span class="ref">${reference}</span><@b.also "Instancia del proceso" /></div>
    </div>
  </div>
  <@b.verification token=certificateToken number=certificateNumber
    issuedOn=certificateIssuedOn?date("yyyy-MM-dd")?string("dd/MM/yyyy")
    seed=execution.processInstanceId colour="#16294a"
    heading="Check this extract"
    instruction="Scan the code, then compare the details on the page with this extract."
    addressLabel="The page opens at" numberLabel="Registration code"
    issuedOnLabel="Issued on"
    also={
      "heading": "Verifique este extracto",
      "instruction": "Escanee el código y compare los datos de la página con los de este extracto.",
      "addressLabel": "La página se abre en",
      "numberLabel": "Código de registro",
      "issuedOnLabel": "Fecha de emisión"
    } />
</@b.page>
