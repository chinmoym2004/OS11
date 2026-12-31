# Threat model

Status: first version, 2026-12-30. Controls are proposed unless marked tested. Review again before phase 2 code.

## Protected assets

Camera frames and audio, network metadata and DNS history, the policy itself, signing keys, and the user's correct understanding of what is protected.

## Trusted

The boot chain, kernel, system_server, media and network services, SystemUI, the hardware keystore and vendor firmware. We cannot inspect the firmware, so this is an assumption and not a finding.

## Threats

| ID | Threat | Control | What remains |
|---|---|---|---|
| T01 | An app with camera permission records in the background | Per-session OS grant, foreground check | Bugs in the media services |
| T02 | An app covers or imitates the approval dialog | SystemUI dialog, obscured touches rejected | Convincing imitations inside an app's own window |
| T03 | An app acts through a more trusted app | Check the full attribution chain | Apps that legitimately pass data on |
| T04 | An app fakes a server name to match an allow rule | App-supplied names never grant. Tested in the evaluator | Encrypted names give no evidence |
| T05 | An app floods prompts | Stable prompt keys, tested. Per-app cap, proposed | One prompt per new address until the cap |
| T06 | A malicious app calls the bridge | Signer, UID and user checks per call. No sensor calls exist | Bugs in OS11Shield itself |
| T07 | OS11Shield is compromised | The OS validates policy and never delegates sensors | It can weaken network rules and read network history |
| T08 | A malicious or corrupted filter bundle | Signature, sequence, bounds, canaries, last good copy | A compromised publisher can block or unblock sites until revoked |
| T09 | A tampered APK or OTA | Separate keys, signature and rollback checks | Theft of a signing key |
| T10 | A hostile network | Strict encrypted DNS without fallback, bounded parsers | Traffic analysis |
| T11 | Packages share a UID | Restrictions cover all, allows need acknowledgement. Tested in the evaluator | Members cannot be told apart |
| T12 | Physical access | File-based encryption, verified boot, locked bootloader | An unlocked phone in hand |
| T13 | Privacy logs leak | Short retention, no payloads, redacted export | Data the user exports |
| T14 | The policy service crashes | Sensors fail closed. The network keeps the last policy | A crash loop denies use |
| T15 | The stock VPN is killed | Honest status, always-on guidance | An unprotected interval on stock Android |
| T16 | Malicious build dependency | Pinned checksums, tested | A dependency that was bad when first recorded |
| T17 | Vendor or baseband firmware misbehaves | None in software | Documented limit |

## Outside the scope

A compromised kernel or bootloader, a user who approves a malicious app's request, and tracking done by servers the user chooses to contact.
