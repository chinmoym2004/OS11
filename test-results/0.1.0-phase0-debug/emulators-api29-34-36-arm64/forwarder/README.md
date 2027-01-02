# Packet forwarder in OS11Shield on Android 10, 14 and 16

Date: 2027-01-01. Result: **pass, on virtual hardware only**. This says nothing about physical phones.

gVisor is now part of OS11Shield's source, in [`native/forwarder`](../../../../native/forwarder). It **is off, protects nobody and filters nothing**:

- The normal build leaves it out. `-Pos11.forwarder` puts it in.
- Even then no screen or setting turns it on. Only tests do, and a new process starts with it off.
- The VPN still routes documentation addresses only (`192.0.2.0/24` and `2001:db8::/32`), never ordinary traffic.

Built from uncommitted changes on top of `5491f19`, with Go 1.27.5 and NDK 28.2.13676358. The emulators are the ones of the [VPN life cycle run](../../emulator-api36-arm64/vpn-lifecycle/README.md).

| | Without forwarder (normal) | With forwarder |
|---|---|---|
| Debug APK | 2,985,675 bytes | 15,975,262 bytes |
| Debug APK SHA-256 | `31272fa83a5e278695c859276b69ed5e7403566fa64894e361c3356e800513a4` | `874e99b00afe278a043b0a022960887af626388b2dd3aa585d979000569ae4bf` |
| Release APK, unsigned | 2,454,714 bytes, no native library | 15,449,745 bytes, both processor types, uncompressed |
| API 29: passed, skipped | 11, 7 | 16, 2 |
| API 34: passed, skipped | 11, 7 | 16, 2 |
| API 36: passed, skipped | 12, 6 | 17, 1 |

No test failed. Skipped are the tests meant for the other build, and the status bar test below API 35. The library is aligned for 16 KB memory pages. That was checked in the files, not on a device with such pages.

## What the tests show

- The forwarder is off in a fresh process, and its library is not loaded.
- With it on, packets for the test addresses reach it. It stops when another VPN takes over.
- UDP passes both ways with 1400 bytes. TCP connects to a server on the device.
- Connections to the device's own loopback address never arrive.
- The lab-only redirect is refused, and so is a second tunnel.
- A build without the forwarder reports a failure when it is turned on. It does not pretend to run.

The UDP, TCP, loopback and refusal tests feed packets in directly, not through Android's VPN. The [packet lab](../../../packet-lab-debug/emulators-api29-34-36-arm64/forwarding/README.md) tests the same code through a real tunnel, in more depth.

## Does a broken version get caught?

One scratch copy skipped the step that keeps the forwarder's own connections out of the VPN. A single test packet then went round until all 512 flow slots were full. The tunnel test failed on all three versions.

In that overloaded state, closing the forwarder took 33 to 47 ms (six stops). It runs on the app's main thread, so a stop can drop a few frames.

## Checks on the Mac

| Check | Result |
|---|---|
| Go tests, also with the race detector | Pass |
| Fuzzing, 40 seconds | 818,541 inputs, no failure |
| `gofmt`, `go vet` | Clean |
| Policy tests, lint, app unit test, debug, release and test APKs, both builds | Pass |

## Packet lab after the move

All 76 tests pass on each emulator, with 4 skipped on API 29 and 2 each on API 34 and 36.

The first run had one failure, on API 29. It was a mistake in the test. All data arrived intact, but the test read the byte counter before the last bytes were counted. It now waits for the connection to close first. The corrected echo tests passed 8 times on each emulator, and then the whole lab passed.

## Found on Android 10: an update that adds internet access

The app now requests the `INTERNET` permission. On the Android 10 emulator, updating an installed copy from before this change left the app without network access until a restart. A fresh install works, and so do updates on API 34 and 36. Nobody has a released version, so nobody is affected, but see R21 in the [risk register](../../../../docs/development/risk-register.md).

## Not tested

Phones, other Android versions, ordinary traffic, speed, memory and battery in this app, long runs, network changes. The GitHub job for this build has not run yet.

## Reproduce

```bash
./gradlew -Pos11.forwarder :apps:os11shield:assembleDebug :apps:os11shield:assembleDebugAndroidTest
```

Then on a dedicated emulator:

```bash
ANDROID_SERIAL=emulator-5580 ./gradlew -Pos11.forwarder :apps:os11shield:connectedDebugAndroidTest
```

This run used `adb install` and `am instrument` with the same APKs instead of that Gradle task.
