<#--
  Shared layout for every PDF document of this pack: the page skeleton, the
  house style and the brand bar (the pack's logo and portal name from
  branding/, as `brand`). A document imports it and wraps its body:

    <#import "/_brand.ftlh" as b>
    <@b.page title="Vehicle Registration Certificate" accent="#003c7a"> … </@b.page>

  `accent` is the issuing authority's colour; it defaults to the brand's
  primary colour. `issuedThrough` is the brand bar's words before the portal
  name, which a document's `_<lang>` variant passes translated. `lang` and
  `dir` come from `caseLanguage`, the language the document is rendered in.
  Classes a document may use: border, header (rule), org, meta, code, lead,
  party-list, muted, amount-due, stamp, ref, footer.
  `verification` is the block a certificate ends with, so that anyone can check
  it: QR code, portal address, number, issue date and rosette. Its texts have no
  defaults, so a variant cannot print another language's by omission:

    <@b.verification token=certificateToken number=certificateNumber
      issuedOn=certificateIssuedOn seed=execution.processInstanceId colour="#16294a"
      heading="Check this certificate"
      instruction="Scan the code, then compare the details on the page with this paper."
      addressLabel="The page opens at" numberLabel="Certificate number"
      issuedOnLabel="Issued on" />

  A document in two languages names the second one in `page also="es"`, with
  `alsoIssuedThrough`, prints <@b.also "…" /> after each text (`inline=true`
  within a line) and passes `verification` its five texts as the hash `also`.

  `seed` is the case number, or the process instance id when there is none;
  `colour` is the service category's colour. No text may call the rosette proof.
  Rendered by the engine's `documents` bean (DocumentRenderer); values are
  HTML-escaped automatically.
