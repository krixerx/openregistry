## What and why

<!-- One change, one ticket. COL-<n> also goes in the title. -->

## Kind of change

<!-- Keep one. See CONTRIBUTING.md. -->

- [ ] OpenSpec proposal only: `openspec/changes/<name>/`, no implementation
- [ ] Service change: spec under `docs/business/services/` plus `/service-builder` output, or a Patchbay package
- [ ] New service: OpenSpec change `openspec/changes/<name>` accepted
- [ ] Core change: OpenSpec change `openspec/changes/<name>` accepted
- [ ] Small core fix: no new endpoint, file format, field, dependency, pattern, security change or skill rule
- [ ] Dependency update

## Checklist

- [ ] Based on `main`, holds only this change's commits
- [ ] `quality.yml` checks pass locally (commands in `CLAUDE.md`)
- [ ] Spec and generated files changed together; nothing generated was hand-edited
- [ ] Tests prove the change; a security fix has a negative test
- [ ] Docs updated in this pull request
- [ ] `/review` verdict: <!-- PASSED / ALLOWED WITH WARNINGS (answer each warning) -->
