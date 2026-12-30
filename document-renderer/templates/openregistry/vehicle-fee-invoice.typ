#import "/templates/openregistry/_layout.typ": *

#let input = json("/data/openregistry/vehicle-fee-invoice.json")
#let data = input.data
#let accent = rgb("#003c7a")

#show: page-of.with(
  input,
  lang: "en",
  title: "State fee invoice",
  issued-through: "Issued through",
  logo-alt: "Logo of " + input.brand.name,
)

#header(
  accent,
  rule: 2pt + accent,
  [State fee invoice],
  [Transpordiamet — Estonian Transport Authority],
  [
    Invoice: *SF-#upper(input.reference.slice(0, 8))* \
    Service: Vehicle registration \
    Status: *Awaiting payment*
  ],
)

#section(accent)[Registered owner]
#fields(
  ([Full name], entered(data.owner.fullName)),
  ([Age], [#data.owner.age]),
  ([Email], or-dash(data.owner.at("email", default: none))),
)

#section(accent)[Vehicle]
#let age = data.vehicle.at("ageYears", default: 0)
#fields(
  ([Make & model], entered(data.vehicle.make + " " + data.vehicle.model)),
  ([Year], [#data.vehicle.year#if age > 0 [ (#age years old)]]),
  ([Fuel type], or-dash(data.vehicle.at("fuelType", default: none))),
  ([VIN], entered(data.vehicle.vin)),
  ([Declared value], euro(data.vehicle.declaredValue)),
)

#section(accent)[Payment details]
#fields(
  ([Recipient], [Transpordiamet]),
  ([IBAN], [EE89 3300 3334 1110 3007]),
  ([Reference number], entered(input.reference)),
)

#amount-due(accent, [Amount due], data.stateFee)

#footer[Auto-generated document — no signature required. Process instance: #entered(input.reference).]
