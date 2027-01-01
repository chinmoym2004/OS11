# Forwarding through gVisor and smoltcp on Android 10, 14 and 16

Date: 2027-01-01. Result: **both stacks forward real traffic, on virtual hardware only**. This says nothing about physical phones, mobile networks or battery life.

This is the [packet lab](../../../../prototypes/packet-stack/README.md), a separate test app. OS11Shield itself still forwards nothing.

| Item | API 29 | API 34 | API 36 |
|---|---|---|---|
| Fingerprint, `Android/sdk_phone64_arm64/…:userdebug/test-keys` | `emulator64_arm64:10/QSR1.211112.002/7910984` | `emu64a:14/UE1A.230829.036.A1/11228894` | `emu64a:16/BE2A.250530.026.D1/13818094` |
| Kernel | 4.14.175 | 6.1.23 | 6.6.66 |
| Checks run, both stacks together | 70 | 70 | 70 |
| Passed / skipped / failed | 68 / 2 / 0 | 70 / 0 / 0 | 70 / 0 / 0 |

The two skipped checks are QUIC, which needs Android 14 or later in this test. "Passed" includes the four known gaps below: those checks pass because the stack fails in the expected way.

Lab APK SHA-256: `7f597a6a74ac467be8de26f3f437c6f9505e16c8c7a9d0f8d51bb06991f5d350`, built from uncommitted code on top of `502f8ea`. Go 1.27.5, gVisor `v0.0.0-20261230075105-b7ef2534a0ae`, Rust 1.101.0, smoltcp 0.14.0, NDK 28.2.13676358.

## What works on both stacks

- TCP and UDP echo over IPv4 and IPv6. A slow side stalls the other side instead of filling memory.
- Half-closed connections, refused connections, resets, and stopping with connections open.
- UDP up to 60,000 bytes over IPv4, including sizes whose last fragment holds only 1 to 3 bytes, and answers that keep their sender's address.
- Idle UDP is forgotten. Connections over the limit of 512 are refused.
- Name lookup and HTTPS to `example.com`, and echo to a server on the host computer, with every connection of the emulator going through the tunnel. No forwarding loop.
- QUIC: 5 of 5 requests to `cloudflare-quic.com` used HTTP/3, per stack, on API 34 and 36.
- 20,000 damaged packets, and good packets cut at every length, cause no crash. No data from a cut packet is passed on, and wrong checksums are dropped.
- A damaged UDP datagram opens no flow. After 600 of them, more than the limit of 512 flows, a good one is still answered.
- Apps cannot use the tunnel to reach the forwarder's own loopback addresses.

## Known gaps

The first three lose the packet. The last one forwards a packet that should be dropped. None lets traffic bypass the tunnel.

| Stack | Gap | Cause |
|---|---|---|
| smoltcp | IPv6 UDP payloads above 1452 bytes | No IPv6 fragment reassembly |
| smoltcp | IPv6 packets with destination options | Only the hop-by-hop header is skipped |
| smoltcp | IPv6 atomic fragments | No IPv6 fragment handling |
| smoltcp | Accepts IPv6 UDP with a checksum of 0, which IPv6 does not allow in general | Found by the new checks. Treated as "no checksum", as on IPv4 |

One more, found by reading the code and not by a test: in our smoltcp forwarder, the first fragment of a datagram opens a flow before the checksum can be checked. Damaged fragments can therefore still use up flow slots there.

## Fuzzing

Random, damaged and hostile packets were sent to both forwarders on the Mac, with the real forwarder code and a stand-in for the tunnel and the servers. Each fuzzer mixes valid connections with damage, so it gets past the first checks. Neither fuzzer runs on Android. The fixes were then tested on the emulators.

| Final code | Amount | Result |
|---|---|---|
| gVisor, guided by code coverage, 45 s | 355,900 runs of up to 200 packets each, none slower than 1 s | No failure |
| gVisor, one forwarder kept busy, 10 to 30 s, also with Go's race detector | | No failure |
| smoltcp, packet inspection, 20 s | 76,340,040 packets | No failure |
| smoltcp, forwarding, 20 s | 786,068 packets in 67 rounds | No failure |

This is minutes of fuzzing, not days. It does not show that no faults are left.

It found these faults. All are fixed in the lab:

| Fault | Stack | Now |
|---|---|---|
| Stopping hung while an app had not finished opening a connection | gVisor | Stops at once |
| An unfinished connection held one of the 512 slots and a server socket for about 2 minutes, so one app could block the others | Both | Freed after 10 to 11 s |
| If apps did not read their answers, the forwarder stored them without a limit | smoltcp | Stops reading the tunnel until they are read |
| Port 0 was dialled. Only in the lab's mode that redirects traffic to local test servers | Both | Refused |
| The TCP counter could briefly read 513 | gVisor | Exactly 512 |

Eight new emulator checks, four per stack, cover the first four. Memory growth after up to 300,000 packets with unread answers, in KiB, each from one run:

| | API 29 | API 34 | API 36 |
|---|---|---|---|
| gVisor, which drops what does not fit | 6,040 | 5,892 | 6,188 |
| smoltcp, which stops after about 400 packets | 204 | 180 | 196 |

