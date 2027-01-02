# Security baseline

Requirements for a stable release. The last column is the state on 2026-12-30.

| Requirement | State |
|---|---|
| `user` build, SELinux enforcing, no root, ADB off by default | Not started |
| Verified boot with rollback protection and a device-verified safe relock | Not started |
| Separate keys for platform, APK, filters and OTA, kept out of the repository | No keys exist |
| No analytics, ads, advertising ID or background crash upload | True of the app shell |
| Every expected connection listed with purpose and off switch | The app makes none. It has the `INTERNET` permission for the forwarder, which is switched off |
| Cleartext traffic off, backups off | Set in the app manifest |
| No payloads, tokens or full URLs stored | Nothing is stored |
| Dependency checksums | Enforced by Gradle, tested |
| SBOM, dependency vulnerability scan, secret scan in CI | Not started |
| Fuzzing of packet, DNS and filter parsers | Packets: minutes of fuzzing, more needed. DNS and filters: not started. Required before those parsers see real traffic |
| Disclosure contact and patch deadlines | Not set |

## Release blockers

Unapproved sensor delivery, policy bypass within claimed coverage, key compromise, a monitor that fails silently, broken emergency calling.

## Expected AOSP connections to audit in phase 1

DNS, captive portal check, network time, certificate checks, assisted GPS, WebView updates and vendor services. Record the destination, trigger, fields and off switch for each.
