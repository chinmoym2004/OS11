# Status

Last updated: 2027-01-01. Phase 0 done, phase 1 started on the app track.

Status words: **proposed**, **implemented** (code exists), **built**, **tested** (automated tests on the host), **tested on virtual hardware**, **verified on device**, **blocked**.

## Where things stand

| Item | Status |
|---|---|
| Policy evaluator, `modules/policy` | Tested |
| OS11Shield app shell | Tested on virtual hardware: an automated launch test passes on stock API 29, 34 and 36 emulators |
| VPN life cycle prototype | Tested on virtual hardware: API 29, 34 and 36. Start, pause, resume, stop, refusal and takeover work. It filters nothing |
| gVisor forwarder in OS11Shield | Tested on virtual hardware: API 29, 34 and 36. [Off, and left out of the normal build](test-results/0.1.0-phase0-debug/emulators-api29-34-36-arm64/forwarder/README.md). Only tests turn it on, for test addresses. Not measured on a phone |
| Packet lab, gVisor and smoltcp | Tested on virtual hardware: API 29, 34 and 36. [Forwards TCP, UDP and QUIC](test-results/packet-lab-debug/emulators-api29-34-36-arm64/forwarding/README.md), with known gaps, all in smoltcp. Fuzzed for minutes on the Mac, not on Android. The gVisor part is shared with OS11Shield |
| Dependency checksums | Tested: a clean copy builds, a tampered checksum fails the build |
| Host check | Tested on macOS. Its Linux path was only exercised with stubbed commands |
| Forwarding ordinary traffic, DNS, firewall enforcement, filters, browser, Privacy Center | Proposed |
| SensorGuard, native network enforcement, OS bridge | Proposed. No AOSP source has been read |
| Source repository | Public since 2026-12-31, with private vulnerability reporting on. No app or OS release has been published |
| AOSP build and Cuttlefish | Blocked: no suitable host |

**Nothing here protects a device today.**

## Host readiness

Command: `bash scripts/setup/check-host.sh`

| Track | Verdict | Reason |
|---|---|---|
| App | Ready | JDK 17.0.18, SDK platform 37.0, build-tools 36.0.0, Gradle wrapper 9.9.4. `JAVA_HOME` and `ANDROID_HOME` are not set by default on this Mac, so export them |
| OS | Blocked | macOS on arm64. AOSP needs x86-64 Linux, KVM and 400 GB free; this Mac had 127 GiB free. RAM (96 GB) is sufficient |

## Evidence

**Forwarder in OS11Shield, 2027-01-01:** [tests, sizes and limits](test-results/0.1.0-phase0-debug/emulators-api29-34-36-arm64/forwarder/README.md), in the working tree on top of `5491f19`. Both builds of the app pass the policy tests, lint, app unit test, all APK builds and the instrumented tests on API 29, 34 and 36. A new GitHub job builds, tests and fuzzes the forwarder. It has not run yet.

