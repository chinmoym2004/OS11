# 0004: Browser engine and packet stack

Date: 2026-12-30. Browser engine: **proposed**, waiting for its prototype. Packet stack: **accepted** 2027-01-01 on emulator evidence.

## Browser engine: GeckoView preferred

| | GeckoView | Chromium content module | System WebView |
|---|---|---|---|
| Request filtering | Bundled WebExtension. Blocking `webRequest` when embedded is *not verified* | We would write and maintain it | `shouldInterceptRequest` misses redirects, and service workers need a separate client |
| Build | Maven artifact | x86-64 Linux, 100 GB or more | None |
| Size | 94 MB arm64, 99 MB x86_64 | Not measured | None |
| Patching | New release every two weeks | We rebase | Updated by the device |
| Licence | MPL-2.0 | BSD and others | n/a |

Version seen: 162.0.20261218144139, minimum SDK 26. The universal package is 251 MB, so ship one package per ABI.

**Prototype gate:** a bundled extension must block a main request, a redirect, a service worker request and a media request against a local fixture. If it cannot, reopen this decision.

## Packet stack: gVisor netstack

Both candidates passed the gate on emulators: TCP with backpressure, UDP and QUIC, IPv4 and IPv6, to local servers. QUIC was tested against one public server, not a local one. [Full results](../../test-results/packet-lab-debug/emulators-api29-34-36-arm64/forwarding/README.md).

| | gVisor netstack | smoltcp |
|---|---|---|
| Licence | Apache-2.0 | 0BSD |
| Language | Go. Adds a Go runtime to the app | Rust. Matches the planned policy core |
| Connection tracking | Included | We write it, including packet inspection for unknown flows |
| IPv6 | All checks pass | Loses fragments, large UDP and destination options. Accepts UDP without a checksum |
| Known loss | None left. IPv4 UDP of 1473 to 1475 bytes was lost until we replaced its tunnel reader | The IPv6 cases above |
| Download / upload, API 36 | About 1.5 / 1.7 Gbit/s | About 3.8 / 9.7 Gbit/s |
| Private memory with 200 connections | 34 MiB | 17 MiB |
| Library, arm64 | 6.3 MB | 0.4 MB |

**Decision:** use gVisor. It handles more of the protocols, and the part where mistakes would leak or lose traffic is maintained upstream instead of by us. smoltcp is clearly smaller, faster and lighter. But 1.4 Gbit/s or more, at 3 to 7 ms of CPU per MB on emulators, should be enough for most phone connections. Only a phone can confirm that.

**Costs we accept:** about 6 MB per ABI, roughly twice the memory, a Go toolchain in the build, and gVisor's lack of stable releases, so we pin a commit and review each update.

**Before OS11Shield routes real traffic:**

1. Done in the packet lab on 2027-01-01: fix the 1473 to 1475 byte loss, with our own small tunnel reader. Brought into OS11Shield.
2. **Open.** Repeat speed, memory and battery on a phone.
3. First round done in the packet lab on 2027-01-01: fuzz the packet path. It found five faults, all fixed there. Fixes and fuzzer are now in OS11Shield. Run it for longer before a release.
4. Done in the packet lab on 2027-01-01: check a UDP datagram before gVisor opens a flow for it. Brought into OS11Shield. Its tests stay in the packet lab, which runs the same code.

Until condition 2 is met, the forwarder stays off and the VPN gets no default route.

**Reopen this decision** if a phone misses the battery or memory targets. The lab keeps both stacks behind one interface, so smoltcp stays a real fallback. It would first need IPv6 reassembly and extension headers.

tun2proxy and hev-socks5-tunnel appear to forward only to a proxy, so they don't fit without one. NetGuard, PCAPdroid and TrackerControl are GPL-3.0 and are for reading only.
