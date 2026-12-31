# Security

There is no released product, so there are no supported versions.

**To report a vulnerability**, use "Report a vulnerability" on the repository's Security tab. Never put details in a public issue. If that button is missing, open an issue that only asks a maintainer to get in touch.

There are no response deadlines yet. An owner and deadlines must exist before the first preview release.

- [Threat model](docs/security/threat-model.md)
- [Security baseline](docs/security/security-baseline.md)
- [Risk register](docs/development/risk-register.md)

Never commit signing keys, device identifiers, traffic logs or local configuration. `.gitignore` covers the common file types, but it is not a secret scanner.
