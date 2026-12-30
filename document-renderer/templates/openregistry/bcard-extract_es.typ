#import "/templates/openregistry/_layout.typ": *

#let input = json("/data/openregistry/bcard-extract_es.json")
#let data = input.data
#let residency = (
  citizen: ("Ciudadanía estonia", "Estonian citizen"),
  "e-resident": ("Residencia electrónica", "E-resident"),
  foreign: ("Persona fundadora extranjera", "Foreign founder"),
).at(data.founder.residency)
#let accent = rgb("#0b6e4f")
#let en = also.with("en")

#show: page-of.with(
  input,
  lang: "es",
  title: "Extracto de la tarjeta B",
  issued-through: "Emitido mediante",
  logo-alt: "Logotipo de " + input.brand.name,
  also-issued-through: arguments("en", "Issued through " + input.brand.name),
)

#certificate-frame(accent)[
  #header(
    accent,
    [Extracto de la tarjeta B (B-kaart) \ #en(size: 0.65em)[B-card extract (B-kaart)]],
    [Registro Mercantil de Estonia (Äriregister) \ #en[Estonian Business Register]],
    [Código de registro \ #en[Registration code] \ #text(size: 12pt, fill: accent, strong(code(data.certificate.number)))],
  )

  El Registro Mercantil de Estonia confirma que la empresa identificada a continuación está inscrita en el registro como osaühing (sociedad de responsabilidad limitada), con el capital social y la junta directiva que se indican. \
  #en(size: 0.85em)[The Estonian Business Register confirms that the company identified below is entered in the register as an osaühing (private limited company) with the share capital and management board listed.]

  #section(accent)[Empresa#h(0.5em)#en[Company]]
  #fields(
    (([Nombre], en[Name]), entered(data.company.name)),
    (([Forma jurídica], en[Form]), [Osaühing (OÜ)]),
    (([Capital social], en[Share capital]), euro(data.company.shareCapital)),
  )

  #section(accent)[Junta directiva#h(0.5em)#en[Management board]]
  #list(..data.boardMembers.map(m => [#entered(m.fullName) #text(fill: grey)[(código personal #en[\/ isikukood] #entered(m.personalCode))]]))

  #if data.additionalFounders.len() > 0 {
    section(accent)[Personas fundadoras#h(0.5em)#en[Founders]]
  } else {
    section(accent)[Persona fundadora#h(0.5em)#en[Founder]]
  }
  #list(
    [#entered(data.founder.fullName) #text(fill: grey)[· solicitante · #residency.first() #en[\/ applicant · #residency.last()]]],
    ..data.additionalFounders.map(entered),
  )

  #stamp(
    [Emitido por: #code("Äriregister") \ #en[Issued by]],
    [Instancia del proceso: #code(input.reference) \ #en[Process instance]],
  )
]

#verification(
  input,
  data.certificate,
  qr-alt: "Código QR que abre la página donde se puede verificar este extracto",
  rosette-alt: "Roseta de este extracto. La página que abre el código QR muestra la misma.",
  heading: [Verifique este extracto \ #en(size: 0.9em)[Check this extract]],
  instruction: [Escanee el código y compare los datos de la página con los de este extracto. \ #en[Scan the code, then compare the details on the page with this extract.]],
  address: [La página se abre en #en[\/ The page opens at]],
  number: [Código de registro #en[\/ Registration code]],
  issued-on: [Fecha de emisión #en[\/ Issued on]],
)
