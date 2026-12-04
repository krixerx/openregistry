---
name: spanish-ui-text
description: Write, translate or review Spanish text for software user interfaces: button labels, menu items, form labels and hints, validation and error messages, alerts, confirmations, empty states, notifications, emails and short help text. Use whenever Spanish UI strings are created, translated from English, edited or reviewed, including i18n resource files (i18next JSON, .properties, ICU messages), form definitions and document templates. Covers neutral Latin American Spanish with formal usted, button and error phrasing, inverted punctuation, sentence case, es-419 numbers and dates, gender-neutral address, i18next plurals and the typical mistakes machine translation and LLMs make.
---

# Spanish UI text

Write neutral Latin American Spanish as used by government and banking portals across the region: plain, polite, short, formal address (*usted*). No Spain vocabulary, no country slang, no voseo. The reader is a citizen or an official using a form.

Every string you produce is a draft until a native speaker has reviewed it. Say so when you hand strings over, and list the terms you chose between (section 9) instead of guessing silently.

## 1. Register and address

- Formal *usted*, third-person verbs: `Ingrese su correo electrónico.` Never `tú` (`Ingresa tu correo`), never `vosotros`/`-áis`, never voseo (`ingresá`).
- Prefer constructions with no addressee: noun phrases and impersonal `se`. `El correo electrónico es obligatorio.` `Se guardaron los cambios.` This also avoids gender.
- One politeness marker per message at most. `Por favor` once, or none; do not stack it with `Le solicitamos amablemente`.
- No exclamation marks except in a rare greeting, no jokes, no translated interjections (`¡Ups!`, `¡Genial!`).
- Past tense is the simple preterite: `Se envió la solicitud.` Not the Spain-leaning perfect `Se ha enviado la solicitud`.
- No `Estimado usuario`, `Sírvase`, `Se le informa que`, `dicho`, `mencionado`. Say the thing.

## 2. Gender-neutral address

Use words that need no gender, not typographic fixes.

- Never `@`, `x`, `e` or `/a` forms (`solicitant@s`, `todxs`, `todes`, `el/la solicitante`).
- Epicene nouns and abstract phrasing: `la persona solicitante`, `Solicitante`, `quien firma`, `quienes firman`, `Personal funcionario`.
- Greetings: `Hola, {{name}}` or `Le damos la bienvenida`, not `Bienvenido/a`.
- Past participles and adjectives agree with the noun they describe, so a status label has the gender of its noun. Choose labels that do not change: `Pendiente`, `En revisión`, `Enviado` (for `trámite`, masculine). Do not write `Aprobado/a`. Fix the noun once (section 9) and write every participle against it.
- Do not put an article or participle before a placeholder whose gender you cannot know (`el {{name}}`, `registrado {{name}}`). Use `Nombre: {{name}}`.

## 3. Buttons, links and menu items

Use the **infinitive** for buttons, links, tabs and menu items: `Guardar`, `Enviar`, `Cancelar`. It is what Latin American operating systems and large products use, it has no gender and no address form, and it stays short. The imperative (`Guarde`) is correct usted but reads as an instruction to the user, and mixing the two in one product is the usual inconsistency. Sentences and hints that do address the user take the usted imperative (`Ingrese`, `Seleccione`, `Adjunte`).

| English | Spanish | Notes |
|---|---|---|
| Save | Guardar | |
| Cancel | Cancelar | |
| Submit (a form) | Enviar | |
| Submit (an application) | Presentar solicitud | not `Radicar` (Colombia only) |
| Confirm | Confirmar | |
| Continue | Continuar | |
| Back | Volver | `Atrás` for a pure back arrow |
| Close | Cerrar | |
| Edit | Editar | |
| Delete | Eliminar | permanent; `Borrar` is colloquial |
| Remove | Quitar | from a list, reversible; not `Remover` |
| Add | Agregar | `Añadir` also fine, pick one |
| Search | Buscar | |
| Filter | Filtrar | |
| Apply (filters) | Aplicar | fine here, see section 8 for the false friend |
| Reset | Restablecer | |
| Upload | Cargar | `Subir` also fine, pick one |
| Download | Descargar | |
| Print | Imprimir | |
| Pay | Pagar | |
| Approve / Reject | Aprobar / Rechazar | |
| Send back | Devolver | not `Enviar de vuelta` |
| Retry | Reintentar | |
| Refresh | Actualizar | |
| Sign in / out | Iniciar sesión / Cerrar sesión | not `Loguearse` |
| Register (create account) | Registrarse | |
| View details | Ver detalles | |

