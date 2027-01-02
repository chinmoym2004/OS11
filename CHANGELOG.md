# Changelog

Nothing has been released.

## Unreleased

### Changed
- The source repository is public, and security problems can be reported privately through GitHub.
- The project and the operating system are now called OS11. They were AadiOS.
- The app is now called OS11Shield. It was AadiShield. Its application ID changed from `com.aaditech.aadishield` to `com.aaditech.os11shield`, so Android treats it as a different app: uninstall any earlier debug build yourself.

### Fixed
- The build now works with an empty Gradle cache. Four dependency checksums were missing.

### Added
- The gVisor packet forwarder is in OS11Shield's source, switched off. The normal build leaves it out, nothing in the app turns it on, and ordinary traffic does not go through the VPN. The app now requests the `INTERNET` permission for it.
- Packet lab: fuzzers for both packet stacks, and fixes for the five faults they found.
- Packet lab: damaged UDP packets no longer use up gVisor's flow slots.
- Packet lab: gVisor no longer loses IPv4 UDP payloads of 1473 to 1475 bytes.
- Packet lab: a separate test app that forwards TCP, UDP and QUIC through gVisor and smoltcp on Android 10, 14 and 16 emulators. gVisor was chosen. The normal build leaves the lab out.
- Prototype of the local VPN life cycle with Start, Pause, Resume and Stop, tested on Android 10, 14 and 16 emulators. It does not forward, filter or protect anything. The app now requests three permissions for it.
- Instrumented launch test, passing on Android 10 and 16 emulators.
- Apache 2.0 licence, code of conduct, issue and pull request templates, and a GitHub Actions build.
- Reference policy evaluator with the five-tier decision order, and golden vectors with a JSON schema.
- OS11Shield app shell. It has no protection, and says so on screen.
- Gradle build with pinned versions, a pinned wrapper checksum and SHA-256 verification of every dependency.
- Read-only host check with separate verdicts for the app and the OS.
- First emulator evidence: the debug app installs and launches on stock Android 16.
- Phase 0 architecture, security, compatibility and release documents.

### Fixed before first use
The status bar icons were unreadable in light mode on Android 15 and later.

An independent review of the evaluator found 11 ways its answers could be wrong. Nine were fixed in code and have regression vectors. Two depend on the caller and are recorded as R05 and R06 in the [risk register](docs/development/risk-register.md).

A second review found 8 more. All are fixed and have tests.

- Allowed when it should block: ports 1 to 65535 counted as a narrow rule, NAT64 detection could be switched off, an allow could require an unknown interface, and unknown roaming or metering could not be expressed.
- Blocked when it should allow: Wi-Fi only and mobile only stopped loopback traffic, and blocking the LAN stopped queries to the app's own resolver.
- Prompts and labels: a server name chosen by an app could turn a silent denial into a prompt, a reused UID could inherit another app's prompt key, and labels mentioned restrictions on other apps.