On the app before the fixes, API 34 only: smoltcp grew by 28,916 KiB and failed. Port 0 and the unfinished connections failed on both stacks. Stopping gVisor with unfinished connections did not return within the 30 s limit of the run.

Faults built in on purpose were caught: a UDP check that accepts everything in gVisor, and in smoltcp a wrong offset, a missing port 0 check and a wrong flow limit. The random smoltcp run missed the wrong limit, so a fixed test now covers it.

Mistakes in the tests themselves, now corrected:

- The memory check first allowed 30,000 KiB and passed on the old app at 29,040. The limit is now 12,000. This changed after the full run, so only the memory checks were repeated, on all three emulators.
- The damaged-packet test hung on API 29 and 36. It never read answers, and smoltcp now stops reading when answers wait. The test uses a socket pair, where a write then waits. According to our reading of Android's tunnel, a real one drops packets instead. That was not tested.
- The gVisor fuzzer reported two flows for one request. The server had refused the first, so opening a second was right. The input is kept as a test case.

One gVisor speed run on API 36 after the fixes: download 1,448–1,475 Mbit/s, upload 1,989–2,118, UDP round trip p50 435 µs. That is within the spread of earlier runs. smoltcp speed was not measured again.

## Fixed: damaged UDP used up flow slots in gVisor

gVisor's UDP forwarder opened a flow, with its upstream socket, before it checked the datagram. Nothing was sent on that socket, but 512 damaged datagrams blocked all new flows until the idle timeout. The lab now checks length and checksum first, in [forwarder.go](../../../../prototypes/packet-stack/go/forwarder.go). gVisor itself is unchanged.

The same tests ran on all three emulators with the app before and after the fix, with the same result on each:

| gVisor check | Before | After |
|---|---|---|
| 600 damaged datagrams, then a good one, IPv4 and IPv6: wrong checksum, length too large, length too small | Fails at the wrong checksum | Passes |
| Packets cut at every length open no UDP flow | Fails, 2 flows | Passes |
| IPv6 UDP without a checksum opens no flow | Fails, 1 flow | Passes |
| IPv4 UDP without a checksum, which is allowed, is answered | Passes | Passes |

The "before" run stopped at the wrong checksum, so the two wrong lengths were not tried separately on the old app. smoltcp already passed all of these except the IPv6 gap above.

One speed run each on API 36, load average about 8: download 1,397–1,419 before and 1,379–1,427 Mbit/s after, upload 2,024–2,098 and 2,059–2,075. UDP round trip p50 426 and 429 µs. No measurable cost. Memory was not measured again.

The first attempt at this comparison was discarded. The packet tests failed on both apps and both stacks when run alone, because they relied on an earlier test to obtain VPN consent. They now obtain it themselves.

## Fixed: lost UDP sizes in gVisor

At MTU 1500, gVisor lost IPv4 UDP payloads of 1473 to 1475 bytes, and any larger one whose last fragment holds 1 to 3 bytes. Its `link/fdbased` reader drops an IPv4 packet with under 4 bytes after the header. The lab now reads the tunnel with [its own small link](../../../../prototypes/packet-stack/go/link.go) and still writes with `fdbased`. gVisor itself is unchanged.

The new checks were run on all three emulators with the old and the new reader:

| Check | Old reader | New reader |
|---|---|---|
| UDP of 1472 to 1476, 2953, 4000, 20,000 and 60,000 bytes | Fails at 1473 | Passes |
| Last fragment of 1 to 4 bytes, sent last or first | Fails at 1 byte | Passes |
| Packets cut at every length | Passes | Passes |

gVisor speed and memory with both readers, measured back to back. API 36 speed has two runs per reader in alternating order, the rest one run. The Mac's load average was about 6.

| | Old reader | New reader |
|---|---|---|
| API 36 download / upload, Mbit/s | 1,459–1,568 / 1,684–1,775 | 1,460–1,539 / 2,048–2,175 |
| API 36 CPU ms per MB, down / up | 4.34–4.86 / 2.91–3.21 | 4.43–4.87 / 2.49–2.72 |
| API 36 TCP round trip, p50 µs | 353 | 342–365 |
| API 36 UDP round trip, p50 µs | 388–421 | 397–421 |
| API 29 download / upload, Mbit/s | 1,286–1,455 / 1,747–2,046 | 1,519–1,566 / 2,370–2,445 |
| API 36 private memory, 200 connections, KiB | 34,852 | 34,988 |
| API 36 private memory, peak of 8 downloads, KiB | 38,936 | 41,300 |

Upload is faster and nothing got clearly slower. The higher memory peak is a single run, so it may be chance.

## Speed of both stacks

Measured with the old gVisor reader.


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

Also with the old gVisor reader. API 36, one run, in KiB of private dirty memory for the whole lab process.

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

Phones, Wi-Fi to mobile handover, captive portals, Private DNS, metered networks, long runs, battery, app identification, IPv6 internet access, and x86_64 (built only). No long fuzzing run, and none on Android or x86_64. The fault checks in the table above were not repeated with the new reader, the UDP check or the fuzzing fixes.

Steps are in the [packet lab README](../../../../prototypes/packet-stack/README.md).