Rules:
- One to three words. Name the action, never `Aceptar`/`Sí`/`No` for a destructive dialog: `Eliminar` and `Cancelar`.
- No trailing punctuation on buttons, tabs, menu items or column headers.
- The same action has the same word everywhere.
- Loading states are the gerund with an ellipsis character: `Cargando…`, `Guardando…`, `Enviando…`.

## 4. Labels, hints and placeholders

- Labels are nouns without a colon in the string: `Fecha de nacimiento`.
- Required and optional: `Obligatorio`, `Opcional`. The pairing `Este campo es obligatorio.` is the validation message.
- Hints say what to enter, not what the field is: `Tal como aparece en el pasaporte.`
- Placeholders are examples (`nombre@ejemplo.com`), never the only place an instruction lives.
- Sentence case everywhere (section 6).

## 5. Messages

Say what happened and what the user can do. Blame no one: `No se pudo…` is the neutral frame, not `Usted no ingresó…` or `Error:`.

### Errors and validation

- `No se pudo guardar los cambios.` is wrong: `No se pudieron guardar los cambios. Intente de nuevo.`
- `No se pudo conectar con el servicio. No se envió ningún dato.`
- `Ingrese un correo electrónico válido.`
- `Este campo es obligatorio.`
- `El archivo supera el tamaño máximo de 10 MB.`
- `El número de identificación debe tener 8 dígitos.`
- A message naming the failed action plus the reason: `No se pudo completar la tarea: no tiene permiso para esta acción.`

Avoid `Ha ocurrido un error` with nothing after it, `Error!`, `Algo salió mal` on its own, and technical text (exception names, HTTP codes) in the body. `Intente de nuevo` and `Vuelva a intentarlo` are both fine; use one.

### Success

Short, preterite, impersonal `se` or a noun with participle: `Se guardaron los cambios.` `Solicitud enviada.` `Pago registrado.` Pick the `se` form for full sentences and the participle form for short banners, consistently.

### Confirmation before an irreversible action

Question (inverted mark), consequence, then buttons named by the action.
- Title: `¿Eliminar el trámite?`
- Body: `El trámite se eliminará de forma permanente. Esta acción no se puede deshacer.`
- Buttons: `Eliminar` / `Cancelar`

### Empty states

State the fact, then the way out if there is one. `Aún no hay trámites.` `Ningún trámite coincide con los filtros.` `No hay resultados para su búsqueda.` Avoid the calque `No hay datos para mostrar` when a concrete noun fits.

### Notifications and emails

Subject: short, sentence case, no `Re:`-style fragments, no exclamation. `Su solicitud fue aprobada` or `Se aprobó su solicitud`. Body: usted, one request per paragraph, the link as a sentence of its own. Sign-off is the institution, not a person: `Atentamente, {{institution}}`.

## 6. Capitalisation and spelling

- **Sentence case.** Only the first word and proper nouns: `Mis trámites`, `Iniciar sesión`, `Datos del solicitante`. English title case (`Mis Trámites`, `Fecha De Nacimiento`) is the most common machine error. Applies to headings, buttons, tabs and column headers.
- **Lowercase** days, months, languages, nationalities, `internet`, `usted`: `lunes 3 de noviembre`, `en español`, `colombiano`. A language selector entry is a name label and keeps its own spelling: `Español`, `English`, `العربية`.
- After a colon, lowercase unless it starts a full sentence or a proper noun.
- Accents stay on capitals and in uppercase text (`ÁREA`, `Último`). `solo` has no accent; `aún` (still) does, `aun` (even) does not; `por qué` (question), `porque` (cause), `porqué` (noun).
- Interrogatives and exclamatives carry an accent: `¿Cuál…?`, `¿Cómo…?`, `¿Qué…?`.

## 7. Punctuation and typography

| Mark | Spanish | Note |
|---|---|---|
| Question | `¿…?` | always both marks, even in a label or title: `¿Eliminar el trámite?` |
| Exclamation | `¡…!` | both marks; avoid the construction |
| Ellipsis | `…` | one character, for loading states, no space before |
| Quotation marks | `“ ”` | for quoted UI terms: `seleccione “Guardar”`; nested `‘ ’`. Do not use straight `"` |
| Dash | do not use `—` | split into two sentences or use a colon |
| Comma, full stop | `, .` | no space before, one after |
| Decimal and thousands | from the formatter | see section 10 |

