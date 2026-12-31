# System overview

Status: the policy module and app shell exist. Everything else is proposed.

```mermaid
flowchart TD
    APP["AadiShield APK"] --> POL["Policy module"]
    APP --> VPN["Local VPN, stock Android only"]
    APP --> BR["Protected browser"]
    APP --> IPC["Versioned Binder bridge, OS11 only"]
    IPC --> NET["OS11NetworkGuard"]
    IPC --> AUD["Per-user audit log"]
    UI["Trusted SystemUI"] --> SG["SensorGuard"]
    SG --> MEDIA["Camera and audio services"]
    SG --> AUD
    NET --> AUD
```

## Rules that hold everywhere

1. **The OS enforces, the app displays.** If AadiShield is disabled, broken or removed on OS11, sensor and network enforcement continue.
2. **AadiShield can never grant a sensor.** The bridge has no such call, and the app never asks for camera or microphone permission.
3. **One policy meaning.** Both modes must pass the same golden vectors.
4. **Exactly one enforcement path is active.** OS11 uses native enforcement and stock Android uses the VPN. Neither starts the other silently.
5. **Gaps are shown.** Unknown stays Unknown, and each missing capability carries its reason.

## Trust boundaries

| Boundary | What crosses it | Check |
|---|---|---|
| App to OS bridge | Policy, queries, events | UID, user, package, signing lineage and permission on every call |
| Any app to SensorGuard | Camera and microphone opens | Identity resolved by the OS, never supplied by the app |
| Network to app | Packets and DNS answers | Bounded parsers. App-supplied names cannot grant |
| Publisher to filter compiler | Filter data | Signature, freshness, sequence, size limits |

## Feature register

| Feature | Android already has | We add | Enforced in | Main risk |
|---|---|---|---|---|
| Camera and microphone gate | Permissions, AppOps, global sensor toggles, indicators | A grant for each session | Media services, below the Java API | Apps that cannot cope with a delayed open (R01) |
| Firewall, OS11 | netd UID rules, eBPF accounting | Shared policy, reasons | netd and eBPF | Coverage of offloaded and tunnelled traffic |
| Firewall, stock | One VPN slot per user | Local VPN with a packet stack | App process | Stops when the VPN stops |
| DNS filter | Private DNS | Lists, exceptions, reasons | VPN or system resolver | Apps that use their own encrypted DNS |
| Filter updates | WorkManager | Signed data channel | App and OS, separately | Compromised publisher |
| Browser protection | WebView | Maintained engine and filters | Browser process | Filtering interface unproven (R03) |
| Privacy Center | Privacy dashboard | One view of the above | Display only | Showing stale state as healthy |

Owner: unassigned for every feature. Tests are the IDs in section 9 of `CLAUDE.md`; the [testing strategy](../development/testing-strategy.md) maps them to phases.
