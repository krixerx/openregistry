#import "/templates/openregistry/_layout.typ": *

#let input = json("/data/openregistry/vehicle-fee-invoice_es.json")
#let data = input.data
#let accent = rgb("#003c7a")

#show: page-of.with(
  input,
  lang: "es",
  title: "Factura de la tarifa estatal",
  issued-through: "Emitido mediante",
  logo-alt: "Logotipo de " + input.brand.name,
)

#header(
  accent,
  rule: 2pt + accent,
  [Factura de la tarifa estatal],
  [Autoridad de Transporte de Estonia (Transpordiamet)],
  [
    Factura: *SF-#upper(input.reference.slice(0, 8))* \
    Servicio: Registro del vehículo \
    Estado: *Pendiente de pago*
  ],
)

#section(accent)[Titular]
#fields(
  ([Nombre completo], entered(data.owner.fullName)),
  ([Edad], [#data.owner.age]),
  ([Correo electrónico], or-dash(data.owner.at("email", default: none))),
)

#section(accent)[Vehículo]
#let age = data.vehicle.at("ageYears", default: 0)
#fields(
  ([Marca y modelo], entered(data.vehicle.make + " " + data.vehicle.model)),
  ([Año], [#data.vehicle.year#if age > 0 [ (antigüedad en años: #age)]]),
  ([Tipo de combustible], or-dash(data.vehicle.at("fuelType", default: none))),
  ([VIN], entered(data.vehicle.vin)),
  ([Valor declarado], euro(data.vehicle.declaredValue)),
)

#section(accent)[Datos de pago]
#fields(
  ([Beneficiario], [Transpordiamet]),
  ([IBAN], [EE89 3300 3334 1110 3007]),
  ([Número de referencia], entered(input.reference)),
)

#amount-due(accent, [Monto a pagar], data.stateFee)

#footer[Documento generado automáticamente: no requiere firma. Instancia del proceso: #entered(input.reference).]
