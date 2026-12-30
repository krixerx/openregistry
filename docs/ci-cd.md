# CI/CD

**When to read this:** when a GitHub Actions run failed, when you want to
deploy the POC to its VM from GitHub instead of by hand, or when you are
setting that up for the first time. Pairs with
[`../deploy/README.md`](../deploy/README.md) (what the deployment bundle
is and how to install it) and [`deployment.md`](deployment.md)
(operating a deployment).

**Contents**
1. [The workflows](#the-workflows)
   - [CI path filters](#ci-path-filters)
2. [The deploy, step by step](#the-deploy-step-by-step)
3. [What to configure](#what-to-configure)
4. [First-time setup](#first-time-setup)
5. [Reaching a VM the runners cannot](#reaching-a-vm-the-runners-cannot)
6. [Rolling back](#rolling-back)
7. [Gotchas](#gotchas)

---

## The workflows

| Workflow | Runs when | Does |
|---|---|---|
| [`quality.yml`](../.github/workflows/quality.yml) | every PR; on `main` as the first job of `docker-publish.yml` (reusable workflow); Mondays 04:41 UTC; by hand | A first job, `changes`, picks the jobs a change's files can affect (see [CI path filters](#ci-path-filters)); a scheduled or manual run, a tag and any doubt run all of them. The jobs: `mvn verify` for `cib7`, `backend` and `document-service` (Spotless included), format/lint/typecheck/test/build for `frontend` and `mcp` (these include the checks of the service files), the person registry's SQL checks (`person-registry/test/run-tests.sh`), the check of the finished PDFs (`document-renderer/test/run-tests.sh`), the domain registry's SQL and HTTP checks (`domain-registry/test/run-tests.sh`, run when `domain-registry/`, `deploy/postgres/init/` or its token script changes) and the Keycloak persistence check. The same commands as the ones in `CLAUDE.md`, so a green local run means a green CI run. `ci-ok` is the one result to read: green when `changes` succeeded and every other job passed or was skipped. The Playwright suite in `e2e/` does not run in CI (`e2e/README.md`); only `e2e/persistence/check.sh` does. |
| [`docker-publish.yml`](../.github/workflows/docker-publish.yml) | every push to `main`, a `v<x.y.z>` tag, or by hand | Runs `quality.yml`, and only if it passes builds the twelve images, one complete image per module (`krixerx/openregistry-<module>` for frontend, backoffice, mobile, engine, backend, document-service, document-renderer, mcp, pdf-renderer, patchbay, person-registry and domain-registry; patchbay is the pinned Patchbay release with the integration packages), scans each with Trivy (fails on a fixable HIGH or CRITICAL vulnerability, before anything is pushed) and pushes them, each tagged `latest` and the commit's 7-character SHA, and on a `v<x.y.z>` tag also `<x.y.z>`. |
| [`security.yml`](../.github/workflows/security.yml) | every PR, every push to `main`, Mondays 05:17 UTC | `npm audit --audit-level=high` for `frontend`, `mcp`, `scripts` and `pdf-renderer`, and a Trivy filesystem scan (Maven poms, npm locks, committed secrets; HIGH and CRITICAL with a fix). Not a publish gate, so a new advisory turns it red without blocking unrelated merges. |
| [`codeql.yml`](../.github/workflows/codeql.yml) | **only when you ask** (`workflow_dispatch`) | CodeQL static analysis with the `security-extended` queries for `java-kotlin` (`cib7`, `backend`, `document-service`), `javascript-typescript` (`frontend`, `mcp`, `pdf-renderer`, `scripts`) and `actions`, all in build-mode none. Findings go to Security > Code scanning. Fails only if the analysis itself fails, not on findings. |
| [`deploy.yml`](../.github/workflows/deploy.yml) | after every green `docker-publish.yml` run of a push to `main`, or by hand (`workflow_dispatch`) | Ships the `deploy/` bundle to the VM over SSH and runs the host's `deploy.sh`. Builds nothing. |

[`dependabot.yml`](../.github/dependabot.yml) opens weekly update PRs for
Maven (`cib7`, `backend`, `document-service`), npm (`frontend`, `mcp`, `scripts`,
`pdf-renderer`), the Dockerfiles' base images, the images pinned in both
compose files, and the GitHub Actions themselves. Minor and patch bumps come
grouped; majors one at a time. MUI majors, Node majors and Java majors are
ignored on purpose (see the comments in the file).

Accepted image-scan findings go in a per-image Trivy YAML ignore file that
`docker-publish.yml` passes to that image's scan only (the matrix's
`trivyignores` field). Each entry names the CVE, the path it sits in, a
`statement` saying why, and an `expired_at` date, so the build turns red
again when the exception lapses. An image without a file is scanned with no
exceptions. The one file there is, `cib7/.trivyignore.yaml`, is empty
now: the engine's one accepted finding (Spring MVC's XsltView,
CVE-2026-47884) went with the move to Spring Boot 4. The Patchbay image
(`openregistry-patchbay`) has no file, so they are scanned
with no exceptions.

The file stays because `docker-publish.yml` names it; `security.yml` also
passes the cib7 one to the filesystem scan.

**Every push to `main` whose build is green is deployed**, documentation-only
pushes included. The deploy is a run of its own, so a failed deploy leaves the
build green and the images usable. A commit that is no longer the tip of
`main` when its build finishes is skipped: the newer commit's build deploys. If
that newer build fails, nothing is deployed until the next green one. A tag or
a manual build deploys nothing.


### CI path filters

Each quality job runs only when a changed file is one it reads.
[`.github/ci/paths.json`](../.github/ci/paths.json) holds the filter of every
job, one per matrix leg for `java` (cib7, backend, document-service), plus a list of paths no check reads. An entry is a
folder ending in `/` or an exact file; there are no globs. The filters follow
what each job's code reads, not folder names: a spec under
`docs/business/services/` runs the cib7 and backend legs, the frontend and mcp, and
`deploy/docker-compose.yml` runs the cib7 and document-service legs (their tests read it) and
the persistence check, which starts it.
[`.github/ci/select.mjs`](../.github/ci/select.mjs) applies the file in the
`changes` job and writes the selection, and the rule that decided it, to the
run summary.

**Which files are compared.** On a pull request, the whole pull request as it
would merge (`HEAD^1` to the merge commit), so a later push never hides an
earlier one. On a push to `main`, everything since the head commit of the last
successful `docker-publish.yml` push run on `main` (read through the Actions
API, so both workflows hold `actions: read`). That commit passed every check
its own changes selected, so a push after a failed one still runs what the
failed one broke. Renames count as a delete plus an add, so a file moved out of
a module still selects that module.

**Every job runs** (fail open) when any of these holds, and the summary names
the rule and the file:

- the run is manual (`workflow_dispatch`, on `quality.yml` or on
  `docker-publish.yml`), scheduled, or for a tag (in a called workflow the
  event and ref are the caller's);
- a changed file is under `.github/`, which includes the filter file and the
  script;
- a changed file is neither in a filter nor on the list of paths no check
  reads (a new top-level file, `.gitattributes`);
- the diff base cannot be found or trusted: the API call fails, no successful
  publish run exists, its commit is not in the history or not an ancestor of
  the pushed commit (a force push), or `git diff` fails.

**Paths no check reads**: `docs/` outside `docs/business/services/`,
`openspec/`, `.claude/`, the top-level `README.md`, `CLAUDE.md`, `AGENTS.md`,
`CONTRIBUTING.md`, `TODOS.md`, `.gitignore`, `docker-compose.yml`,
`docker-compose.dev.yml`, `deploy/traefik/`, `deploy/README.md`, `deploy/deploy.sh` (only `deploy.yml`
runs it), `deploy/backup.sh`, `deploy/backup.env.example`, `deploy/.env.example`, `deploy/graylog/`, and `e2e/`,
`mobile/`, `pdf-renderer/`, `patchbay/` and `scripts/` outside the folders a
filter names. A change to only these runs `changes` and `ci-ok`. `mobile/`,
`pdf-renderer/` and `scripts/` have no quality job; their images are still
built and scanned on every push to `main`, and `security.yml` still audits
`pdf-renderer` and `scripts`.

**The comment check.** `changes` runs `node scripts/check-comments.mjs` on every
run, because every module has comments: it fails when a header comment is longer
than three lines (`.claude/rules/code-comments.md`).

**The drift check.** `changes` also runs the script's own tests
(`node --test '.github/ci/*.test.mjs'`) and `node .github/ci/select.mjs
--check`, which fails, naming the path and the leg, when a path a module
names literally is not in that leg's filter: `existing("../…")` and
`Path.of("../…")` in the Java tests, `${project.basedir}/../…` in the poms,
`resolve(REPO_ROOT, '…')` and `'../…'` literals in the frontend,
`join(REPO_ROOT, '…')`, `join(repo, '…')` and `'../…'` literals in mcp, and the `./…` bind mounts of
the four services the persistence check starts. It also fails when an entry of
`paths.json` matches no file in git. A path built at run time from pieces is
not seen; the weekly full run is the net for that.

**When a test starts reading a new folder**, add the folder to that leg in
`paths.json` in the same change, and take it off the list of paths no check
reads if it is there. Run `node --test '.github/ci/*.test.mjs'` and
`node .github/ci/select.mjs --check` before pushing.

## The deploy, step by step

It starts by itself after a green build of `main`. By hand, for a rollback or a
check, dispatch it from **Actions → Deploy to VM → Run workflow**, or:

```bash
gh workflow run deploy.yml --ref main
gh run watch                       # follow it
```

Inputs, all optional:

| Input | Default | Meaning |
|---|---|---|
| `ref` | the dispatched commit | Commit, tag or branch of this repository to deploy. Its deploy kit, its branding and its images (all tagged with its 7-char SHA) follow from it. Name an older commit to roll back. A commit from before `packs/` was removed deploys only with its own `deploy.yml` (dispatch the workflow from that commit). |
| `skip_backup` | off | Skip the backup on the host: the `pg_dump` of all databases and the tar of the rustfs volume. The account count before and after the deploy still runs. |
| `preflight_only` | off | Run only the reachability and host-readiness checks, deploy nothing. |

What the run does:

1. **Preflight.** Prints the runner's egress IP, resolves the host,
   checks TCP 22, then logs in and reports the Docker version, the
   deploy directory and whether a `.env` is there. Then it runs this
   commit's `deploy.sh --check` from a temp dir against the live bundle
   (see below), so a host whose `routes.yml` or `.env` is not ready for
   this commit fails here, before the bundle is shipped. Always runs; a
   deploy never starts against a host it cannot reach or is not ready.
2. **Resolves the commit**: checks out `ref` and takes its 7-char SHA as
   `TAG`. The commit must hold `deploy/keycloak/openregistry-users-0.json` and
   `frontend/public/branding/brand.json`; one from before `packs/` was
   removed has neither and needs its own `deploy.yml`.
3. **Verifies the images exist**: every `<IMAGE_PREFIX>-<module>` under
   that SHA. The
   image names are read out of `deploy/docker-compose.yml` itself, so
   this check cannot drift from what compose will pull, and a tag nobody
   built fails the run in ten seconds instead of half-way through.
4. **Ships the bundle and the branding**: every git-tracked file under
   `deploy/` at that commit, plus `frontend/public/branding` as the host's
   `branding/`, as a tar over SSH. The branding's
   files are replaced whole, but the folder itself stays, because the running
   Keycloak has it mounted. Because the kit's list is `git ls-files`, a new tracked
   file ships without anyone remembering to add it here, and every per-host
   file is gitignored, so it cannot be clobbered by construction.
5. **Pins `IMAGE_PREFIX` and `TAG`** in the host's
   `.env` (and drops the old `IMAGE_TAG`, `PACK_IMAGE_PREFIX`, `PACK_TAG` and
   `CORE_TAG`). The only lines of `.env`
   this workflow ever writes, and they are about the *next* command
   someone types on the host: without them, a plain `docker compose up -d`
   there would silently move the whole stack to `latest`.
6. **Runs `deploy.sh --yes --no-git`** on the host: volume backup,
   `compose pull`, `up -d --remove-orphans`, then the public smoke tests
   and, inside the `patchbay` container, a check that its admin API lists
   `mail-send` and `pdf-render` active and nothing broken.
   Those tests run on the host deliberately — the runner's only route in
   is port 22, so probing from the runner would fail a good deploy.
7. **Asserts the running images are the expected builds**: every
   module's image carries the deployed commit, by the
   `org.opencontainers.image.revision` label
   rather than the image ID (an ID is the config digest in the classic
   image store and the manifest digest in the containerd one, so
   comparing IDs fails a perfectly good deploy).
8. On failure, prints `docker compose ps -a`. The containers' logs stay on the
   host, because the repository's run logs are public and the containers' hold
   personal data and capability links.

**Never touched on the host:** `.env` (beyond those two lines),
`traefik/dynamic/*.yml`, `traefik/certs/*`, `traefik/acme/`,
and `docker-compose.override.yml`. Hostnames, client secrets and
certificates stay the host's own state; no deployment secret has to be
stored in GitHub. Both realm files (`deploy/keycloak/openregistry-realm.json` and
`deploy/keycloak/openregistry-users-0.json`) always ship from the deployed commit:
`keycloak-config` applies the realm file on every `up`, so a stale host
copy would silently undo a realm change. A host-specific realm value
belongs in `.env`, as a `${VAR}` placeholder in the realm file.

## What to configure

Repository **variables** (Settings → Secrets and variables → Actions →
Variables) — these are not secret, but the workflow also accepts each as
a secret if you prefer:

| Name | Example | Notes |
|---|---|---|
| `VM_HOST` | `poc.example.com` | Hostname or IP of the VM. |
| `VM_USER` | `deploy` | SSH login. Must be in the `docker` group. |
| `VM_DEPLOY_DIR` | `/opt/openregistry/deploy` | Optional; that value is the default. |
| `IMAGE_PREFIX` | `docker.io/krixerx/openregistry` | Optional; that value is the default. The images, as `docker-publish.yml` names them (`<prefix>-<module>`). |

Repository **secrets**:

| Name | How to get it |
|---|---|
| `VM_SSH_PRIVATE_KEY` | The private half of a key whose public half is in `~/$VM_USER/.ssh/authorized_keys` on the VM. Paste it whole, or as one base64 line — the workflow accepts either and strips CRs. |
| `VM_KNOWN_HOSTS` | `ssh-keyscan <VM_HOST>` (without `-H`, so each line names the host in clear and can be checked). The first field must be exactly the `VM_HOST` value, or a comma-separated list containing it — a pin written for the hostname does not match when `VM_HOST` is the IP. **Required**: with it empty, every job that would log in fails before connecting (there is no trust-on-first-use). That failing run prints the scanned lines and their fingerprints for you; check the fingerprints against the VM before pasting them. |
| `DOCKERHUB_USERNAME`, `DOCKERHUB_TOKEN` | Already set for `docker-publish.yml`. The deploy uses them only so its tag check does not spend the shared runner's anonymous pull quota. |

The deploy job declares `environment: vm`, so GitHub records a
deployment per commit. Add a required reviewer or a wait timer under
Settings → Environments → vm if you want approval before each deploy;
the workflow needs no change for that. You can also set the environment's
URL there so the run links to the running app.

## First-time setup

```bash
# 1. On your machine: a key for CI alone, no passphrase (nothing can type one).
ssh-keygen -t ed25519 -f ~/.ssh/openregistry_deploy -C "github-actions deploy" -N ""

# 2. Authorise it on the VM, as the login the deploy will use.
ssh-copy-id -i ~/.ssh/openregistry_deploy.pub deploy@poc.example.com

# 3. The VM login must be able to drive Docker without a password prompt.
ssh deploy@poc.example.com 'id -Gn; docker compose version'

# 4. Paste the PRIVATE key into the VM_SSH_PRIVATE_KEY secret.
cat ~/.ssh/openregistry_deploy
```

Then pin the host key. Either run `ssh-keyscan <VM_HOST>` yourself, or run
the workflow with `preflight_only=true`: with `VM_KNOWN_HOSTS` empty it
prints the scanned lines and their fingerprints, then fails on purpose. In
both cases compare the fingerprints with the VM's own
(`ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub`, run on the VM) before
pasting the lines into the secret, then run the workflow again.

**If the key is rejected.** The secret is accepted raw, with stray blank
lines around it, or as one base64 line
(`base64 -w0 ~/.ssh/openregistry_deploy`, the shape that survives any terminal
and clipboard). Three things get pasted by mistake, and the run names
each rather than failing as "Permission denied" later: the **public**
half (a `.pub` file — that one belongs in `authorized_keys` on the VM), a
PuTTY **`.ppk`** (PuTTYgen → Conversions → Export OpenSSH key, then paste
that file), and a **passphrase-protected** key, which cannot work because
nothing in CI can type the passphrase.

The realm file's client secrets are placeholders filled from the host's
`.env` (`KEYCLOAK_*_CLIENT_SECRET`); `deploy.sh --check` refuses a public
host where one is unset or its published dev default. Changing one later
takes effect on the next deploy, because the realm sync runs on every
`up`. See [`../deploy/README.md`](../deploy/README.md#deploying-with-real-hostnames--tls).

**What this key can do.** Membership in the `docker` group is
root-equivalent on the target (`docker run -v /:/host` is all it takes),
so this is a root credential for that VM held in GitHub. Acceptable for a
POC host that holds no real data; for anything else, use a self-hosted
runner or a tailnet (next section) so the credential never has to be
reachable from the public internet.

## Reaching a VM the runners cannot

If preflight reports `22 BLOCKED`, GitHub's hosted runners cannot open
SSH to that host. Three ways out, best first:

1. **Self-hosted runner on the VM.** Install the runner on the host
   itself, change `runs-on: ubuntu-latest` to `runs-on: self-hosted` in
   both jobs of `deploy.yml`, and set `VM_HOST=127.0.0.1` with the
   runner's own user in `authorized_keys`. No firewall change, and no
   root credential leaves the machine.
2. **A tailnet or VPN.** Add a
   [`tailscale/github-action`](https://github.com/tailscale/github-action)
   step (with an OAuth client and a tagged ACL) before *Prepare SSH*, and
   point `VM_HOST` at the tailnet name. The host keeps port 22 closed to
   the internet.
3. **Allowlist GitHub's egress ranges.** `curl -s
   https://api.github.com/meta | jq -r '.actions[]'` lists them — several
   hundred CIDRs that change over time, and they are shared with every
   other GitHub customer. Workable, weakest of the three.

## Rolling back

Deploying an older build is a normal deploy of an older commit:

```bash
gh workflow run deploy.yml --ref main -f ref=04ea5f4
```

The run checks out that commit, so the deploy kit, the branding and the
images all come from it and match each other.

The images are immutable per commit, so this puts the exact previous
build back. Cases, documents and accounts stay in Postgres and RustFS, but a
schema a newer image already migrated is not rolled back, see below.

## Gotchas

- **A deploy can migrate the live database.** Cases survive a deploy in
  Postgres, but the engine, the backend and the document service run their pending Flyway migrations
  when the new image starts, and a CIB seven upgrade migrates the `ACT_*`
  tables, and a Keycloak upgrade migrates Keycloak's. `deploy.sh` takes a
  `pg_dump` of all six databases first; restoring one is in
  docs/deployment.md, Day-2 operations.
  The first deploy that brings Postgres starts with empty databases: the
  cases that were in the old in-memory H2 are gone.
- **`deploy.sh` runs with `--yes` here**, so the confirmation you get
  interactively on the host is not in the loop. The push to `main` is the
  confirmation.
- **An applied migration is frozen.** Flyway refuses a changed file it has
  already run, so editing a `V1` baseline stops the next deploy at startup. A
  schema change is a new migration, or the host's data is reset by hand first.
- **The realm file is applied on every deploy, the users file once.**
  `keycloak-config` brings clients, roles, groups, client scopes and realm
  settings to the shipped `openregistry-realm.json` on every `up`, and never
  touches an account that is not a client service account in that file.
  The seeded users file is read only when the realm is first created, so a
  user added to it later does not appear on an existing host.
- **Accounts, cases, persons and documents survive**: accounts in the `openregistry_keycloak`
  database, cases in `openregistry_cib7` and `openregistry_backend`, persons in
  `openregistry_persons`, registries in `openregistry_registry`, document records in `openregistry_documents`, their files in the `rustfs-data` volume. `deploy.sh` dumps the six databases and tars the volume into
  the deploy directory before touching anything unless you pass
  `skip_backup`, and fails the deploy if the realm holds fewer accounts
  afterwards. A good deploy keeps the five newest backups and removes this
  project's images of other commits that no container uses.
- **First boot is slow.** The engine waits for Keycloak to become
  healthy; `deploy.sh` allows five minutes before calling it a failure.
- **No image without green quality gates.** `docker-publish.yml` calls
  `quality.yml` first and builds nothing unless its `ci-ok` passes, so every
  published tag passed the checks the changes since the last published
  commit select (all of them on a tag, a manual run or in doubt) and the
  Trivy image scan. A red publish run therefore
  means `deploy.yml` will refuse that commit's tag as missing.
- **Inputs never reach a shell as text.** `deploy.yml` passes every
  `inputs.*` value to its scripts through `env:`, so a crafted tag or flag
  cannot finish someone else's shell line. Keep it that way when adding
  inputs.
- **The host's `.env` is edited in place without a backup copy**
  (`sed -i`, no `.bak`), and the run deletes a `.env.bak` that older runs
  left behind: a backup file would be a second, forgotten copy of every
  secret.
- **Host checks.** `traefik/dynamic/routes.yml` and `.env` are host-owned
  and never shipped, so they can fall behind the bundle. `deploy.sh`
  checks them before it touches anything, and `deploy.sh --check` runs
  only the checks. It fails when `routes.yml` still points at
  `frontend:80` or `mobile:80` (both listen on 8080 since the non-root
  images), lacks a middleware `routes.yml.example` defines, or is missing
  while the `tls` profile is on. On a public deployment
  (`PUBLIC_FRONTEND_URL` not localhost) it also fails when a secret that
  `deploy/docker-compose.yml` gives a dev default (`:-…change-me`, or any
  `*_SECRET`) is unset in `.env` or still that default: compose would
  otherwise run silently on a value published in this repo. The list is
  read from the compose file, so a new secret is covered automatically,
  and only variable names are printed. There it also wants
  `PATCHBAY_ADMIN_PASSWORD` of at least 20 characters and refuses
  `APP_REQUIRE_REAL_SECRETS=false`. On every run it checks the host's
  `patchbay-pack.env`, if there is one: only `MAPPER_URL_PACK_*`,
  `MAPPER_HEADER_PACK_*` and `MAPPER_SECRET_PACK_*` keys, and no URL to a
  platform service name. The workflow never writes or ships that file; secrets
  stay in the host's `.env` and `patchbay-pack.env`, so `deploy.yml`
  forwards none.
