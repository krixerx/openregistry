<#import "/_brand.ftlh" as b>
<#assign fullName = (applicantFirstName!"") + " " + (applicantLastName!"")>
<#assign reference = execution.processInstanceId>
<#assign regCode = "1" + reference?replace("-", "")?substring(0, 7)>
<#assign rawCapital = (shareCapital!0)>
<#if rawCapital?is_number>
  <#assign capitalNumber = rawCapital>
<#else>
  <#assign capitalNumber = rawCapital?replace(",", "")?replace(" ", "")?replace(" ", "")?replace("$", "")?replace("€", "")?number>
</#if>
<#assign hasFounders = additionalFounders?? && additionalFounders.elements()?size gt 0>
<#assign residencyRaw = (applicantResidency!"citizen")>
<#if residencyRaw == "e-resident">
  <#assign residencyLabel = "Residencia electrónica">
<#elseif residencyRaw == "foreign">
  <#assign residencyLabel = "Persona fundadora extranjera">
<#else>
  <#assign residencyLabel = "Ciudadanía estonia">
</#if>
<@b.page title="Extracto de la tarjeta B" accent="#0b6e4f" issuedThrough="Emitido mediante">
  <div class="border">
    <div class="header">
      <div>
        <h1>Extracto de la tarjeta B (B-kaart)</h1>
        <div class="org">Registro Mercantil de Estonia (Äriregister)</div>
      </div>
      <div class="meta">
        Código de registro
        <strong class="code">${regCode}</strong>
      </div>
    </div>

    <p class="lead">
      El Registro Mercantil de Estonia confirma que la empresa identificada a
      continuación está inscrita en el registro como osaühing (sociedad de
      responsabilidad limitada), con el capital social y la junta directiva
      que se indican.
    </p>

    <h2>Empresa</h2>
    <table>
      <tr><th>Nombre</th><td>${(companyName!"")}</td></tr>
      <tr><th>Forma jurídica</th><td>Osaühing (OÜ)</td></tr>
      <tr><th>Capital social</th><td>&euro;${capitalNumber?string("0.00")}</td></tr>
    </table>

    <h2>Junta directiva</h2>
    <ul class="party-list">
      <#list boardMembers.elements() as m>
        <li>${((m.prop("firstName").stringValue())!"")} ${((m.prop("lastName").stringValue())!"")}
            <span class="muted">(código personal ${((m.prop("personalCode").stringValue())!"")})</span></li>
      </#list>
    </ul>

    <h2><#if hasFounders>Personas fundadoras<#else>Persona fundadora</#if></h2>
    <ul class="party-list">
      <li>${fullName}
          <span class="muted">&middot; solicitante &middot; ${residencyLabel}</span></li>
      <#if hasFounders>
        <#list additionalFounders.elements() as f>
          <li>${f.prop("name").stringValue()}</li>
        </#list>
      </#if>
    </ul>

    <div class="stamp">
      <div>Emitido por: <span class="ref">Äriregister POC</span></div>
      <div>Instancia del proceso: <span class="ref">${reference}</span></div>
    </div>
  </div>
</@b.page>
