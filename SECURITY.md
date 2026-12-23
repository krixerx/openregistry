# Security policy

OpenRegistry is a proof of concept. The accepted demo exemptions (seeded users,
default secrets, a shared demo inbox) are listed in
[`docs/security.md`](docs/security.md); they are known and need no report.

## Reporting a vulnerability

Do not describe the weakness in a public issue or pull request. Open an issue
titled "Security contact request" that says only which module is affected, and
the maintainer will arrange a private channel for the details.

Please include in the private report:

- the commit or image tag you tested;
- the steps to reproduce it, on your own local stack;
- what an attacker gains.

Do not test against the hosted demo beyond normal use, and do not access other
people's data there.

## Supported versions

Only the current `main` branch gets fixes.
