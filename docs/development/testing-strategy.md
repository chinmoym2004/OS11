# Testing strategy

Claims come from tests at the matching level. An emulator result never stands in for a phone.

| Level | Tool | Today |
|---|---|---|
| Policy vectors and properties | JUnit on the JVM | 14 tests, 110 decision vectors |
| Fault injection | Break one rule, expect a failing test | 81 of 81 caught, by a throwaway script |
| App unit | JUnit | 1 linking test |
| Instrumented app | Stock emulators, API 29 and up | 18 tests on API 29, 34 and 36: 3 for launch, 11 for the VPN life cycle, 4 for the forwarder. Some run only with `-Pos11.forwarder`, one only without. The status bar test runs only from API 35. A second VPN in the test APK plays the rival app |
| Packet stacks | Packet lab on emulators, API 29, 34 and 36 | 70 checks across two stacks, with four known gaps. Run by hand, not in CI |
| Packet fuzzing | Go's built-in fuzzing for gVisor, our own random tests for smoltcp | Minutes of fuzzing on a Mac, [five faults found and fixed](../../test-results/packet-lab-debug/emulators-api29-34-36-arm64/forwarding/README.md#fuzzing). gVisor also gets a minute in CI. smoltcp is run by hand |
| Platform | Atest, CTS and VTS on Cuttlefish | Blocked |
| Physical | Phone, router and test server counters | None |

## Acceptance tests by phase

| Phase | IDs from `CLAUDE.md` section 9 |
|---|---|
| 2 | S01, S02 and the camera rows of S03 |
| 3 | The rest of S03 |
| 4 | N01, N03 |
| 5 | N02, D01, D02 |
| 6 | B01 |
| 7 | U01, U02, P01 |
| 8 and 9 | R01, and everything repeated on hardware |

## Evidence

Store it in `test-results/<build>/<device>/<case>` with expected and actual results, timestamps, hashes, versions and steps. Raw captures go in a `raw` folder, which Git ignores. Judge network tests by the server's or router's counters, not by our own.

## Rules

- A sensor test begins with an app that already holds the Android permission. Otherwise it only tests Android.
- "Blocked" needs a server that saw nothing, plus a control request that did arrive.
- Performance needs three runs or more, with device, thermal state, network and variance recorded.
- Use a dedicated emulator. Never test on a personal phone or another project's emulator.
