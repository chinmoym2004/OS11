# Network coverage

**Nothing is enforced yet.** OS11Shield opens a tunnel for test addresses only. It has a [forwarder that is switched off](../../test-results/0.1.0-phase0-debug/emulators-api29-34-36-arm64/forwarder/README.md). A separate lab app with the same forwarder [carries TCP, UDP and QUIC](../../test-results/packet-lab-debug/emulators-api29-34-36-arm64/forwarding/README.md) on emulators. This is the expected coverage to prove or correct in phases 4 and 5.

| Capability | Stock Android | OS11 |
|---|---|---|
| Outbound TCP and UDP by app | Yes, while the VPN runs and lookup succeeds | Yes |
| Other protocols by app | No owner lookup, so Unknown | To be measured |
| Inbound connections and listeners | No complete view | To be measured |
| LAN traffic | Only what the VPN routes | Yes |
| Tethered devices | Not expected | To be measured |
| Alongside another VPN | No, one per profile | Yes. Only the outer tunnel may be visible |
| After the app is killed | Stops, unless Android restarts it | Continues |
| Plain DNS | Yes | Yes |
| App's own encrypted DNS | Not visible as DNS | Not visible as DNS |
| Encrypted server names | Domain unknown | Domain unknown |
| Ads served from the same host as content | Not blocked by DNS | Not blocked by DNS |

A single address can serve many sites. A domain is therefore never inferred from an address alone, and an IP block may affect unrelated sites.
