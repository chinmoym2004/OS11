# OS11

An open source, privacy-first Android. It has two parts that share one privacy policy model:

- **OS11**: an AOSP distribution that asks before every camera or microphone use and enforces network policy in the OS.
- **OS11Shield**: a Privacy Center app with a local VPN firewall and DNS filter. The same APK is meant to run on stock Android phones and to ship preinstalled on OS11.

**Neither product protects a device yet.** Phase 0 is done: the shared policy evaluator works and is tested, and the app builds as a shell that says it is not protecting anything. See [STATUS.md](STATUS.md) for evidence and [ROADMAP.md](ROADMAP.md) for what comes next.

## Get involved

This is an early project and most of it is still to be built. [ROADMAP.md](ROADMAP.md) lists the next tasks for each track, and the app track needs only a normal computer. Start with [CONTRIBUTING.md](CONTRIBUTING.md).

## Build the app

You need JDK 17 and an Android SDK with platform 37. Check the host first; the script changes nothing:

```bash
bash scripts/setup/check-host.sh
```

Set `JAVA_HOME` and `ANDROID_HOME`, then:

```bash
./gradlew :modules:policy:test :apps:os11shield:lintDebug :apps:os11shield:testDebugUnitTest :apps:os11shield:assembleDebug
```

Building OS11 needs a separate x86-64 Linux machine. See [build environment](docs/development/build-environment.md).

To run the instrumented tests, start an emulator (API 29 or later) and name it explicitly, so no other attached device is touched:

```bash
ANDROID_SERIAL=emulator-5554 ./gradlew :apps:os11shield:connectedDebugAndroidTest
```

## Layout

| Path | Contents |
|---|---|
| `modules/policy` | Reference policy evaluator in plain Kotlin, no Android dependency |
| `contracts/golden` | Language-neutral test vectors every evaluator must pass |
| `contracts/schemas` | JSON schema for those vectors |
| `apps/os11shield` | The app shell |
| `native/forwarder` | Packet forwarder on gVisor, switched off and not in the normal build |
| `prototypes/packet-stack` | Test bench for the forwarder |
| `scripts/setup` | Host check |
| `docs` | Design, security, compatibility and release documents |

`CLAUDE.md` lists the full planned layout. Directories appear when they have content.

## Documents

- Architecture: [overview](docs/architecture/system-overview.md), [policy engine](docs/architecture/privacy-engine.md), [sensor guard](docs/architecture/sensor-guard.md), [network guard](docs/architecture/network-guard.md), [app and OS bridge](docs/architecture/os11shield-bridge.md), [browser](docs/architecture/browser.md), [filter updates](docs/architecture/filter-updates.md)
- Decisions: [foundation](docs/decisions/0001-aosp-foundation.md), [policy semantics](docs/decisions/0002-policy-semantics.md), [app toolchain](docs/decisions/0003-app-toolchain.md), [browser and packet stack](docs/decisions/0004-browser-and-packet-stack.md)
- Security: [threat model](docs/security/threat-model.md), [baseline](docs/security/security-baseline.md), [reporting](SECURITY.md)
- Development: [build environment](docs/development/build-environment.md), [AOSP version](docs/development/aosp-version-selection.md), [testing](docs/development/testing-strategy.md), [risks](docs/development/risk-register.md), [upstream and licences](docs/development/upstream-and-licences.md), [contributing](CONTRIBUTING.md)
- Compatibility: [apps](docs/compatibility/apps.md), [sensors](docs/compatibility/sensors.md), [network](docs/compatibility/network.md), [devices](docs/devices/device-support-strategy.md)
- Releases: [APK](docs/releases/apk.md), [OTA](docs/releases/ota.md), [filters](docs/releases/filters.md), [recovery](docs/releases/recovery.md)

## Licence

[Apache License 2.0](LICENSE). Third-party components and filter lists keep their own terms: see [upstream and licences](docs/development/upstream-and-licences.md).
