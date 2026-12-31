# App to OS bridge

Status: proposed. No AIDL exists yet.

| Operation | Purpose |
|---|---|
| `getCapabilities` | Interface version, policy schema, feature bits, health |
| `getSnapshot` | Current policy and state, one bounded page at a time |
| `validatePolicy` | Check without applying |
| `applyPolicy(expectedRevision)` | Atomic replacement. Fails if the revision moved |
| `subscribeEvents(cursor)` | One-way batches with sequence numbers and explicit gaps |
| `getCounters` | Aggregates |
| `openTrustedSettings` | Opens the OS screen for sensor and global controls |

There is deliberately no command execution, no file access and no sensor grant.

**The server checks every call:** UID, user, installed package, signing lineage and a known-signer permission. **The client checks the server** against the system signing identity before trusting its state. AadiShield does not hold the platform key.

Large rule bundles travel as read-only file descriptors. The OS checks size, signature and schema again, because the app may be compromised.

| Situation | Behaviour |
|---|---|
| Bridge dies | The OS keeps enforcing. The app shows "degraded" and reconnects |
| App older than the OS | Works against the previous interface version |
| App newer than the OS | Unknown features are hidden. No newer schema is sent |
| Not OS11 | Stock mode, after an explanation and VPN consent |

A bridge failure never starts the VPN automatically. That would replace another VPN or filter traffic twice.