- `¿` starts where the question starts, not the sentence: `Si no recibió el correo, ¿desea que se lo reenviemos?`
- No full stop on labels, buttons, tabs and column headers; full sentences end with one.
- Do not hard-code arrows (`→`) or directions in strings.
- Conjunctions: `y` becomes `e` before an `i-`/`hi-` sound, `o` becomes `u` before an `o-` sound. Do not build lists that join a placeholder with `y`/`o` when the placeholder can begin with those sounds; format the list with `Intl.ListFormat('es')`.

## 8. Mistakes machine translation and LLMs make

| Wrong | Why | Right |
|---|---|---|
| `Aplicar` for "apply for a service", `Aplicación` for "application" | false friend | `Solicitar`, `Presentar solicitud`, `Solicitud`. `Aplicar` is correct only for filters and settings. `Aplicación` is a software app |
| `Remover`, `Removido` | calque of "remove" | `Quitar`, `Eliminar` |
| `Sumisión`, `Someter` | calque of "submission" | `Envío`, `Enviar`, `Presentar` |
| `Soporte` for help, `Asistir` | calque | `Ayuda`, `Atención`, `Ayudar` (`Soporte técnico` is fine as a name) |
| `Eventualmente` for "eventually" | false friend, means "possibly" | `Finalmente`, `Con el tiempo` |
| `Actualmente` meaning "actually" | false friend | `En realidad` |
| `Realizar` everywhere (`Realizar el pago`) | calque of "perform" | `Pagar`, `Hacer`, `Efectuar` where the noun needs it |
| `Fue enviado`, `Es requerido`, `Es necesario ser` | passive from English | `Se envió`, `Es obligatorio`, `Debe ser` |
| Gerund of result: `Enviando el formulario se genera un número` | calque of "by submitting" | `Al enviar el formulario, se genera un número` |
| `Click`, `Clickear`, `Hacer click` | anglicism | `Clic`, `Haga clic en…` |
| `Loguearse`, `Logout`, `Login` | anglicism | `Iniciar sesión`, `Cerrar sesión` |
| `Dashboard`, `Link`, `Feedback`, `Email` | anglicism | `Panel`, `Enlace`, `Comentarios`, `Correo electrónico` |
| `Ordenador`, `Móvil`, `Fichero`, `Coger`, `Vale`, `Vosotros`, `Os` | Spain | `Computadora` or `Equipo`, `Celular`, `Archivo`, `Tomar`, `De acuerdo`, `Ustedes`, `Les` |
| `Diligenciar`, `Radicar`, `Chévere`, `Padre`, `Ahorita` | one country | `Completar`, `Presentar`, neutral wording |
| `Registro` for both log and registry | ambiguous | registry: `Registro`; audit log: `Historial` or `Bitácora`; say which |
| `Estás`, `Tu`, `Puedes` | tú | `Está`, `Su`, `Puede` |
| `Su` with a second owner nearby | ambiguous | name the owner: `el correo del solicitante` |
| `Por favor` on every message | over-polite, translated | none, or once |
| Literal `Algo salió mal` as the only text | says nothing | `No se pudo completar la acción. Intente de nuevo.` |
| Title case, uppercase days and months | English habit | section 6 |
| `Sí / No` on a destructive dialog | hides the action | the verbs of section 3 |

Also check: concatenated fragments, English idioms translated word for word, `de el` (always `del`) and `a el` (always `al`), double negatives left from English, and `a nivel de`, `en base a`, `a través de` where `con`, `según`, `mediante` is shorter.

## 9. Terminology

If the project already has Spanish strings or a glossary, those win; read them first. Where a row says *pick one*, the choice below is the default and goes on the reviewer's list.

