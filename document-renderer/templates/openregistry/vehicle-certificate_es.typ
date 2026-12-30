#import "/templates/openregistry/_layout.typ": *

#let input = json("/data/openregistry/vehicle-certificate_es.json")
#let data = input.data
#let accent = rgb("#003c7a")
#let en = also.with("en")

#show: page-of.with(
  input,
  lang: "es",
  title: "Certificado de registro del vehículo",
  issued-through: "Emitido mediante",
  logo-alt: "Logotipo de " + input.brand.name,
  also-issued-through: arguments("en", "Issued through " + input.brand.name),
)

#certificate-frame(accent)[
  #header(
    accent,
    [Certificado de registro del vehículo \ #en(size: 0.65em)[Vehicle Registration Certificate]],
    [Autoridad de Transporte de Estonia (Transpordiamet) \ #en[Estonian Transport Authority]],
    [N.º de certificado \ #en[Certificate no.] \ #text(size: 12pt, fill: accent, strong(code(data.certificate.number)))],
  )

  Se certifica que el vehículo identificado a continuación está inscrito en el Registro de Tráfico de Estonia a nombre de su titular. \
  #en(size: 0.85em)[This certifies that the vehicle identified below has been entered in the Estonian Traffic Register in the name of the registered owner.]

  #section(accent)[Vehículo#h(0.5em)#en[Vehicle]]
  #fields(
    (([Marca y modelo], en[Make & model]), entered(data.vehicle.make + " " + data.vehicle.model)),
    (([Año de fabricación], en[Year of make]), [#data.vehicle.year]),
    (([Tipo de combustible], en[Fuel type]), or-dash(data.vehicle.at("fuelType", default: none))),
    ([VIN], entered(data.vehicle.vin)),
    (([Valor declarado], en[Declared value]), euro(data.vehicle.declaredValue)),
  )

  #section(accent)[Titular#h(0.5em)#en[Registered owner]]
  #fields(
    (([Nombre completo], en[Full name]), entered(data.owner.fullName)),
    (([Edad], en[Age]), [#data.owner.age]),
  )

  #if data.coOwners.len() > 0 {
    section(accent)[Cotitulares#h(0.5em)#en[Co-owners]]
    list(..data.coOwners.map(entered))
  }

  #stamp(
    [Iniciado por: #code(data.at("initiator", default: "desconocido")) \ #en[Initiator]],
    [Instancia del proceso: #code(input.reference) \ #en[Process instance]],
  )
]

#verification(
  input,
  data.certificate,
  qr-alt: "Código QR que abre la página donde se puede verificar este certificado",
  rosette-alt: "Roseta de este certificado. La página que abre el código QR muestra la misma.",
  heading: [Verifique este certificado \ #en(size: 0.9em)[Check this certificate]],
  instruction: [Escanee el código y compare los datos de la página con los de este certificado. \ #en[Scan the code, then compare the details on the page with this certificate.]],
  address: [La página se abre en #en[\/ The page opens at]],
  number: [Número de certificado #en[\/ Certificate number]],
  issued-on: [Fecha de emisión #en[\/ Issued on]],
)
