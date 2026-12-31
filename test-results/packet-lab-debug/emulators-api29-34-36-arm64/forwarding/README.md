# Forwarding through gVisor and smoltcp on Android 10, 14 and 16

Date: 2027-01-01. Result: **both stacks forward real traffic, on virtual hardware only**. This says nothing about physical phones, mobile networks or battery life.

This is the [packet lab](../../../../prototypes/packet-stack/README.md), a separate test app. OS11Shield itself still forwards nothing.

| Item | API 29 | API 34 | API 36 |
|---|---|---|---|
| Fingerprint, `Android/sdk_phone64_arm64/…:userdebug/test-keys` | `emulator64_arm64:10/QSR1.211112.002/7910984` | `emu64a:14/UE1A.230829.036.A1/11228894` | `emu64a:16/BE2A.250530.026.D1/13818094` |
| Kernel | 4.14.175 | 6.1.23 | 6.6.66 |
| Checks run, both stacks together | 52 | 52 | 52 |
| Passed / skipped / failed | 50 / 2 / 0 | 52 / 0 / 0 | 52 / 0 / 0 |

The two skipped checks are QUIC, which needs Android 14 or later in this test. "Passed" includes the four known gaps below: those checks pass because the stack fails in the expected way.

Lab APK SHA-256: `4f9f4c95e58be61ede3f7370382190afd45f760203c62383a01b5699f9c104eb`, built from uncommitted code on top of `0f4d90f`. Go 1.27.5, gVisor `v0.0.0-20261230075105-b7ef2534a0ae`, Rust 1.101.0, smoltcp 0.14.0, NDK 28.2.13676358.

## What works on both stacks

- TCP and UDP echo over IPv4 and IPv6. A slow side stalls the other side instead of filling memory.
- Half-closed connections, refused connections, resets, and stopping with connections open.
- UDP up to 60,000 bytes over IPv4, and answers that keep their sender's address.
- Idle UDP is forgotten. Connections over the limit of 512 are refused.
- Name lookup and HTTPS to `example.com`, and echo to a server on the host computer, with every connection of the emulator going through the tunnel. No forwarding loop.
- QUIC: 5 of 5 requests to `cloudflare-quic.com` used HTTP/3, per stack, on API 34 and 36.
- 20,000 damaged packets cause no crash, and wrong checksums are dropped.
- Apps cannot use the tunnel to reach the forwarder's own loopback addresses.

## Known gaps

All of them lose the packet. None lets it bypass the tunnel.

| Stack | Gap | Cause |
|---|---|---|
| gVisor | IPv4 UDP payloads of 1473 to 1475 bytes are lost at MTU 1500. 1473 was tested, the other two follow from the code | `link/fdbased` drops an IPv4 packet with under 4 bytes after its header, even when it is a last fragment |
| smoltcp | IPv6 UDP payloads above 1452 bytes | No IPv6 fragment reassembly |
| smoltcp | IPv6 packets with destination options | Only the hop-by-hop header is skipped |
| smoltcp | IPv6 atomic fragments | No IPv6 fragment handling |

## Speed

Emulator to a server on its own loopback, 3 seconds × 3 rounds. Ranges cover two runs on API 36 and the rounds of one run on API 29. The Mac had other work running (load average about 7), so read these as a comparison, not as absolute figures. Measured before the final clean rebuild of the same source.

| | Direct | gVisor | smoltcp |
|---|---|---|---|
| API 36 download, Mbit/s | 46,360–46,474 | 1,403–1,558 | 3,610–3,937 |
| API 36 upload, Mbit/s | 39,234–40,392 | 1,629–1,778 | 9,411–9,941 |
| API 36 CPU ms per MB, down / up | n/a | 4.43–4.93 / 2.95–3.41 | 1.54–1.76 / 0.65–0.69 |
| API 36 TCP round trip, p50 / p95 µs | 101 / 130 | 374–389 / 523–585 | 202–234 / 252–347 |
| API 36 TCP connect, p50 / p95 µs | 345 / 1,090 | 896–913 / 2,211–2,612 | 929–937 / 1,530–1,955 |
| API 36 UDP round trip, p50 / p95 µs | 128 / 190 | 391–410 / 545–581 | 215–237 / 279–317 |
| API 29 download, Mbit/s | 51,028–57,167 | 1,497–1,507 | 4,204–4,637 |
| API 29 upload, Mbit/s | 42,239–48,693 | 1,844–2,042 | 7,969–8,100 |
| API 29 CPU ms per MB, down / up | n/a | 7.03–7.16 / 4.51–5.15 | 1.71–1.88 / 0.98–1.00 |

Direct loopback skips the tunnel and uses very large segments, so it is a ceiling and not a fair rival. Speed was not measured on API 34. The under 5% throughput loss target in `CLAUDE.md` needs a phone and a real network.

## Memory and size

API 36, one run, in KiB of private dirty memory for the whole lab process.

| | gVisor | smoltcp |
|---|---|---|
| Before start | 20,636 | 14,092 |
| Running, idle | 22,792 | 16,208 |
| 200 connections | 34,624 | 17,588 |
| Peak during 8 downloads | 38,508 | 17,792 |
| Afterwards | 35,124 | 13,676 |
| CPU in 5 s idle | 5 ms | 4 ms |
| Library in the APK, arm64 / x86_64 bytes | 6,347,464 / 6,593,480 | 433,952 / 467,240 |

## Do the tests notice broken forwarding?

Each fault was built into both stacks. Every one made the matching check fail on both, while an unrelated control check still passed.

| Fault | Check that failed |
|---|---|
| Upstream sockets not protected | Host echo, HTTPS |
| Data corrupted | TCP echo |
| Checksums ignored | Wrong checksum |
| Half-close not passed on | Client and server half-close |
| Connection limit and idle timeout removed | Limit, idle UDP |
| Loopback and "any" addresses allowed | Loopback |

On gVisor, removing only our loopback check changes nothing, because gVisor drops loopback addresses itself. The test fails there only once the check for `0.0.0.0` is removed too.

## Not tested

Phones, Wi-Fi to mobile handover, captive portals, Private DNS, metered networks, long runs, battery, app identification, IPv6 internet access, and x86_64 (built only). No fuzzing beyond the 20,000 damaged packets.

Steps are in the [packet lab README](../../../../prototypes/packet-stack/README.md).