| English | Spanish | Notes |
|---|---|---|
| Service | Servicio | |
| Task | Tarea | |
| Case, process (the applicant's instance of a service) | Trámite | LatAm administrative term; masculine. Default for `case` and `process` in every screen. `Caso` reads as a legal or help-desk case; `expediente` is the file of documents, not the case. Reviewer: confirm |
| Applicant | Solicitante | epicene, no `el/la` |
| Civil servant, back-office user | Personal funcionario | reviewer: confirm vs `Funcionario` |
| Back office | Gestión interna | reviewer: confirm |
| Application (the filed request) | Solicitud | |
| Submit | Enviar / Presentar solicitud | section 3 |
| Sign in, log in | Iniciar sesión | |
| Sign out | Cerrar sesión | |
| Register (account) | Registrarse | |
| Registry (public register) | Registro | `Registro público` where the long form is needed |
| Certificate | Certificado | an issued document; `constancia` is an attestation, use only if the service says so |
| Consent | Consentimiento | |
| Co-sign, signing party | Firmar / Firmante | `cofirmante` only if the spec has a co-signature concept; reviewer: confirm |
| Signature | Firma | |
| Payment | Pago | |
| Fee (state fee) | Tarifa | `tasa` (CO, AR, ES) and `derechos` (MX) are regional; reviewer: confirm |
| Receipt | Comprobante | `Recibo` for a paid bill |
| Status | Estado | |
| Pending / Under review | Pendiente / En revisión | |
| Approved / Rejected | Aprobado / Rechazado | agree with `trámite` |
| Sent back | Devuelto | |
| Draft | Borrador | |
| Attachment / File | Adjunto / Archivo | |
| Incident | Incidente | |
| Statistics | Estadísticas | |
| Settings | Configuración | |
| Notification | Notificación | |
| Email | Correo electrónico | |
| Phone number | Número de teléfono | `celular` only for a mobile-specific field |
| Password / Username | Contraseña / Nombre de usuario | |
| ID number | Número de identificación | the country's own name (`cédula`, `DNI`) comes from the service texts, not the core texts |
| Dark / light theme | Tema oscuro / claro | |
| Skip to main content | Ir al contenido principal | |

## 10. Numbers, dates, currency, time

Never hand-format. Format with `Intl` and the `es-419` locale (design D10) and write literal digits only in running text.

- `es-419` groups with a comma and uses a period for decimals (`1,234,567.89`; checked with Node's ICU). Colombia, Argentina and Chile write the opposite (`1.234.567,89`), so a string that spells out a formatted number by hand will be wrong for someone. Pass formatted values into placeholders.
- Dates: numeric day-month-year (`28/11/26`), long `28 de noviembre de 2026`. Months and days lowercase. Never month-first.
- Time: the formatter's choice; write nothing like `15:30 hrs`.
- Currency: the formatter with the currency code (`USD 25.00`, `COP 1,234,568`). Do not translate currency codes or put a hand-typed `$` in a string.
- Percent: the RAE writes a space before `%` (`45 %`); the project's existing `{{percent}}%` pattern may stay for consistency, and the reviewer decides.

## 11. i18next plurals and interpolation

This project uses i18next, not ICU: keys carry plural suffixes and placeholders are `{{name}}`.

- Spanish needs `_one`, `_many` and `_other`. `Intl.PluralRules('es')` returns `one` for 1, `other` for 0, 2 and 1.5, and `many` for 1,000,000, 2,000,000 and every multiple of a million. With only `_one` and `_other`, i18next 26 returns the bare key for a count of 1,000,000 (checked in this repository). `_many` takes `de`:

```json
"openCount_one": "{{count}} incidente abierto",
"openCount_many": "{{count}} de incidentes abiertos",
"openCount_other": "{{count}} incidentes abiertos"
```

- Zero is `other` (`0 incidentes abiertos`). For a friendlier empty text add `_zero`: `No hay incidentes abiertos`.
- Keep the same key set as `en`: a `_one`/`_other` pair in `en` still needs `_many` in `es`, and `en` needs none.
- Keep placeholders exactly as written (`{{formId}}`), never translated, never split. Translate the whole sentence around them; word order may move them.
- Keep tags and their positions: `Está firmando como <strong>{{name}}</strong>.` Do not add or drop `<strong>`, `<code>`.
- Placeholders holding Latin-script values (ids, emails) need no handling in Spanish, which is left-to-right.
- A fragment that reads `{{shown}} de {{total}}` is fine; check that `de` is not a calque where English had `of`.

## 12. Layout constraints to mention to developers

- Spanish text is about 20 to 30 percent longer than English. Buttons and table headers must wrap or grow, not clip.
- Avoid `text-transform: uppercase` on Spanish; sentence case reads better and keeps accents unambiguous.
- Set `lang="es"` on the document so hyphenation and screen readers choose Spanish.

## Workflow

1. Read the project's existing Spanish strings and glossary, if any.
2. For each English string, work out its function (button, label, error, success, confirmation, empty state) and apply that section's pattern. Do not translate word by word.
3. Check each string against sections 2, 6, 7 and 8.
4. Keep plurals and placeholders as section 11 says, with the same keys as `en`.
5. Return the strings in the project's file format, with a short list of the terms the table marks *reviewer: confirm* and any others you were unsure of, so the native reviewer reads that list first.
