#import "/templates/openregistry/_layout.typ": *

#let input = json("/data/openregistry/vehicle-certificate.json")
#let data = input.data
#let accent = rgb("#003c7a")
#let es = also.with("es")

#show: page-of.with(
  input,
  lang: "en",
  title: "Vehicle Registration Certificate",
  issued-through: "Issued through",
  logo-alt: "Logo of " + input.brand.name,
  also-issued-through: arguments("es", "Emitido mediante " + input.brand.name),
)

#certificate-frame(accent)[
  #header(
    accent,
    [Vehicle Registration Certificate \ #es(size: 0.65em)[Certificado de registro del vehículo]],
    [Transpordiamet — Estonian Transport Authority \ #es[Autoridad de Transporte de Estonia]],
    [Certificate no. \ #es[N.º de certificado] \ #text(size: 12pt, fill: accent, strong(code(data.certificate.number)))],
  )

  This certifies that the vehicle identified below has been entered in the Estonian Traffic Register in the name of the registered owner. \
  #es(size: 0.85em)[Se certifica que el vehículo identificado a continuación está inscrito en el Registro de Tráfico de Estonia a nombre de su titular.]

  #section(accent)[Vehicle#h(0.5em)#es[Vehículo]]
  #fields(
    (([Make & model], es[Marca y modelo]), entered(data.vehicle.make + " " + data.vehicle.model)),
    (([Year of make], es[Año de fabricación]), [#data.vehicle.year]),
    (([Fuel type], es[Tipo de combustible]), or-dash(data.vehicle.at("fuelType", default: none))),
    ([VIN], entered(data.vehicle.vin)),
    (([Declared value], es[Valor declarado]), euro(data.vehicle.declaredValue)),
  )

  #section(accent)[Registered owner#h(0.5em)#es[Titular]]
  #fields(
    (([Full name], es[Nombre completo]), entered(data.owner.fullName)),
    (([Age], es[Edad]), [#data.owner.age]),
  )

  #if data.coOwners.len() > 0 {
    section(accent)[Co-owners#h(0.5em)#es[Cotitulares]]
    list(..data.coOwners.map(entered))
  }

  #stamp(
    [Initiator: #code(data.at("initiator", default: "unknown")) \ #es[Iniciado por]],
    [Process instance: #code(input.reference) \ #es[Instancia del proceso]],
  )
]

#verification(
  input,
  data.certificate,
  qr-alt: "QR code that opens the page where this certificate can be checked",
  rosette-alt: "Rosette of this certificate. The page that the QR code opens shows the same one.",
  heading: [Check this certificate \ #es(size: 0.9em)[Verifique este certificado]],
  instruction: [Scan the code, then compare the details on the page with this certificate. \ #es[Escanee el código y compare los datos de la página con los de este certificado.]],
  address: [The page opens at #es[\/ La página se abre en]],
  number: [Certificate number #es[\/ Número de certificado]],
  issued-on: [Issued on #es[\/ Fecha de emisión]],
)
