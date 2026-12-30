#import "/templates/openregistry/_layout.typ": *

#let input = json("/data/openregistry/bcard-extract.json")
#let data = input.data
#let residency = (
  citizen: ("Estonian citizen", "Ciudadanía estonia"),
  "e-resident": ("E-resident", "Residencia electrónica"),
  foreign: ("Foreign founder", "Persona fundadora extranjera"),
).at(data.founder.residency)
#let accent = rgb("#0b6e4f")
#let es = also.with("es")

#show: page-of.with(
  input,
  lang: "en",
  title: "B-card extract",
  issued-through: "Issued through",
  logo-alt: "Logo of " + input.brand.name,
  also-issued-through: arguments("es", "Emitido mediante " + input.brand.name),
)

#certificate-frame(accent)[
  #header(
    accent,
    [B-card extract (B-kaart) \ #es(size: 0.65em)[Extracto de la tarjeta B (B-kaart)]],
    [Äriregister — Estonian Business Register \ #es[Registro Mercantil de Estonia]],
    [Registration code \ #es[Código de registro] \ #text(size: 12pt, fill: accent, strong(code(data.certificate.number)))],
  )

  The Estonian Business Register confirms that the company identified below is entered in the register as an osaühing (private limited company) with the share capital and management board listed. \
  #es(size: 0.85em)[El Registro Mercantil de Estonia confirma que la empresa identificada a continuación está inscrita en el registro como osaühing (sociedad de responsabilidad limitada), con el capital social y la junta directiva que se indican.]

  #section(accent)[Company#h(0.5em)#es[Empresa]]
  #fields(
    (([Name], es[Nombre]), entered(data.company.name)),
    (([Form], es[Forma jurídica]), [Osaühing (OÜ)]),
    (([Share capital], es[Capital social]), euro(data.company.shareCapital)),
  )

  #section(accent)[Management board#h(0.5em)#es[Junta directiva]]
  #list(..data.boardMembers.map(m => [#entered(m.fullName) #text(fill: grey)[(isikukood #es[\/ código personal] #entered(m.personalCode))]]))

  #if data.additionalFounders.len() > 0 {
    section(accent)[Founders#h(0.5em)#es[Personas fundadoras]]
  } else {
    section(accent)[Founder#h(0.5em)#es[Persona fundadora]]
  }
  #list(
    [#entered(data.founder.fullName) #text(fill: grey)[· applicant · #residency.first() #es[\/ solicitante · #residency.last()]]],
    ..data.additionalFounders.map(entered),
  )

  #stamp(
    [Issued by: #code("Äriregister") \ #es[Emitido por]],
    [Process instance: #code(input.reference) \ #es[Instancia del proceso]],
  )
]

#verification(
  input,
  data.certificate,
  qr-alt: "QR code that opens the page where this extract can be checked",
  rosette-alt: "Rosette of this extract. The page that the QR code opens shows the same one.",
  heading: [Check this extract \ #es(size: 0.9em)[Verifique este extracto]],
  instruction: [Scan the code, then compare the details on the page with this extract. \ #es[Escanee el código y compare los datos de la página con los de este extracto.]],
  address: [The page opens at #es[\/ La página se abre en]],
  number: [Registration code #es[\/ Código de registro]],
  issued-on: [Issued on #es[\/ Fecha de emisión]],
)
