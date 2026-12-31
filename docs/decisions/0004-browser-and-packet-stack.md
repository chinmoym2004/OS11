# 0004: Browser engine and packet stack

Date: 2026-12-30. Status: **proposed**. Each half needs a prototype before it is accepted.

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

## Packet stack: gVisor netstack or smoltcp

| | gVisor netstack | smoltcp |
|---|---|---|
| Licence | Apache-2.0 | 0BSD |
| Language | Go. Adds a Go runtime to the app | Rust. Matches the planned policy core |
| Fit | Complete TCP/IP stack | Low level. We would build forwarding on top, and IPv6 extension headers need checking |

tun2proxy and hev-socks5-tunnel appear to forward only to a proxy, so they don't fit without one. NetGuard, PCAPdroid and TrackerControl are GPL-3.0 and are for reading only.

**Prototype gate:** forward TCP with backpressure, UDP and QUIC over IPv4 and IPv6 to a local echo server. Compare throughput, memory, APK size and behaviour on malformed packets.