**Rename, 2026-12-31:** the app was called AadiShield and is now OS11Shield, with application ID `com.aaditech.os11shield`. Evidence recorded before that keeps the old name, paths and hashes. After the rename, in the working tree, the policy tests, lint, app unit test, and debug, release and test APK builds passed, and all 10 instrumented tests passed on the API 29, 34 and 36 emulators. Debug APK SHA-256: `598c15d433b43d2633e3200339035f004255e64569808c4cfcafa685865a52d4`. [GitHub built it](https://github.com/chinmoym2004/OS11/actions/runs/53015535712) as `0f4d90f` in 2m 22s.

Emulator runs, 2026-12-31: [VPN life cycle on API 29, 34 and 36](test-results/0.1.0-phase0-debug/emulator-api36-arm64/vpn-lifecycle/README.md), [automated launch test on API 29 and 36](test-results/0.1.0-phase0-debug/emulator-api29-arm64/instrumented-launch/README.md) and the earlier [manual launch on API 36](test-results/0.1.0-phase0-debug/emulator-api36-arm64/install-launch/README.md). With the VPN prototype in the working tree, the policy tests, app unit test, lint, debug build and release build passed again on 2026-12-31. GitHub then built it. The checks below ran on 2026-12-30, before a small theme change and the rename from AadiOS to OS11. After both, the policy tests, app unit test, lint, debug build and release build passed again in the working tree. The local clean-copy build and evaluator fault injection were not repeated.

With the packet lab in the working tree, the OS11Shield policy tests, lint, app unit test, and debug, release and test APK builds passed on 2027-01-01. After each of the two UDP fixes and the fuzzing fixes in the lab, the policy tests, lint, app unit test and debug build passed again. Its emulator tests were not repeated, because its code did not change. GitHub does not build the lab app.

Host: Mac Studio, Apple M3 Ultra, 96 GB, macOS 27.2.1. These runs came before the first commit, so there is no revision to cite.

| Check | Result |
|---|---|
| `:modules:policy:test`, `:apps:os11shield:lintDebug`, `testDebugUnitTest`, `assembleDebug`, `assembleRelease` in a clean copy, build cache off | Success, 97 tasks executed. The user-level Gradle dependency cache was warm |
| Policy tests | 14 passed, 0 failed, 0 skipped |
| Golden decision vectors | 110 cases, valid against the schema |
| Fault injection | 81 deliberate faults in the evaluator, all caught by the tests |
| App unit tests | 1 passed. It proves only that the app links the policy module |
| Android lint, warnings as errors | 0 issues |
| Debug APK | 2.9 MiB, target SDK 36. It requests four permissions: two for the foreground service, one for notifications and, since the forwarder, `INTERNET` |
| Release APK | 2.3 MiB, unsigned by design |
| Tampered JUnit checksum | Build failed as intended |
| [GitHub build](https://github.com/chinmoym2004/OS11/actions/runs/52933120623) of `79489a8`, 2026-12-31, Ubuntu 24.04: policy tests, lint, app unit test, debug, release and test APK builds | Success in 3m 18s |
| [GitHub build](https://github.com/chinmoym2004/OS11/actions/runs/53014859030) of `1f4c5ad`, the VPN prototype, 2026-12-31: same tasks | Success in 1m 51s |

The fault injection script was a throwaway and is not in the repository.

## Failures and corrections

- An independent review rejected the first evaluator with 11 findings. See the [changelog](CHANGELOG.md).
- A second independent review found 8 more, 4 of which let through traffic that should be blocked. All 8 are fixed and have tests. No third review has checked these fixes.
- The first emulator run showed white status bar icons on a near-white background in light mode. Fixed for API 35 and up and rechecked on API 36. API 29 is readable too. API 30 to 34 have not been looked at.
- The first GitHub build failed: checksums for three dependency files were missing, because they had been generated with a warm Gradle cache. Regenerated from an empty cache, which added four files. Their hashes match Maven Central. The earlier clean-copy build could not show this, because its cache was warm too.
- The first VPN test run hung on API 29: the test waited for a screen that had already closed itself. Fixed, and rerun on all three versions.
- While the VPN is paused, Android does not tell the app that another VPN took over. The app finds out only on Resume. The screen can say "paused" when the slot is already lost.
- Lint rejected the new app name: it reads "OS11" as a misspelt "OS!!". That check is switched off for the app name only.
- Two fault runs each missed one fault. Each now has a vector.

- One packet lab run failed because a deliberately broken build had left files in the build cache. That run was discarded, the cache separated and everything rerun.
- The packet lab found sizes and packet types that each stack loses. They are listed in its results. gVisor's lost UDP sizes (R18) are fixed in the lab. The new tests fail with the old reader and pass with the new one on all three emulators.
- gVisor opened a flow for a damaged first UDP datagram, so 512 of them blocked new flows. Fixed in the lab: the new tests fail with the old app and pass with the new one on all three emulators. They also showed that smoltcp accepts IPv6 UDP without a checksum.
- Fuzzing the packet lab found five faults, [all fixed there](test-results/packet-lab-debug/emulators-api29-34-36-arm64/forwarding/README.md#fuzzing). The worst: stopping gVisor could hang, one app could hold all connection slots for 2 minutes, and smoltcp stored unread answers without a limit. All 70 checks then ran on three emulators: no failures, two QUIC checks skipped on API 29.
- Three of the new or changed tests were wrong at first. One passed on the old, faulty app. Corrected and rerun.
- After the forwarder moved, one lab test failed on API 29. The data was intact: the test read a counter too early. Corrected, and the whole lab now passes on all three emulators.
- On the Android 10 emulator, an update that adds the `INTERNET` permission leaves the app without network access until a restart. This is R21. No released version is affected.
- One run of a deliberately broken app was discarded: it had not compiled, so the old app was tested. Corrected and rerun.
- The packet tests failed when run alone, because they relied on an earlier test for VPN consent. Fixed.

## Not done in phase 0

- The app has not run on a phone, or on any Android version other than API 29, 34 and 36.
- AOSP paths in the documents were confirmed to exist. Their code was not reviewed.
- Several facts are marked *not verified* in the documents that use them.
- No lockfiles, no SBOM. CI does not run the emulator tests.
- The names OS11 and OS11Shield, the application ID and trademark availability have not been checked for ownership.

## Next task

Smallest next build command:

```bash
./gradlew :modules:policy:test :apps:os11shield:assembleDebug
```

The packet stack is chosen: gVisor, see [ADR 0004](docs/decisions/0004-browser-and-packet-stack.md). It is in OS11Shield, switched off. Until its speed, memory and battery use are measured on a phone, the VPN must not get a default route. Next on the app track is the phase 1 traffic and performance baseline, which those measurements need for comparison. The OS track needs a Linux host first.

**Next unresolved engineering risk:** R01 in the [risk register](docs/development/risk-register.md). Whether SensorGuard can hold an unmodified app's camera open while the user decides, or must refuse and make the app retry, is unknown until the camera service is read and tested on Cuttlefish.
