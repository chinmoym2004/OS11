# Risk register

Updated 2026-12-30. No risk has an assigned owner yet.

| ID | Risk | Effect | Next action | Severity |
|---|---|---|---|---|
| R01 | It is unknown whether the camera open can wait for the user without breaking apps | Decides the SensorGuard design | Read `CameraService`, prototype both options on Cuttlefish | High |
| R02 | No Linux build host | The whole OS track waits | Provide a machine that meets the [requirements](build-environment.md) | High |
| R03 | Blocking requests in embedded GeckoView is unproven | Browser plan may fail | Prototype in phase 4 or earlier | High |
| R04 | The browser engine needs a security release every two weeks | Unpatched browser | Agree on a release process before shipping it | High |
| R05 | A clock set back after a grant was created can revive an expired temporary allow | Unwanted access | Enforcement deletes expired grants and never passes a decreasing time | Medium |
| R06 | The evaluator sees one name, but a tracker can hide behind a CNAME | Missed block | The DNS engine evaluates every name in the chain | Medium |
| R07 | NAT64 networks with their own prefix hide the IPv4 target | A LAN or CIDR rule misses | Read the prefix from the network and set `customNat64Target` | Medium |
| R08 | Plain AOSP may lag behind monthly security fixes | Known holes stay open | Track bulletins monthly, find out what the security tags contain | High |
| R09 | Connectivity and DnsResolver are updatable modules | Our enforcement could be replaced by an update | Decide who builds and updates them on OS11 | High |
| R10 | Google Play bars apps that interfere with other apps' ads | The full app may be refused | Direct distribution first. A Play edition would be separate and reduced | Medium |
| R11 | Many filter lists carry GPL, share-alike or non-commercial terms | Cannot ship as planned | Legal review before the first bundle | High |
| R12 | Vendor files may not be redistributable | No phone release | Check before choosing the reference phone | High |
| R13 | Strict sensor defaults may break calls, including emergency calls | Safety | Separate, call-bound path and lab tests. Blocks release | Critical |
| R14 | Battery managers on some phones stop VPN services | Unprotected intervals on stock Android | Test per manufacturer and report the gap honestly | Medium |
| R15 | Dependency checksums were recorded on first download | A dependency already bad would be trusted | Compare key items with published values, add vulnerability scans | Low |
| R16 | Banking and payment apps may refuse OS11 | Users cannot rely on it alone | Publish measured results. Never fake attestation | High |
| R17 | While our VPN is paused, Android does not report that another VPN took over | The screen says "paused" when Resume will fail | Tested on emulators. Check `VpnService.prepare` when the screen opens, before the real UI ships | Low |
| R18 | gVisor's own tunnel reader loses IPv4 UDP payloads of 1473 to 1475 bytes at MTU 1500 | Rare, puzzling failures in some apps | Fixed in the packet lab with our own reader, tested on emulators. OS11Shield uses that reader. Its tests run in the lab | Low |
| R19 | gVisor has no stable releases | An update may break forwarding, a late one leaves holes open | Pin a commit, watch advisories, run the packet lab on every update | Medium |
| R20 | Speed, memory and battery of the packet stack are known only from emulators | Phones may miss the targets | Measure on a phone before release. smoltcp is the fallback | Medium |
| R21 | On Android 10, an update that adds the `INTERNET` permission leaves the app without network access until a restart | A VPN that forwards would cut the user off | Seen on the emulator, not on API 34 or 36. Ship the first public version with the permission. Otherwise detect the failure and ask for a restart | Low |
