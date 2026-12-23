<#import "/_brand.ftlh" as b>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
<#assign reference = execution.processInstanceId>
<#assign capitalNumber = record.shareCapital!0>
<#assign hasFounders = ((record.additionalFounders)![])?size gt 0>
<#assign residencyRaw = (record.applicantResidency!"citizen")>
<#if residencyRaw == "e-resident">
  <#assign residencyLabel = "Residencia electrónica">
  <#assign residencyAlso = "E-resident">
<#elseif residencyRaw == "foreign">
  <#assign residencyLabel = "Persona fundadora extranjera">
  <#assign residencyAlso = "Foreign founder">
<#else>
  <#assign residencyLabel = "Ciudadanía estonia">
  <#assign residencyAlso = "Estonian citizen">
</#if>
<@b.page title="Extracto de la tarjeta B" accent="#0b6e4f" issuedThrough="Emitido mediante"
  also="en" alsoIssuedThrough="Issued through">
  <div class="border">
    <div class="header">
      <div>
        <h1>Extracto de la tarjeta B (B-kaart)<@b.also "B-card extract (B-kaart)" /></h1>
        <div class="org">Registro Mercantil de Estonia (Äriregister)<@b.also "Estonian Business Register" /></div>
      </div>
      <div class="meta">
        Código de registro<@b.also "Registration code" />
        <strong class="code">${certificateNumber}</strong>
      </div>
    </div>

    <p class="lead">
      El Registro Mercantil de Estonia confirma que la empresa identificada a
      continuación está inscrita en el registro como osaühing (sociedad de
      responsabilidad limitada), con el capital social y la junta directiva
      que se indican.
      <@b.also "The Estonian Business Register confirms that the company identified below is entered in the register as an osaühing (private limited company) with the share capital and management board listed." />
    </p>

    <h2>Empresa<@b.also "Company" /></h2>
    <table>
      <tr><th>Nombre<@b.also "Name" /></th><td>${(record.companyName!"")}</td></tr>
      <tr><th>Forma jurídica<@b.also "Form" /></th><td>Osaühing (OÜ)</td></tr>
      <tr><th>Capital social<@b.also "Share capital" /></th><td>&euro;${capitalNumber?string("0.00")}</td></tr>
    </table>

    <h2>Junta directiva<@b.also "Management board" /></h2>
    <ul class="party-list">
      <#list (record.boardMembers)![] as m>
        <li>${(m.firstName!"")} ${(m.lastName!"")}
            <span class="muted">(código personal<@b.also "isikukood" true /> ${(m.personalCode!"")})</span></li>
      </#list>
    </ul>

    <h2><#if hasFounders>Personas fundadoras<#else>Persona fundadora</#if><@b.also hasFounders?then("Founders", "Founder") /></h2>
    <ul class="party-list">
      <li>${fullName}
          <span class="muted">&middot; solicitante &middot; ${residencyLabel}<@b.also "applicant · "+residencyAlso true /></span></li>
      <#if hasFounders>
        <#list (record.additionalFounders)![] as f>
          <li>${f.name!""}</li>
        </#list>
      </#if>
    </ul>

    <div class="stamp">
      <div>Emitido por: <span class="ref">Äriregister</span><@b.also "Issued by" /></div>
      <div>Instancia del proceso: <span class="ref">${reference}</span><@b.also "Process instance" /></div>
    </div>
  </div>
  <@b.verification token=certificateToken number=certificateNumber
    issuedOn=certificateIssuedOn?date("yyyy-MM-dd")?string("dd/MM/yyyy")
    seed=execution.processInstanceId colour="#16294a"
    heading="Verifique este extracto"
    instruction="Escanee el código y compare los datos de la página con los de este extracto."
    addressLabel="La página se abre en" numberLabel="Código de registro"
    issuedOnLabel="Fecha de emisión"
    also={
      "heading": "Check this extract",
      "instruction": "Scan the code, then compare the details on the page with this extract.",
      "addressLabel": "The page opens at",
      "numberLabel": "Registration code",
      "issuedOnLabel": "Issued on"
    } />
</@b.page>
