# End-to-end tests

Playwright tests that drive a real Chromium against a deployed stack: the SPA,
the Keycloak login and the services behind them. By default they target the
public VM at `https://companylab.ai`.

```bash
cd e2e
npm install
npx playwright install chromium   # once per machine
npm test                          # headless
npm run test:headed               # watch the browser
npm run report                    # open the last HTML report
```

Environment variables:

| Variable | Default | Purpose |
| --- | --- | --- |
| `E2E_BASE_URL` | `https://companylab.ai` | Deployment under test (its citizen portal) |
| `E2E_BACKOFFICE_URL` | the base URL's host on `:3002`, for a localhost base only | The back office, where staff steps run |
| `E2E_APPLICANT_USER` | `bart` | Applicant login |
| `E2E_APPLICANT_PASSWORD` | `bart` | Applicant password |

Tests run against a shared deployment, so a test that starts a case leaves it
there until the engine restarts (process state is in-memory H2). On failure,
`test-results/` keeps a screenshot and a trace (`npx playwright show-trace
<path>/trace.zip`).

## Spanish journey

`tests/spanish-vehicle-registration.spec.ts` has one test that starts and approves a case. It is
skipped unless `E2E_ALLOW_WRITES=1`, and it is skipped even then when the base URL is not
`localhost` or `127.0.0.1`; there is no override for a remote target. A plain `npm test` therefore
never writes to the public VM. Localhost ports can be SSH tunnels to a live VM on some machines, so
run `docker compose ps` first and confirm the `openregistry-*` containers serve the port.

```bash
docker compose --profile dev up -d mailpit-ui   # Mailpit API on :8025
E2E_BASE_URL=http://localhost:3000 E2E_ALLOW_WRITES=1 npm test
```

| Variable | Default | Purpose |
| --- | --- | --- |
| `E2E_ALLOW_WRITES` | unset | `1` lets tests that start a case run (local base URL only) |
| `E2E_MAILPIT_URL` | `http://localhost:8025` | Mailpit API the journey reads the approval email from |

The certificate check needs `pdftotext` (poppler or xpdf) on the `PATH`.

## Portal split

`tests/portal-split.spec.ts` checks that the citizen portal answers 404 for the staff APIs even with a
forged `X-Backoffice-Ingress`, that `homer` in the citizen portal and `bart` in the back office get
the text sending them to the other portal, and that `homer` works in the back office. It needs a
back-office URL, so it is skipped against the public VM.

## Assisted-case journeys

`tests/assisted-case.spec.ts` has two tests, both under the same rule as the Spanish journey
(`E2E_ALLOW_WRITES=1`, localhost base URL, `vehicleRegistration` not hidden). `homer` works in the back office and Bart in the citizen portal. In the first, `homer`
adds a person with a unique personal code on `/persons` (own mobile and primary email, plus a
relative's phone with the relative's name), starts a vehicle registration for them on `/start`,
submits the first form (the name and email come read-only from the registry), sends the case back
from the review step, and checks that the worklist shows it in corrections with the "Assisted" mark
and both phones. In the second, `homer` starts a case for Bart (`39001010001`), Bart finds it under
"My cases", submits the first form, and after `homer` sends it back, resubmits the correction. Each
run leaves a person and cases behind, and Bart's cases accumulate, so the second test opens the first
vehicle registration card in his list.

```bash
E2E_BASE_URL=http://localhost:3000 E2E_ALLOW_WRITES=1 npx playwright test tests/assisted-case.spec.ts
```

## Notification journeys

`tests/notifications.spec.ts` takes one case of each service from a send-back to a withdrawn
certificate, under the same rule as the Spanish journey. Bart's page stays open and is never
reloaded while `homer` acts in the back office: the send-back must appear in the open list, and the
fee, the certificate and the withdrawal on the open case page. It also checks that the rosette is
sealed, that the certificate email is in Mailpit (`E2E_MAILPIT_URL`) and that the back office has no
notifications.

```bash
E2E_BASE_URL=http://localhost:3000 E2E_ALLOW_WRITES=1 npx playwright test tests/notifications.spec.ts
```

## Registration journey

`tests/registration.spec.ts` registers a real account (a unique username each run), signs out and in
again, and checks that a taken username is refused. These two tests follow the same rule as the
Spanish journey: they run only with `E2E_ALLOW_WRITES=1` and a localhost `E2E_BASE_URL`. The
registration-link tests only open the login page and run against any target. They cover `en` and
`es`, the locales whose branding ships `brand.json`; the login theme offers no other.

## Password-reset journey

`tests/password-reset.spec.ts` registers an account, asks for a password reset on the login page,
takes the link from the mail in Mailpit, sets a new password, and checks that the old password
fails, the link works only once and an unknown address gets the same confirmation and no mail. It
follows the same rule as the registration journey (`E2E_ALLOW_WRITES=1`, localhost base URL) and
reads Mailpit at `E2E_MAILPIT_URL`, so the stack must send Keycloak's mail to Mailpit (no
`KEYCLOAK_SMTP_HOST` set):

```bash
docker compose --profile dev up -d mailpit-ui
E2E_BASE_URL=http://localhost:3000 E2E_ALLOW_WRITES=1 npx playwright test tests/password-reset.spec.ts
```

## Keycloak persistence check

`persistence/check.sh` is not Playwright. It starts only postgres, keycloak and the realm sync in a
throwaway compose project and proves that accounts, the realm sync and the secrets behave across
an image-changing `up -d`, a restart and a recreate of Keycloak (CI job `keycloak-persistence` in
`.github/workflows/quality.yml`). Locally:

```bash
e2e/persistence/check.sh docker-compose.yml                  # prints PERSISTENCE-OK
e2e/persistence/check.sh deploy/docker-compose.yml
e2e/persistence/check.sh docker-compose.yml --without-db     # must print PERSISTENCE-FAIL
```

It publishes Keycloak on `127.0.0.1:18180` (`KC_CHECK_PORT`) and needs docker compose 2.24 or newer,
curl, openssl and node.
