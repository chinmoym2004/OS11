# 0002: Policy evaluation semantics

Date: 2026-12-30. Status: accepted. Implemented in `modules/policy` and fixed by `contracts/golden/policy/v1`.

`CLAUDE.md` section 4.3 defines five tiers and says "more specific scope wins, deny wins ties". It leaves several cases open. These are the answers.

| Question | Decision |
|---|---|
| What is "more specific"? | One scope is more specific only if it is strictly contained in the other. Scopes that merely overlap are ties, so deny wins, then ask, then allow |
| What about uncertain facts? | **They can restrict but never grant.** This covers unknown ports, interfaces, roaming, metering and foreground state, and any domain the app could have made up. A narrower rule that matched only on uncertain facts cannot displace a stricter one. No rule may require an unknown value |
| Which domain evidence can grant? | A query our resolver answered, an address correlated with such an answer, and the browser engine. TLS server names come from the app, so they only restrict. Ambiguous evidence matches nothing |
| Unknown app | Strict mode denies. Balanced mode applies global rules and adds `APP_POLICY_UNRESOLVED` |
| Shared UID | A restriction on any member applies to the whole UID. An allow needs `sharedUidAcknowledged` |
| Signer or UID changed | Allows stop working. Denials keep following the package name and are labelled `STALE_BINDING` |
| Ask | Deny now and return a stable prompt key made of the user, UID, packages, signers, direction and destination. Use the domain in the key only when its evidence may grant, otherwise the address |
| Port in a rule | The service port: local for inbound, remote for outbound. 0 to 65535 and 1 to 65535 both mean every port |
| Wi-Fi only or mobile only on a VPN, Ethernet or unknown interface | Deny. Providers must report the underlying transport when they know it. Loopback uses no network, so these limits and the roaming limit skip it |
| Block LAN | Includes the IPv4 target inside a NAT64 address. The well-known prefix is always detected. Excludes carrier-grade NAT and loopback |
| DNS query answered by our resolver | Its address is only a virtual endpoint, so LAN blocking and address rules skip it. Domain rules still apply |
| List exception | Beats a list block only when at least as narrow. Never beats a hard deny or an allowlist-only restriction |
| Platform allow | Must name an app, or a protocol and at most 16 ports, so it cannot disable lockdown wholesale |

## What the caller must do

The evaluator is pure: no clock, no state, no I/O. Enforcement code therefore must:

1. Delete expired grants, and never pass a time that goes backwards (R05).
2. Evaluate every name in a CNAME chain and deny if any is denied (R06).
3. Notify once per prompt key and cap prompts per app.
4. Supply the NAT64 target on networks with their own prefix (R07).
5. Reevaluate active flows when the policy changes.
6. Mark a flow as `DNS_QUERY` only when our own resolver answers it. Anything else would skip address rules.
7. Pass null for roaming or metering when unknown, never a guess.

## Consequences

The Kotlin evaluator is a readable specification with linear scans. The enforcement path needs an indexed implementation, preferably in Rust, that passes the same vectors.

Domain names use the JDK's IDNA 2003 conversion. Names containing characters that IDNA 2008 treats differently are rejected instead of guessed.
