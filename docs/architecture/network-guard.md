# Network enforcement

Status: proposed. Policy evaluation exists. OS11Shield captures and blocks nothing. It contains a [packet forwarder](../../test-results/0.1.0-phase0-debug/emulators-api29-34-36-arm64/forwarder/README.md) that is switched off and tested on emulators only.

## Stock Android: local VPN

| Fact | Consequence |
|---|---|
| Reading the TUN device does not provide connectivity | gVisor netstack terminates and forwards every flow. See [ADR 0004](../decisions/0004-browser-and-packet-stack.md) |
| One VPN per user or profile | Explain the replacement before asking for consent |
| `getConnectionOwnerUid` covers only TCP and UDP and can fail | Show Unknown. Strict mode denies it |
| Excluded apps bypass the VPN | Exclusion is never a firewall deny |
| An address family with no address, route or DNS server is blocked, not leaked | Configure IPv4 and IPv6 explicitly |
| Always-on and lockdown state are readable from API 29 | Report fail-closed only when lockdown is confirmed |
| The `systemExempted` foreground service type covers VPN apps | Tested on API 29, 34 and 36 emulators. On API 34 and 36 the VPN consent is enough to qualify. Starting takes [milliseconds](../../test-results/0.1.0-phase0-debug/emulator-api36-arm64/vpn-lifecycle/README.md). Not tested on a phone |
| Target SDK 37 requires a LAN permission | Stay on 36 until forwarded LAN flows are designed |

Order for a new flow: parse, find the owner, attach domain evidence, evaluate, then forward or reset. Protect every upstream socket before it connects.

## OS11: OS11NetworkGuard

An OS service keeps the last valid policy across app loss, updates and reboots. It leaves the VPN slot free.

Source map, existence only, `android17-qpr2-release`, 2026-12-30:

| Area | Path |
|---|---|
| netd | `system/netd/server/` |
| eBPF program | `packages/modules/Connectivity/bpf/progs/netd.c` (older documents say `bpf_progs/netd.c`, which is gone) |
| Accounting | `packages/modules/Connectivity/service-t/src/com/android/server/net/NetworkStatsService.java` |
| Resolver | `packages/modules/DnsResolver/DnsResolver.cpp` |

Connectivity and DnsResolver are updatable modules. How our changes survive a module update must be decided before writing code (R09).

## Must be measured, not assumed

Ingress, listeners, loopback, tethering, system UIDs, offloaded traffic, and flows inside and outside a VPN. eBPF counters are per UID or tag and do not list connections. Counting both a tunnel and its contents would double the totals.