-->
<#macro also text inline=false><#if inline> <span class="also-inline" lang="${alsoLang}">/ ${text}</span><#else><span class="also" lang="${alsoLang}">${text}</span></#if></#macro>
<#macro page title accent=brand.primary issuedThrough="Issued through" also="" alsoIssuedThrough="">
<#if also?has_content><#assign alsoLang = also></#if>
<!doctype html>
<html lang="${caseLanguage}"<#if caseLanguage == "ar"> dir="rtl"</#if>>
<head>
  <meta charset="utf-8" />
  <title>${title}</title>
  <style>
    :root { --accent: ${accent}; }
    body { font-family: -apple-system, Segoe UI, Roboto, sans-serif; margin: 2.5rem; color: #1a1a1a; }
    .brandbar { display: flex; align-items: center; gap: 0.6rem; margin-bottom: 1.5rem; color: #555; font-size: 0.8rem; }
    .brandbar img { height: 28px; width: auto; }
    .border { border: 2px solid var(--accent); padding: 2.5rem 2.5rem 2rem; border-radius: 6px; }
    .header { display: flex; justify-content: space-between; align-items: flex-start; border-bottom: 1px solid #ddd; padding-bottom: 1rem; margin-bottom: 1.5rem; }
    .header.rule { border-bottom: 3px solid var(--accent); margin-bottom: 2rem; }
    .header h1 { color: var(--accent); margin: 0 0 0.25rem 0; font-size: 1.5rem; }
    .org { color: #555; font-size: 0.85rem; }
    .meta { text-align: right; color: #555; font-size: 0.85rem; }
    .meta strong { color: #1a1a1a; }
    .meta .code { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; color: var(--accent); font-size: 1.05rem; display: block; }
    .lead { font-size: 0.95rem; line-height: 1.5; margin-top: 0; }
    h2 { color: var(--accent); margin-top: 1.5rem; margin-bottom: 0.4rem; font-size: 0.95rem; text-transform: uppercase; letter-spacing: 0.05em; }
    table { border-collapse: collapse; width: 100%; }
    th, td { text-align: left; padding: 0.35rem 0.6rem; border-bottom: 1px solid #eee; font-size: 0.95rem; }
    th { width: 11rem; color: #555; font-weight: 500; }
    ul.party-list { margin: 0; padding-left: 1.25rem; }
    ul.party-list li { padding: 0.2rem 0; font-size: 0.95rem; }
    .muted { color: #666; }
    .amount-due { background: color-mix(in srgb, var(--accent) 7%, white); border-left: 4px solid var(--accent); padding: 1rem 1.25rem; margin-top: 2rem; font-size: 1.05rem; }
    .amount-due strong { color: var(--accent); font-size: 1.4rem; display: block; margin-top: 0.25rem; }
    .stamp { margin-top: 2rem; padding-top: 1rem; border-top: 1px solid #ddd; display: flex; justify-content: space-between; color: #666; font-size: 0.8rem; }
    .ref { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
    .footer { margin-top: 3rem; padding-top: 1rem; border-top: 1px solid #ddd; color: #888; font-size: 0.75rem; }
<#if also?has_content>
    .also { display: block; color: #666; font-size: 0.75rem; font-weight: 400; line-height: 1.3; letter-spacing: 0; text-transform: none; }
    body { margin: 1.25rem 2.5rem; }
    .brandbar { margin-bottom: 1rem; }
    .border { padding: 1.5rem 2.5rem 1.25rem; }
    h2 { margin-top: 1rem; }
    h2 .also { display: inline; margin-inline-start: 0.5rem; }
    th, td { padding-top: 0.25rem; padding-bottom: 0.25rem; }
    .stamp { margin-top: 1rem; }
    h1 .also { font-size: 1rem; margin-top: 0.15rem; }
    .lead .also { font-size: 0.8rem; line-height: 1.4; margin-top: 0.3rem; }
</#if>
<#if caseLanguage == "ar">
    body { font-family: 'Noto Naskh Arabic', 'Noto Sans Arabic', -apple-system, Segoe UI, Roboto, sans-serif; }
    h2 { letter-spacing: 0; text-transform: none; }
    .meta { text-align: left; }
    th, td { text-align: right; padding-top: 0.25rem; padding-bottom: 0.25rem; }
    ul.party-list { padding-left: 0; padding-right: 1.25rem; }
    .amount-due { border-left: 0; border-right: 4px solid var(--accent); }
</#if>
  </style>
</head>
<body>
  <div class="brandbar"><#if brand.logo??><img src="${brand.logo}" alt="" /></#if><span>${issuedThrough} ${brand.name}<#if also?has_content><@.namespace.also alsoIssuedThrough + " " + brand.name /></#if></span></div>
  <#nested>
</body>
</html>
</#macro>
<#macro verification token number issuedOn seed colour heading instruction addressLabel numberLabel issuedOnLabel also={}>
  <style>
    .verification { display: flex; align-items: center; gap: 6mm; margin-top: 2rem; padding-top: 1rem; border-top: 1px solid #ddd; break-inside: avoid; }
    .verification svg { flex: none; width: 30mm; height: 30mm; }
    .verification-text { flex: 1; font-size: 0.8rem; line-height: 1.45; color: #444; }
    .verification-text strong { display: block; color: #1a1a1a; font-size: 0.9rem; }
    .verification-text p { margin: 0.15rem 0 0.4rem; }
    .verification-text bdi { color: #1a1a1a; }
    .verification-text strong .also { font-size: 0.8rem; }
  </style>
  <div class="verification">
    ${marks.qr(frontendBaseUrl + "/verify/" + token?url("UTF-8"))}
    <div class="verification-text">
      <strong>${heading}<#if also?has_content><@.namespace.also also.heading /></#if></strong>
      <p>${instruction}<#if also?has_content><@.namespace.also also.instruction /></#if></p>
      <div>${addressLabel}<#if also?has_content><@.namespace.also also.addressLabel true /></#if>: <bdi>${frontendBaseUrl}</bdi></div>
      <div>${numberLabel}<#if also?has_content><@.namespace.also also.numberLabel true /></#if>: <bdi class="ref">${number}</bdi></div>
      <div>${issuedOnLabel}<#if also?has_content><@.namespace.also also.issuedOnLabel true /></#if>: <bdi>${issuedOn}</bdi></div>
    </div>
    ${marks.rosette(seed, colour)}
  </div>
</#macro>
