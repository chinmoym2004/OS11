# Upstream projects and licences

OS11's own code is under the [Apache License 2.0](../../LICENSE), the licence AOSP prefers.

Checked 2026-12-30 from project pages. This is an engineering summary, not legal advice. Compiled filter bundles need a lawyer's review (R11).

## Filter lists

| List | Terms | Plan |
|---|---|---|
| EasyList, EasyPrivacy | GPL-3.0+ or CC BY-SA 3.0+ | Candidate for the browser, as separate attributed data |
| AdGuard DNS filter | GPL-3.0 | Candidate for DNS, same conditions |
| HaGeZi | GPL-3.0. Grants no rights in its upstream data | Check upstreams first |
| StevenBlack, unified | Repository is MIT, but it merges sources with non-commercial, share-alike and unstated terms | **Do not ship the unified file.** Choose sources one by one |

Host lists, DNS rules and browser rules are different formats. Browser rules are never converted into DNS suffixes.

## Reference projects

| Project | Licence | Use |
|---|---|---|
| RethinkDNS app | Apache-2.0 | Study. Reuse possible with notices |
| firestack (its network engine) | MPL-2.0 | Study. File-level copyleft |
| PCAPdroid, TrackerControl, NetGuard | GPL-3.0 | Read only. No code copied |
| zdtun | LGPL-3.0 | Study |

Several of these have Play listings, some reduced. That is a precedent and not a guarantee.

## Components under evaluation

| Component | Licence |
|---|---|
| smoltcp, fallback | 0BSD. Its Rust libraries are permissive too, mostly MIT or Apache-2.0 |
| lwIP | BSD |
| GeckoView | MPL-2.0 |

## In the build today

With `-Pos11.forwarder` only: gVisor and google/btree (Apache-2.0), golang.org/x/exp, x/sys and x/time, and the Go runtime (BSD-3-Clause). The normal build does not contain them. An APK that does must include their licence texts and copyright notices. That is not done yet, so do not publish one.

Android Gradle Plugin and Kotlin (Apache-2.0). JUnit 4 (EPL-1.0), org.json and AndroidX Test (Apache-2.0) are test-only and are not in the APK. Generate a full SBOM before any release.

## Google Play

The [device and network abuse policy](https://support.google.com/googleplay/android-developer/answer/9888379) lists apps that block other apps' ads as a violation. It also bars self-updating outside Play. `VpnService` needs a declaration and approval. See R10.
