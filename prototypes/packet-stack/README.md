# Packet lab

A test bench that forwards VPN traffic through two packet stacks, gVisor netstack and smoltcp, to choose one for OS11Shield. The outcome is in [ADR 0004](../../docs/decisions/0004-browser-and-packet-stack.md) and the numbers are in the [test results](../../test-results/packet-lab-debug/emulators-api29-34-36-arm64/forwarding/README.md).

**It is not a product.** It has no filtering, no app identification and no screen. Tests start it. Use it on emulators only: its all-traffic mode sends every connection of the device through experimental code. It never records payloads.

| Part | Purpose |
|---|---|
| [`native/forwarder`](../../native/forwarder) | Forwarder on gVisor netstack, with its own tunnel reader in `link.go`. OS11Shield uses the same code |
| `rust/` | Forwarder on smoltcp, with the connection tracking that smoltcp leaves to us |
| `fwd.h` and `jni_android.c`, also there | The interface both share, so one app and one set of tests drive both |
| `app/` | The VPN service and the tests |
| `echo.py` | Echo server for the computer that runs the emulator |

## Build

Needs Go 1.27.5, Rust 1.101.0 with the targets `aarch64-linux-android` and `x86_64-linux-android`, and NDK 28.2.13676358. The project's normal build needs none of these and leaves the lab out.

```bash
ANDROID_NDK="$ANDROID_HOME/ndk/28.2.13676358" prototypes/packet-stack/build.sh
```

```bash
./gradlew -Pos11.prototypes :prototypes:packet-stack:app:assembleDebug :prototypes:packet-stack:app:assembleDebugAndroidTest
```

## Test

Start the echo server first. Emulators reach it as `10.0.2.2`.

```bash
python3 prototypes/packet-stack/echo.py 17007
```

Install both APKs on a dedicated emulator with `adb -s <emulator> install -r`, then run everything except the measurements:

```bash
adb -s "$ANDROID_SERIAL" shell am instrument -r -w -e echoPort 17007 -e notClass com.aaditech.os11.packetlab.MeasurementTest com.aaditech.os11.packetlab.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Three tests use the internet (`example.com` and `cloudflare-quic.com`) or the echo server. To run one test on both stacks use `-e tests_regex '.*name.*'`, because the names end in the stack.

A "KNOWN GAP" in the output is a check that a stack fails today. The test turns red when the gap closes, so it cannot go stale.

## Fuzz

Both fuzzers run on the computer, without Android. They were only tried on a Mac. A plain `go test .` or `cargo test` runs each for a few seconds.

gVisor, guided by code coverage. Without `-fuzzminimizetime 1x`, Go spends most of the time shrinking inputs.

```bash
(cd native/forwarder && go test -run XXX -fuzz FuzzPackets -fuzztime 60s -fuzzminimizetime 1x .)
```

gVisor, one forwarder kept busy, with the race detector:

```bash
(cd native/forwarder && go test -race -run Test -soak 30s .)
```

smoltcp. It needs the buffer sizes that `build.sh` sets, and many open files:

```bash
(ulimit -n 8192; cd prototypes/packet-stack/rust && SMOLTCP_REASSEMBLY_BUFFER_SIZE=65535 SMOLTCP_REASSEMBLY_BUFFER_COUNT=8 SMOLTCP_FRAGMENTATION_BUFFER_SIZE=65535 SMOLTCP_ASSEMBLER_MAX_SEGMENT_COUNT=32 FUZZ_SECONDS=30 cargo test --release --locked -- --nocapture)
```

Go saves a failing input under `native/forwarder/testdata/fuzz`. Keep it as a test case once the cause is fixed. The random tests print a seed: repeat a run with `-seed` in Go or `FUZZ_SEED` in Rust. Timing can still differ.

## Licences

gVisor is Apache-2.0, its Go dependencies are BSD-3-Clause or Apache-2.0, smoltcp is 0BSD and its dependencies are permissive too, mostly MIT or Apache-2.0. Nothing is copied from the GPL projects listed in the [licence study](../../docs/development/upstream-and-licences.md).
