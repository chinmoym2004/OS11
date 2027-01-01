# Roadmap

Two tracks run in parallel after phase 0. A phase closes only when the evidence in section 8 of `CLAUDE.md` exists. [STATUS.md](STATUS.md) records that evidence.

| Phase | App track | OS track | State |
|---|---|---|---|
| 0 Discovery | Toolchain, app shell, policy evaluator | Version choice, source map, threat model | Done, except that no OS source has been read |
| 1 Baseline | Install the APK on a stock emulator, measure a baseline | Clean AOSP build, Cuttlefish boot | App: launch test passes on API 29, 34 and 36, baseline not measured. OS: blocked, no Linux build host |
| 2 Camera gate | n/a | SensorGuard and trusted dialog | Not started |
| 3 Microphone and calls | n/a | Audio gate, call policy, indicators | Not started |
| 4 Traffic | Local VPN forwarding, live view | Native flow instrumentation | App: VPN life cycle prototype, and a lab app that forwards on emulators. OS11Shield forwards nothing. OS: not started |
| 5 DNS and firewall | DNS engine, signed filter updates, tracker scan | Native enforcement of the same policy | Not started |
| 6 Browser | Protected browser, YouTube web fixtures | Reuse in the OS11 browser | Not started |
| 7 Privacy Center | Full UI, independent update | Bridge, preinstall | Not started |
| 8 Hardware | App compatibility matrix | One physical device port | Not started |
| 9 Production | Signed release | OTA, audit, patch process | Not started |

## Next on the app track

1. Measure the baseline traffic and performance that phase 1 requires.
2. Bring gVisor into OS11Shield behind an off-by-default switch, with the tunnel reader that fixes its lost UDP sizes (R18), the check for damaged UDP, and the fixes and fuzzer from the fuzzing round. [ADR 0004](docs/decisions/0004-browser-and-packet-stack.md) lists the conditions.
3. Prototype blocking `webRequest` in embedded GeckoView.
4. Run the instrumented tests in CI on emulators. CI only builds and runs host tests today.

Item 3 is a small experiment that comes before the design that depends on it. Two are done: the [packet stack comparison](test-results/packet-lab-debug/emulators-api29-34-36-arm64/forwarding/README.md) and the VPN service timing, see its [results](test-results/0.1.0-phase0-debug/emulator-api36-arm64/vpn-lifecycle/README.md).

## Next on the OS track

1. Provide an x86-64 Linux host with KVM, at least 64 GB RAM and 400 GB free. 128 GB and 2 TB NVMe are preferred.
2. Run `scripts/setup/check-host.sh --require os` on it until it passes.
3. Get approval for the AOSP download, then sync the pinned tag and save the resolved manifest.
4. Build and boot unmodified Cuttlefish. Record boot, traffic and performance baselines.
5. Read the camera path in source and replace the unread entries in the [sensor guard source map](docs/architecture/sensor-guard.md).
