# Policy engine

Status: tested. Code: `modules/policy`. Semantics: [ADR 0002](../decisions/0002-policy-semantics.md).

`PolicyEvaluator.evaluate(policy, flow, nowMs)` returns a verdict with the tier, reason, matching rule, coverage labels and, for ask rules, a prompt key. It is a pure function of its inputs.

| Tier | Applies |
|---|---|
| 1 | Platform rules |
| 2 | Lockdown, unknown app in strict mode, per-app and interface restrictions |
| 3 | User rules, including temporary ones |
| 4 | Allowlist-only restrictions, then block lists and their exceptions |
| 5 | Profile default |

The first tier with an answer wins. A flow for another user is denied before tier 1.

## Files

| File | Role |
|---|---|
| `Model.kt` | Inputs and outputs. Constructors reject contradictory rules |
| `Addresses.kt` | IP and CIDR parsing, local network ranges, the well-known NAT64 prefix |
| `Domains.kt` | Canonical names and label-aware suffix matching |
| `PolicyEvaluator.kt` | The decision order |

## Vectors

`contracts/golden/policy/v1/decisions.json` holds 110 decisions and `domains.json` covers name matching. The JSON schema in `contracts/schemas` lists every valid reason and label. Property tests add random checks, such as that no user rule can beat lockdown.

## Not built

Storage, migration, the indexed evaluator for live traffic, the Rust core, and expiry of temporary grants.
