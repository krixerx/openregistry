# patchbay

The integration service: [Patchbay](https://hub.docker.com/r/krixerx/patchbay), pinned to a
release, plus the integration packages. The engine calls an external system only through a Patchbay
integration, by slug, at `${patchbayBaseUrl}/api/v1/integrations/<slug>` with the `X-API-Key`
header. Patchbay maps the platform's own payload to the external system's API and back, and holds
the system's address and credentials, which come from the environment.

| Package | Integration | Payload definitions | Contract and connection | Maps to |
|---|---|---|---|---|
| `packages/10-core-mail/` | `mail-send` | `mail-send`, `mail-send-result` | `mailpit` (Mailpit `swagger.json`, tag `v1.31.3`) | `POST /api/v1/send` |
| `packages/20-core-pdf/` | `pdf-render` | `pdf-render`, `pdf-render-result` | `pdf-renderer` (`pdf-renderer/openapi.json`) | `POST /render` |
| `packages/30-person-registry/` | `person-find`, `person-create`, `person-update` | `person-find`, `person-create`, `person-update`, `person` | `person-registry` (PostgREST's Swagger of `person-registry/`) | `POST /rpc/find_person`, `/rpc/create_person`, `/rpc/update_person` |

The `mail-send` and `pdf-render` payloads are part of the platform API (`docs/service-files.md`,
"Integrations a service may call"); renaming or removing a field is a platform major.

## The image

`Dockerfile` zips each folder under `packages/` into `/import/<folder>.zip` and builds
`openregistry-patchbay` FROM `krixerx/patchbay` with `MAPPER_IMPORT_DIR=/import`. Patchbay imports the
ZIPs at every start in file-name order, so the folder prefix is the order (`10-`, `20-`, ...). The image runs as `mapper`
(uid 10001), as upstream does.

It needs, at least:

| Variable | What |
|---|---|
| `MAPPER_URL_MAILPIT` | Mailpit's base URL, with its webroot if it has one (`http://mailpit:8025/mailpit`) |
| `MAPPER_URL_PDF_RENDERER` | `http://pdf-renderer:8088` |
| `MAPPER_URL_PERSON_REGISTRY` | `http://person-registry:3000` |
| `MAPPER_SECRET_PERSON_FIND`, `_CREATE`, `_UPDATE` | the person registry token (`PERSON_REGISTRY_TOKEN`), the same in all three |
| `INBOUND_API_KEY` | the key the engine sends as `X-API-Key` (its `PATCHBAY_API_KEY`) |
| `MAPPER_ADMIN_USER`, `MAPPER_ADMIN_PASSWORD` | the console and admin API login |

`/config` is a `tmpfs` owned by uid 10001 (`/config:uid=10001` in compose), not a volume. Every start
imports the packages into an empty folder, so each integration goes live with the version that was
live in its package, and anything changed in the console is gone after a restart. The packages in
git are the only source of integrations.

## Changing a package

Never edit the JSON by hand, and never edit a file under `services/<slug>.versions/`: a published
version is immutable, and Patchbay refuses to import a version number that exists with other
content.

1. Run the image locally with the variables above and the console published on loopback only
   (`-p 127.0.0.1:<port>:8080`, `MAPPER_URL_*` pointing at a running Mailpit or pdf-renderer).
2. Change the integration in the console (or through `/admin/api` with `curl -u`), and test it with
   **Test** against the real system.
3. **Publish** it. That writes the next version (`1.1.0`), which goes live in place of the old one.
4. **Export** that one integration (Integrations list, or
   `POST /admin/api/export {"integrations":["<slug>"]}`) and unpack the ZIP over its folder here,
   so the folder holds the new version file next to the old ones.
5. Rebuild the image and check `GET /admin/integrations` lists it active and nothing as broken.

`scripts/build.mjs` is how the two packages were first built: it replays the whole build through
`/admin/api` against a fresh Patchbay (`node scripts/build.mjs <baseUrl> <user:password>
<mailpit swagger.json> <pdf-renderer/openapi.json> publish`), so the export step above can be repeated without the console. Publishing needs every
`MAPPER_URL_*` set, because Patchbay refuses to publish an integration whose connection has no
address. Keep it in step when you change an integration by hand.

A new integration gets its own folder (`<nn>-<name>/`, the next free number) with its own package.
One integration per package keeps a change reviewable on its own; `30-person-registry` holds three, because a deployment replaces them together.

Packages never carry connections or secrets; a folder with `connections/` or `secrets/` is wrong.

## The person integrations

`30-person-registry` holds the three integrations reserved for the backend, for the back-office
(its client arrives with `assisted-case-start` group 4); the engine never calls them
(`PackIntegrationTest`), and their models are in `docs/service-files.md`,
"Person integrations". The contract is the Swagger PostgREST serves at `GET /` with a token
(`person-registry/README.md`), so a change to an API function is a new Swagger, a re-import and a
republish. `scripts/build-person-registry.mjs` replays the build against a fresh Patchbay:

```bash
node scripts/build-person-registry.mjs <baseUrl> <user:password> <swagger.json> publish
```

The Patchbay must reach the registry (`MAPPER_URL_PERSON_REGISTRY`) and have the three
`MAPPER_SECRET_PERSON_*`, or publishing fails. What the pinned release does with this contract,
checked when the package was built:

- **RPC calls map.** Each integration is one `POST /rpc/<function>` with a JSON body.
- **Responses and contact lists map although the contract does not describe them.** PostgREST's
  Swagger gives every RPC response only `200 OK` and `contacts` only as `jsonb`; Patchbay links by
  name and does not check a link against the contract, so the console's board does not show these
  fields, and the build script, not the board, is where they are set.
- **Refusals pass through** with the registry's status and body (`{"code": "PT404", "message":
  "person_not_found", ...}`). A missing input field is refused by Patchbay itself, with 400 and
  `"problems"`.
- **No fixed answer.** Patchbay always calls a system, so it cannot answer `not_supported` for a
  registry that accepts no writes; that is the backend setting `PERSONS_WRITES=false` (planned in
  `assisted-case-start`, task 4.1).
- **Authentication** is each integration's `auth: bearer` with its `MAPPER_SECRET_<SLUG>`. A
  connection header (`MAPPER_HEADER_<ID>_<NAME>`) is sent only when the connection declares it,
  and packages carry no connections.
- **Payloads in the call log.** With `MAPPER_CALL_LOG` on, the console's Calls view keeps the last
  100 calls with their bodies, personal codes and third parties' contacts included; the stdout line
  per call has none. It is on in the dev compose file only.

## Connection variables and the `PACK_` prefix

A contract's id names its connection variable: `pdf-renderer` reads `MAPPER_URL_PDF_RENDERER`,
a contract `pack-land-registry` would read `MAPPER_URL_PACK_LAND_REGISTRY`. A connection whose id starts
with `pack-` is configured per instance: the deploy kit does not set it, and each host puts it in its
`patchbay-pack.env`, where `deploy/deploy.sh` accepts only `MAPPER_(URL|HEADER|SECRET)_PACK_*` keys
and refuses a URL that names a compose service or loopback. The prefix is a name only; packages are
all in this repository. A host without the line still serves the other integrations, lists such an integration
under `broken`, and so fails the deploy's smoke test (`patchbay_integrations_ok`).
