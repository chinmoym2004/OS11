# OS11 + AadiShield | Claude Code implementation contract

**AadiTech · Revision 2.0 · 30 December 2026 · Working product names**

Use this file as the repository-root CLAUDE.md. It supersedes the earlier brief and stands alone. These are requirements and proposed engineering decisions. No build, certification, benchmark or device support is implied.

## 1. Start here

Act as lead Android platform, networking, security and release engineer. Build two independently deliverable products with a common privacy policy model.

1. **OS11** is an AOSP distribution with native APK support, a trusted sensor gate, native networking enforcement, a secure browser and signed OTA updates. Boot offline without registration, activation, cloud login or Google services.
2. **AadiShield** is the preinstalled, independently signed and independently updatable Privacy Center APK. The same release APK must install on compatible stock Android phones without root, ADB, bootloader changes, device-owner privileges or an OS11 dependency. Provide a local VPN, Pi-hole-style DNS protection, ad and tracker filtering, per-app firewall and live traffic views.
3. **Browser protection** is a shared capability. Ship a protected browsing surface inside AadiShield for stock phones and reuse the module in the OS11 browser. Include browser-level YouTube filtering. Keep the browser engine patched independently of full system OTAs.
4. **Camera and microphone enforcement always belongs to OS11.** AadiShield can display status and link to trusted OS controls. It must never issue sensor grants, display the authoritative approval dialog or need camera or recording permissions.

### First execution and session discipline

Read this file, STATUS.md and ROADMAP.md if present. Inspect git status and existing files. Preserve unrelated work. Start with phase 0. In the first session create the repository skeleton, documentation, non-destructive host check and runnable policy tests. Run what is available. Do not download the full AOSP tree, provision paid infrastructure, alter the host or touch a phone during discovery.

For every phase deliver real code, negative tests, build instructions, measured evidence and updated documentation. Continue independent work when one target is blocked. Avoid fake dashboards, placeholder security decisions and simulated successes. Distinguish proposed, implemented, built, tested on virtual hardware, verified on device and blocked. Record exact commands, revisions, test environment, failures, remaining risks and next task in STATUS.md. Update ROADMAP.md, CHANGELOG.md, compatibility matrices and decision records. Commit only when authorized. Never publish, wipe, unlock, flash, relock or sign a production release without explicit authorization.

## 2. Trust boundaries and architecture

~~~mermaid
flowchart TD
    UI["AadiShield APK"] --> P["Shared policy and filter compiler"]
    UI --> V["Stock Android VpnService"]
    UI --> B["Protected browser module"]
    UI --> IPC["Versioned OS11 Binder API"]
    IPC --> N["OS network service and resolver"]
    N --> K["netd, supported eBPF hooks and kernel"]
    IPC --> A["Per-user audit service"]
    T["Trusted SystemUI"] --> S["OS sensor authorization service"]
    S --> M["Camera and audio enforcement"]
    S --> A
    N --> A
    F["Signed daily filter data"] --> P
    P --> V
    P --> B
    P --> IPC
~~~

| Capability | OS11 native mode | Stock Android mode |
|---|---|---|
| Enforcement when dashboard closes | OS retains last policy across process loss, updates and reboot | VPN foreground service while authorized and running |
| VPN coexistence | Native filtering leaves VPN slot free. Test inner and outer flows | One active VPN per user/profile. Explain replacement before consent |
| DNS | Integrate with system resolver and managed DNS path | Handle routed DNS inside TUN and forward accepted queries |
| Per-app identity | Kernel UID plus trusted package, user and attribution data | Public connection-owner lookup when permitted, otherwise Unknown |
| Incoming traffic | Instrument supported ingress, responses, listeners and outbound flows | Only routed traffic and return data visible to VPN. No complete inbound or listener inventory |
| Sensors | OS grants, revocation, history and trusted indicators | Link to Android settings and report only available facts |
| Browser filtering | OS11 browser and protected view | Protected view only, unless another browser explicitly integrates |
| Device-wide controls | Supported platform hooks | Hide unavailable actions or label limited coverage with reason |

### Runtime selection

Use one application ID, proposed com.aaditech.aadishield. Verify ownership before publishing. Compile against public Android APIs. Expose an explicit system-bound bridge with stable, versioned AIDL and a public-SDK client stub. Never reference hidden platform classes in the portable path. Verify OS bridge identity against a trusted system signing identity. On the server validate calling UID, user, installed package, approved signing lineage and permission on every call. Evaluate a known-signer permission on the pinned branch. Do not grant platform signing keys to the APK.

Negotiate interface version, policy schema, feature bits and service health. Proposed operations are getCapabilities, getSnapshot, validatePolicy, applyPolicy(expectedRevision), subscribeEvents(cursor), getCounters and openTrustedSettings. Use bounded pages, one-way batched events, sequence numbers, explicit gaps, Binder death recovery and per-user authorization. Pass large rule bundles through read-only descriptors. Revalidate size, signature and schema in the OS. Disallow arbitrary commands, arbitrary file access and sensor grant APIs.

Native mode is default on verified OS11. No VPN consent dialog in native mode. On stock Android show onboarding and request VPN consent only after explanation. On bridge mismatch or death preserve last OS enforcement, show degraded status and retry. Never silently install a second enforcement path, replace another VPN or claim protection from stale state. Provide an explicit diagnostic local VPN option on OS11 without duplicate filtering or double counting. Separate personal and work profiles.

## 3. Stack, host and source layout

| Layer | Initial choice and decision gate |
|---|---|
| Platform | Current stable AOSP release, Repo manifest pinned to commits, Soong/Ninja, supported Android kernel and device HALs |
| OS code | Java/Kotlin framework, Binder/AIDL, Rust for suitable new native components, C++ for existing media integrations, SELinux enforcing |
| App | Kotlin, Compose, Material 3, coroutines/Flow, Room, DataStore, WorkManager, Gradle Kotlin DSL and pinned wrapper |
| Networking | VpnService, audited userspace IP stack with TCP/UDP forwarding, Android resolver, netd, supported eBPF and NetworkStats interfaces |
| Policy | Deterministic shared schema and golden vectors. Prefer memory-safe Rust core with narrow JNI and Soong bindings where supported. Prototype reference evaluator in Kotlin |
| Browser | Evaluate maintained GeckoView with bundled WebExtension versus maintained Chromium integration. Validate filtering APIs, licensing, sandboxing, APK size and security release cadence before selecting |
| Data and builds | SQLite, Android Keystore/KeyMint, file-based encryption, Git, Bash, Python, reproducible CI, SBOM and dependency verification |
| Tests | JVM, instrumentation, native unit and fuzz tests, Atest, CTS/VTS, Cuttlefish, physical devices, Perfetto and battery measurements |

Propose Android 10/API 29 as the standalone minimum for connection-owner lookup. Confirm engine support and document the actual support floor. Compile and target the current supported SDK after checking official requirements. Pin JDK, AGP, Gradle, NDK, SDK, Rust and browser engine versions with checksums. Do not guess current versions. Support arm64-v8a and x86_64 initially. Evaluate 32-bit devices separately.

Use the Mac Studio M3 Ultra with 96 GB RAM for app work, IDE, documentation and remote Linux orchestration. Use a dedicated supported x86-64 Linux host for AOSP with KVM, at least 64 GB RAM and 400 GB available storage, preferably 128 GB and 2 TB NVMe. Verify current requirements, virtualization, free space, permissions and Cuttlefish host packages first. Keep AOSP outside the lightweight repository.

~~~text
os11/
  CLAUDE.md  README.md  ROADMAP.md  STATUS.md  CHANGELOG.md
  SECURITY.md  CONTRIBUTING.md  settings.gradle.kts  gradlew
  gradle/                         wrapper, locks, catalog, verification
  apps/
    aadishield/                   entry app, onboarding, dashboard, updater
    secure-browser/               OS11 browser APK
    launcher/ settings/ files/    first-party OS applications
  modules/
    policy/ dns/ filters/ vpn/ firewall/ traffic/ storage/
    browser-protection/ tracker-scan/ bridge-client/ ui/
  native/                         parser, forwarding adapters, JNI
  contracts/                      AIDL, schemas, golden vectors, migrations
  platform/
    privacy-core/ sensor-guard/ network-guard/ audit/ bridge/ updater/
  manifests/ patches/ devices/    pinned upstream integration and overlays
  policies/                       SELinux, permissions, network defaults
  distribution/                   filter builder, signed metadata, OTA definitions
  scripts/                        setup, build, test, package, recovery
  tests/                          fixtures, APK probes, integration, performance
  docs/                           architecture, decisions, security, devices,
                                  compatibility, development, releases, operations
~~~

Map actual platform sources to upstream paths through Repo projects or reviewable patch series. Keep platform modules out of stock Gradle dependencies. Keep signing keys, device identifiers, traffic logs and local configuration out of Git. CI must build the standalone APK from a clean checkout without AOSP. Test native integration against a pinned manifest separately.

## 4. AadiShield network implementation

### 4.1 Stock Android local VPN

1. Declare a non-publicly usable VpnService protected by android.permission.BIND_VPN_SERVICE with the documented service action, explicit exported setting and required foreground service declarations for the target SDK. Request only necessary permissions. Explain visible notification, metadata access, VPN conflict and local processing. Call VpnService.prepare and handle refusal, replacement and onRevoke.
2. Start from a user action, promote promptly to foreground and show Pause, Resume and Stop. Respect always-on and lockdown restrictions. Explain how to enable Android's always-on and block-without-VPN options. Never imply fail-closed protection without verifying it.
3. Establish TUN with private non-conflicting addresses, virtual DNS endpoints, IPv4 and IPv6 default routes and tested MTU. Avoid accidental bypass. DNS-only mode must explicitly say firewall and full traffic visibility are unavailable.
4. Process packets locally using a maintained, license-reviewed forwarding stack. A TUN reader alone does not provide internet connectivity. Implement connection state, TCP backpressure and teardown, UDP mappings, QUIC forwarding, timeouts, fragmentation bounds, IPv6 extension handling, network handoff and resource caps. Protect every upstream socket before connecting to avoid loops. Bind to the selected underlying network where required. No remote VPN relay, payload logging or TLS interception.
5. For TCP/UDP use ConnectivityManager.getConnectionOwnerUid with the original local/remote tuple before forwarding. Cache only for the flow lifetime. Handle lookup races, invalid UID, shared UID, isolated process and package visibility restrictions. Show Unknown or shared group. Never attribute by IP alone. VPN allowed/disallowed app lists select routing and can bypass inspection. Never use exclusion as a firewall deny.
6. Rebuild safely on connectivity changes. Test dual SIM, metered networks, captive portals, Private DNS, VPN loss, process death, reboot and OEM battery management. Stop cleanly and close descriptors on revocation. Surface any unprotected interval. Stock mode cannot guarantee uninterrupted coverage.

### 4.2 Native networking

Implement OS-owned OS11NetworkGuard, independent of APK lifetime. Map supported resolver, firewall, socket lifecycle and network accounting paths for the chosen branch. Use existing netd semantics and supported eBPF hooks with minimal SELinux grants. Do not overwrite Android-owned maps or assume counters provide individual connections. Measure coverage of ingress, egress, local listeners, VPN layers, loopback, tethering, system UIDs and offloaded traffic. Prevent counting both tunnel and inner bytes as app traffic. A VPN provider's encrypted outer connection may be the only observable destination. Record missing coverage.

### 4.3 Firewall policy contract

Store a versioned rule with ID, revision, user/profile, package and signing identity, runtime UID binding, direction, IP family, CIDR, domain/suffix, port range, protocol, interface, roaming/metered state, foreground requirement, action, source, creation and expiry. Invalidate stale bindings on uninstall, UID reuse or signer change. Define shared UID effects before applying rules.

Provide allow all, deny all, Wi-Fi only, mobile only, no background, foreground only, no roaming, no LAN, IP/domain allowlists and denylists, ask on first destination, temporary exceptions and global network lockdown. For stock foreground state use only explicitly authorized signals and label approximations. Disable strict foreground policy if unreliable. No accessibility workaround.

Decision order, first applicable tier wins:

1. Non-overridable platform safety constraints and narrowly documented essential exceptions.
2. User global lockdown and hard app/interface restrictions.
3. Explicit scoped user rules including time-limited exceptions. More specific scope wins, deny wins ties. A list exception cannot override a hard deny.
4. Allowlist-only restrictions and applicable signed ad/tracker lists.
5. Profile default. For new-destination ask mode deny first, notify once, then require retry. Never stall network threads waiting for UI.

Default ordinary internet is allowed after filtering. Unknown identity in strict allowlist mode is denied. In balanced mode apply global rules and label unresolved app policy. Never silently allow unknown flows under a promised strict block. Reevaluate active flows on policy changes and terminate denied mappings where supported. Explain coarse IP rules and possible shared CDN impact. Provide preview, rule reason, reset and offline recovery.

### 4.4 Pi-hole-style local DNS engine

Implement an on-device filtering resolver with query log, block/allow lists, custom domains, subdomain matching, per-app exceptions when attribution is sound, cache metrics and temporary pause. Do not expose an open port to the LAN. No Pi-hole server or root dependency.

- Ship a verified offline baseline. Normalize IDNA, ASCII case and trailing dots. Use label boundaries, explicit wildcard semantics, exact exceptions and bounded CNAME traversal. Handle A, AAAA, HTTPS/SVCB, NXDOMAIN, TTL, negative caching, TCP fallback, truncation and malformed packets. Do not forge DNSSEC validation.
- For a policy block return a defined local response such as NXDOMAIN, clear inappropriate validation flags and log the matched rule. Separate policy denial from upstream failure. Partition caches by policy revision, user and resolver context. Flush affected entries on changes.
- Offer validated encrypted upstream DNS over HTTPS or TLS with clear provider disclosure, configurable system resolver mode, secure bootstrap and no silent plaintext fallback in strict mode. Keep local queries local where configured. Never upload a query history.
- Differentiate hosts files, plain domains and browser filter syntax. Evaluate licensed EasyList, EasyPrivacy, AdGuard DNS, HaGeZi and StevenBlack sources. Do not reinterpret cosmetic or URL rules as DNS suffixes. Document unsupported syntax, provenance, redistribution rights, attribution and false-positive handling.
- App-owned encrypted DNS, cached addresses, hardcoded IPs, ECH, same-origin ads and shared CDNs limit blocking. Never infer a unique domain from a shared address. Preserve accurate Unknown status.

### 4.5 Automatic daily filter updates

Use unique periodic WorkManager work named aadishield.filter.refresh.v1 with a 24-hour interval, connected constraint, jitter and bounded exponential retry. Schedule at first initialization and reconcile after app updates. Check staleness on launch and connectivity recovery through deduplicated one-time work. Provide Update now, Wi-Fi-only, pause, last attempt, last success, bundle age, source, version and error. Android may defer execution under Doze, force-stop, offline or OEM restrictions. Display stale status after 48 hours. Do not promise an exact clock time.

Build a reproducible publisher job that fetches authorized sources, validates licenses, parses and deduplicates, runs allow/block fixtures, flags unexpected size or domain changes and signs a data-only manifest. Use an established signed-update framework or maintained signature library. Include schema, channel, monotonic sequence, issued/expiry times, minimum engine version, size, digest, URL, source notices and key ID. Separate filter signing from APK and OTA keys. Define rotation and revocation.

Download over HTTPS into private staging. Verify trusted signature, freshness, allowed origin, monotonic version, compressed and expanded bounds, digest and parser limits. Compile off the hot path, run canaries and atomically promote a versioned snapshot. Keep last-known-good and offline baseline. On corruption, interruption, expiry or incompatible schema keep prior safe rules, warn and retry. Recovery rollback must be authorized and auditable. Never fetch executable scripts or app code through this channel. OS and browser validate imported snapshots independently. Keep user rules separate across refreshes.

### 4.6 Browser and YouTube protection

Implement a real browser module with address bar, navigation, tab lifecycle, downloads, site permissions, isolated private sessions and per-site shield toggle. Prefer a maintained engine with supported request and cosmetic filtering APIs. Validate a bundled, reviewed extension against the pinned engine. Keep executable logic in signed app/browser releases. Apply data-only URL, resource-type, third-party and cosmetic rules. Do not assume a WebView request callback covers all media or service-worker traffic.

Enable filtering by default for protected browsing including YouTube mobile web. Provide Open in protected browser and explicit link handling, without silently redirecting users. Test homepage promotions, search, watch, Shorts, embeds, live streams, playback, seeking, captions, sign-in and fullscreen. Separate removed page ads, attempted media blocks, visible ads, skipped tests and broken playback. Use deterministic local fixtures plus dated manual smoke tests. Never count a session with no served ad as proof of removal.

No promise of universal video ad removal, filtering inside the native YouTube APK or other browsers, or separation of server-inserted ads from content. Do not patch proprietary apps, forge subscription state, bypass DRM, weaken TLS or install a root CA. If a filter breaks playback offer an explicit site exception and reversible rule rollback. Enable HTTPS-first, third-party cookie restrictions, fingerprinting protections and site isolation where supported. Disable telemetry, sponsored content and unnecessary remote suggestions. Audit engine defaults and maintain an emergency patch path.

## 5. OS11 sensor security

Implement OS11PrivacyService and SensorGuard at trusted platform boundaries. Map the selected branch's CameraService, providers, CameraManager, AudioFlinger, AudioPolicyService, AudioRecord, MediaRecorder, AppOpsService, PermissionManagerService, SensorPrivacyService, ActivityTaskManager, WindowManager, PermissionController, SystemUI and relevant HALs before editing. Record real source paths and integration tests. Preserve Android sandboxing, permission checks, AppOps, SELinux and hardware privacy switches. Enforce below Java wrappers and prevent direct device access by ordinary apps.

**Invariant for ordinary capture:** grant only when Android permissions and AppOps permit, global switches allow, the user is unlocked, the caller is eligible and an unexpired OS authorization matches the requesting identity, sensor and session. A previous runtime grant alone never suffices. Default both sensors off at boot. If the policy service fails, deny new capture and stop active ordinary capture.

1. Resolve user, trusted UID/PID, package signer, attribution chain, delegation, isolated process, foreground window and sensor identity. Validate ownership in the OS. Never trust app-supplied display identity. Reject background attempts without waking the screen or generating repeated prompts.
2. Show trusted SystemUI with verified app name/icon, sensor, camera where known and current state. Offer Deny, this capture or recording session, 30 seconds, 5 minutes, or until leaving the app. No permanent approval, preselected allow or silent renewal. Camera and microphone grants are separate. Default to fresh approval for every open. Treat broader durations as explicit alternatives bounded by eligible foreground use. Make reopen behavior clear before consent.
3. Allocate an in-memory, non-transferable grant bound to user, signer, client Binder lifetime, session and sensor using monotonic deadlines. State machine is blocked → pending → active → revoked/expired → blocked. Revalidate after approval and before first delivery. Prevent overlay touches, tapjacking, replay, impersonation and prompt floods. Never hold media locks or critical Binder threads while awaiting user input. Prototype asynchronous approval or controlled denial and retry. Record which unmodified APKs need a retry.
4. Stop live streams and pending delivery on session end as applicable, timeout, privilege loss, app switch, lock, screen-off, process death, package replacement/uninstall, profile switch, reboot or global kill. Flush or invalidate pending buffers at the trusted boundary. Previously delivered data cannot be recalled. Measure last delivered sample/frame relative to the triggering event. Target p95 below 250 ms under normal load, report maximum, investigate every delivery after revocation completion.
5. Define eligible focused use for split screen, picture-in-picture, temporary system dialogs, lock-screen camera, accessibility, assistants, hotword, biometric authentication, delegated intents and screen recording. A foreground-service notification alone never qualifies. Disable unapproved background capture. Voice notes and conferencing follow strict defaults. Offer an explicit active-call-only continuation for VoIP with indicator, immediate stop and automatic end. Never grant camera continuation implicitly.
6. Preserve emergency and ordinary cellular calling through narrowly audited, call-state-bound telephony paths. Cover incoming, outgoing, Bluetooth and screen-off calls. Document hardware mute interactions and test in an approved telephony lab without placing live emergency calls. No blanket system UID exemption.
7. Provide trusted persistent indicators with identity and immediate stop. Add Quick Settings for camera, microphone, both, global privacy including location and network lockdown. A global sensor block overrides all ordinary grants. OS settings remain usable if AadiShield is disabled, removed or broken. Distinguish software denial from electrical disconnection and document proprietary firmware limits.

## 6. Privacy Center, traffic and data lifecycle

AadiShield is the primary Privacy Center. Keep critical platform controls independently reachable in Settings. Use accessible light/dark themes, large text, screen-reader labels, localized strings and clear empty, offline, partial and stale states.

| Screen | Required behavior |
|---|---|
| Overview | Effective mode, protection health, sensor state where available, DNS health, list age, uploads/downloads, blocked requests, recent events and coverage gaps |
| Live network | Incoming and outgoing tabs, active connections, listeners where supported, responses, first-seen destinations, background activity, pause, search, sort, drill-down and create rule |
| Apps and details | Identity, signer, install source, permissions, last access, rules, usage, detected SDKs, force-stop/freeze/uninstall or supported settings links |
| Timeline | Requests, approvals, denials, expiration, revocation, location, clipboard, network decisions, configuration changes and gaps |
| Firewall and DNS | Effective policy, priority, per-interface and profile controls, exceptions, matched reason, query status, cache statistics, manual refresh and reset |
| Reports | Last hour, 24 hours, 7 and 30 days using retained aggregates, top apps/destinations, unusual activity and local export |
| Settings | Strict, balanced and custom modes, retention, delete history, authentication, resolver, update channels and onboarding. Keep strict sensors by default |
| Browser | Protection status, site exceptions, rule reasons, compatibility recovery and coverage explanation |

Record flow ID, timestamps, profile, UID, app identity confidence, local and remote IP/port, protocol, interface, metering, initiating direction, bytes each way, duration, foreground confidence, observed domain and evidence, action, reason, matched rule and policy version. Separate upload/download from who initiated a connection. Show return traffic as received bytes on an outbound flow. Label unknown initiators. Expose dropped-event counters. Keep bounded queues, aggregate before UI delivery and avoid per-packet database writes.

Use application_identities, permission_policies, sensor_events, network_flows, usage_buckets, firewall_rules, dns_events, tracker_signatures, tracker_findings, filter_versions, privacy_events and settings tables. Index by user, time, app and flow. Use migrations, transactions and tested quotas. OS owns canonical native policies and privileged audit records. APK stores user preferences and the stock-mode database. Avoid duplicating privileged histories. Never persist reusable sensor grants.

Detailed connections and DNS default to 24 hours, privacy events 7 days and aggregates 30 days. Offer shorter limits, no persistent history, automatic cleanup and immediate deletion including caches and derived summaries. Keep enforcement active when logging is off. Protect private storage through file-based encryption and Keystore-backed protection. Exclude sensitive data from normal backups, diagnostics and crash reports. Never persist payloads, passwords, authentication tokens, message content or full browsing URLs by default. Use user-initiated local CSV/JSON exports with scope preview, warning, redaction, spreadsheet formula escaping and system document picker.

Scan accessible APKs locally against licensed tracker signatures. Distinguish bundled SDK evidence from observed communication. Never upload APK inventories or user traffic. Respect package visibility restrictions. Do not claim complete scans.

## 7. Platform hardening and compatibility backlog

- Keep ART, SDK APIs, native app libraries, Binder, HALs, media, package signatures, secure split APK installation, application sandbox, Keystore/KeyMint and Android permissions. No production root, permissive SELinux, unrestricted debugging or default ADB. Use production user builds, file-based encryption, secure recovery, AVB and rollback protection on supported hardware. Require verified safe locking for stable security claims.
- No built-in advertising, marketing SDKs, analytics, behavioral profiling, sponsored apps, OS11 advertising identifier or background crash uploads. Inventory every expected connection including DNS, captive portal, time, certificate checks, assisted GPS, updates, provisioning, browser search and vendor firmware. Document purpose, owner, trigger, fields, frequency, disable control and consequence. Preserve essential certificate validation and security updates. Diagnostics only by explicit user action. Disclose resolver and update-server metadata. No promise to eliminate all third-party or firmware tracking.
- Implement selected contacts and photo sharing, approximate or explicitly selected location where supported, clipboard protection, background limits, app freeze and lock, encrypted private vault, guest and isolated profiles, private notifications, screenshot restrictions, automatic unused permission expiry, USB charge-only default, randomized Wi-Fi MAC where supported, per-network privacy settings and encrypted offline backup/restore. Each requires a threat model, OS integration, accessibility and compatibility tests. Never silently substitute fake sensor or location data.
- Evaluate optional microG or separately installed sandboxed services for security, licensing and compatibility. Do not bundle unlicensed Google components, spoof certification or bypass Play Integrity. Record limitations for push messaging, banking, UPI, DRM, maps and sign-in.
- Test WhatsApp, Telegram, Signal, Instagram, Facebook, YouTube, Gmail, Maps, Chrome, Firefox, Google Pay, PhonePe, Paytm, BHIM, ICICI iMobile, HDFC, SBI YONO, DigiLocker, Aadhaar apps, Teams, Zoom, Meet, Uber, Ola, Swiggy and Zomato using authorized accounts. Record app and OS version, device, mode, install, launch, login, notifications, sensors, location, background behavior, filtering, payments where safe, retry requirements and unresolved failures.
- Start on Cuttlefish, then one verified unlockable reference phone. Evaluate specific Pixel, OnePlus, Xiaomi, Motorola and other variants individually. GSI boot is experimental evidence only. Track codename, carrier/region, bootloader, kernel, vendor redistribution rights, firmware support, camera, audio, NFC, Wi-Fi, Bluetooth, GPS, biometrics, cellular modem, VoLTE, VoWiFi, 5G, battery, AVB, encryption, safe relock, OTA and recovery. Classify experimental, developer preview, beta, stable or end of support. Never present universal Android phone compatibility.

## 8. Delivery phases and exit gates

Work in two tracks after discovery. Keep the first OS proof focused on the camera while standalone work proceeds without waiting for hardware. Advance only on evidence for that track.

| Phase | Implementation | Exit evidence |
|---|---|---|
| 0 | Host check, threat model, upstream and license study, pinned tool proposal, architecture decisions, test fixtures | README, roadmap, status, security baseline, host report, risk register, source-path plan and runnable policy vectors |
| 1 | Clean AOSP build and stock Android APK shell | Cuttlefish boot, APK install, baseline traffic/performance and clean standalone build |
| 2 | SensorGuard camera proof and trusted dialog | Ordinary APK with CAMERA already granted receives no frames before approval, then captures and loses access on switch |
| 3 | Microphone and call handling | Real audio gating, call policy, indicators and kill-switch evidence |
| 4 | Local VPN forwarding, native flow instrumentation and live UI | Controlled TCP/UDP exchanges, correct direction and identity, quantified gaps |
| 5 | DNS, signed daily data refresh, firewall and tracker scanning | Offline seed, verified refresh, recovery and enforcement tests on both modes |
| 6 | Protected browser, YouTube web and content filters | Fixture report, dated web smoke tests and functional site exceptions |
| 7 | Full Privacy Center, OS bridge, preinstall and independent APK update | Same APK on stock and OS, preserved policies, compatible schema negotiation and process-loss tests |
| 8 | Physical port, remaining platform privacy features and APK matrix | Device-specific support report, telephony and recovery validation |
| 9 | Production security, release engineering and maintenance | Signed candidates, OTA and APK update drills, SBOM, patch process, audit and documented residual risks |

In phase 0 compare AOSP, GrapheneOS, CalyxOS, LineageOS and /e/OS for patch maintenance, hardware, licensing, security and redistribution. AOSP is the default. Record an ADR before changing foundation. Study RethinkDNS, PCAPdroid and TrackerControl as references. Review licenses before reuse. For each feature record existing functionality, changes, enforcement boundary, privileges, complexity, dependencies, risks, tests and owner.

## 9. Verification and acceptance criteria

Use controlled AP/router or test-server counters independently of the product. Store sanitized evidence under test-results/<build>/<device>/<case>. Include expected versus actual, timestamps, hashes, OS fingerprint, APK version, policy/filter revision, network mode and reproducible steps. Mark unobservable or untested cases explicitly. Never infer physical coverage from emulator results.

| ID | Required test and passing result |
|---|---|
| S01 | Android permission denied, previously granted and revoked. Zero ordinary frames or audio samples before OS authorization. Deny, timeout, close/reopen and repeated requests obey scope |
| S02 | Switch, lock, screen off, kill, expiry, crash, reboot, service restart, user switch, package replacement and concurrent requests. No stale grant or post-revocation delivery. Report p50/p95/max |
| S03 | Camera1/2/X, native camera, MediaRecorder, AudioRecord, AAudio, WebRTC, browser, WebView, USB, Bluetooth, voice assistant, hotword, delegated intents, screen recording, accessibility, multi-window and calls. Publish path-by-path coverage |
| N01 | On a non-root stock phone deny VPN consent, accept, pause, revoke, force-stop, reboot, switch networks and activate another VPN. UI matches actual coverage and no silent takeover occurs |
| N02 | Two apps contact the same server. Block one and allow the other over IPv4/IPv6, TCP/UDP/QUIC and Wi-Fi/cellular. Server confirms zero denied test requests where identity is supported. Unknown and shared identities follow explicit policy |
| N03 | Generate known upload, download, return packets, LAN inbound and listening socket. Separate directions and compare counters at the same layer. Explain overhead, tunnels, dropped events, VPN exclusions and unsupported inbound tests |
| D01 | Exact, suffix, lookalike, case, IDNA, CNAME, exceptions, cache invalidation, DNSSEC, TCP fallback, offline, Private DNS and encrypted app DNS. All deterministic vectors pass. Clearly label bypasses |
| D02 | Simulate 24-hour scheduling, Doze, offline catch-up, duplicate jobs, corrupt, expired, oversized, replayed and interrupted bundles. Exactly one active snapshot, last good rules preserved and stale state visible |
| B01 | Local fixtures remove known URL and cosmetic ads while content plays. Test YouTube web separately, log visible misses and regressions. No universal native-app claim |
| U01 | Preinstall v1, update to v2 without OTA, reboot, update OS with older bundled APK, then newer APK. Verify actual selected version, signer, data, rules, sensor independence and compatible bridge. Reject wrong signer and downgrade |
| U02 | Remove APK updates, disable dashboard, simulate old/new interface mismatch and migrate databases. OS retains safe native policy and working trusted controls. Stock mode reports loss of protection honestly |
| P01 | Inspect clean boot, idle, browser, filter refresh and export. No undisclosed first-party endpoints, analytics, payload persistence or cross-profile data. Verify retention, deletion, no-history and export redaction |
| R01 | Run CTS/VTS where applicable, Atest, instrumentation, native fuzz/property tests, SELinux validation, OTA interruption and recovery. Triage deviations, release blockers and intentional compatibility changes |

Benchmark identical workloads against clean AOSP and against stock with protection off. Use at least three runs, record device, thermal conditions, radio, workload duration and variance. Initial targets are less than 1 percentage point extra idle CPU, under 5% relative daily battery increase, under 5% throughput loss, Privacy Center cold start under 1 second on reference hardware, bounded memory/logs and zero critical ANRs. Report DNS latency, first connection latency, foreground CPU and peak flow capacity. Log missed targets and require a documented release decision. Unresolved unauthorized sensor delivery, policy bypass within claimed scope, key compromise, silent monitoring failures or broken emergency calling block stable release.

## 10. Build, deployment and recovery runbook

Commands below define the repository interface Claude must create and verify. They are not evidence that a checkout already exists. Use Bash with strict error handling, explicit target selection, idempotent setup and actionable failures. Validate actual upstream commands on the pinned branch.

### A. First session and stock Android build

Create scripts/setup/check-host.sh to report architecture, RAM, disk, JDK, Git, SDK/NDK, Gradle wrapper, adb, Repo, KVM and Linux suitability without changing the host. Provide separate app and OS readiness. Generate a verified Gradle wrapper and include :apps:aadishield and :modules:policy in settings.

~~~bash
git status --short
bash scripts/setup/check-host.sh
./gradlew --version
./gradlew :modules:policy:test :apps:aadishield:lintDebug \
  :apps:aadishield:testDebugUnitTest :apps:aadishield:assembleDebug
adb devices -l
export ANDROID_SERIAL='<approved-test-device>'
adb -s "$ANDROID_SERIAL" install -r apps/aadishield/build/outputs/apk/debug/aadishield-debug.apk
./gradlew :apps:aadishield:connectedDebugAndroidTest
~~~

Use a debug application ID suffix and test-only identity on development images. Never overwrite a production installation with debug signing. Open the app normally, explain local VPN consent, enable protection, run controlled DNS and traffic tests and inspect the persistent notification. Real users install a verified release APK through Android's installer or approved distribution channel, with no ADB dependency. Document cancellation and uninstall behavior, VPN removal and lockdown recovery.

### B. Linux AOSP and Cuttlefish

After discovery and approval for large downloads, prepare the supported Linux/KVM host and matching Cuttlefish packages using official documentation. Record a validated env file outside Git with AOSP_ROOT, MANIFEST_URL, MANIFEST_REV, LUNCH_TARGET and JOBS. Resolve the current stable release to immutable revisions, start with clean upstream and capture its manifest before adding overlays. Do not assume a lunch string from another release.

~~~bash
set -e
: "${AOSP_ROOT:?}" "${MANIFEST_URL:?}" "${MANIFEST_REV:?}" "${LUNCH_TARGET:?}" "${JOBS:?}"
mkdir -p "$AOSP_ROOT"
cd "$AOSP_ROOT"
repo init -u "$MANIFEST_URL" -b "$MANIFEST_REV"
repo sync -c -j"$JOBS"
repo manifest -r -o pinned-manifest.xml
source build/envsetup.sh
lunch "$LUNCH_TARGET"
m -j"$JOBS"
launch_cvd --daemon
adb devices -l
~~~

Choose the Cuttlefish serial explicitly, wait for sys.boot_completed=1 with a timeout, collect baseline results and stop with stop_cvd. Generate scripts/build/aosp.sh, scripts/test/cuttlefish.sh and scripts/test/sensor-probes.sh with branch-specific command validation. Repeat with the pinned OS11 manifest and compare. Avoid unsupported Mac-native full builds.

### C. Preinstall and independently update AadiShield

1. Produce a release APK with a dedicated APK signing key using controlled CI. Run Gradle release tests, assembleRelease and Android Build Tools apksigner verify --verbose --print-certs. Record SHA-256, signing lineage, versionCode, versionName, minimum OS bridge and schema versions. Keep private keys offline or in managed signing infrastructure.
2. Import the verified artifact as a Soong android_app_import using presigned: true and product_specific: true where supported. Add the module to PRODUCT_PACKAGES in the device product configuration. Install as a regular product app. Avoid platform signing, shared system UID and privileged allowlists. Validate alignment, dex handling and resulting installed certificate against the original. Include a tested factory filter baseline and a separate OS bridge service.
3. Boot without a network. Verify package presence, bridge authentication and native defaults before opening the dashboard. Check package path and version with adb shell pm path and dumpsys package on the selected lab target. No app update may replace the OS sensor gate.
4. Publish a higher versionCode with the same package and compatible signer through a signed HTTPS release channel. Verify release metadata, APK digest and signer. Use platform PackageInstaller with user confirmation where required or an approved OS installer. Do not assume silent updates. Avoid unnecessary install-package permission. Separate APK updates, daily data updates, browser engine releases and OS OTAs.
5. Test an update over the preloaded APK using adb install -r on a lab device, then repeat through the actual user distribution flow. Verify active code path, migrations, settings, VPN state after restart, bridge handshake and no full OS reboot requirement. Package replacement may interrupt the stock VPN. Surface downtime and retest always-on recovery.
6. Maintain current and previous contract support. Test factory fallback after removal of updates. Older clients must fail safely on newer schemas. Prefer forward-fix releases with higher versionCode. Preserve native policy if the UI fails. Keep factory APK patched via later OTAs.
7. Evaluate direct signed distribution first. Review current Play rules for VpnService, other-app ad interference, package visibility and updates before store submission. Do not assume the full blocker qualifies. Never evade review. Different signing identities cannot transparently update each other. Plan compatible signing before enrolling in store-managed signing or use separately identified builds with explicit migration.

### D. Production OS11 release

Create scripts/build/release.sh, scripts/test/ota.sh and a device-specific recovery guide. Build a production user target, generate target-files, sign with release keys using branch-supported releasetools, verify AVB and generate full and incremental OTA packages. Verify payload signatures, device assertions, anti-rollback metadata, storage and battery checks. Test supported A/B slot fallback and failed update recovery on lab hardware. Never assume downgrades are safe.

Before physical deployment document exact model, bootloader policy, firmware prerequisite, backup, data-wipe warning, signed factory recovery image and manufacturer-specific restore procedure. Stop if identity, unlock eligibility or safe recovery is uncertain. Never issue generic relock instructions. Require explicit approval for each destructive operation.

Stage internal → developer preview → beta → stable. Publish hashes, support matrix, SBOM, licenses, known limitations, security patch level, upgrade and recovery steps. Monitor upstream Android, vendor, networking and browser advisories. Assign owners, severity deadlines, emergency release process, signing-key rotation, incident response, disclosure contact and device end-of-support dates. Use voluntary local reports without telemetry.

## 11. Required first deliverables and reference checks

Create docs/architecture/{system-overview,sensor-guard,network-guard,privacy-engine,aadishield-bridge,browser,filter-updates}.md, docs/security/{threat-model,security-baseline}.md, docs/development/{build-environment,aosp-version-selection,testing-strategy,risk-register}.md, docs/devices/device-support-strategy.md, docs/compatibility/{apps,sensors,network}.md and docs/releases/{apk,ota,filters,recovery}.md as work progresses. Threat model untrusted APKs, confused deputies, malicious filters, compromised distribution, shared identities, hostile networks, physical access, logs, firmware and service crashes. Record residual risks and trust assumptions.

Check these primary references again at implementation time. Record date, pinned versions and any changed platform or distribution rules.

- [AOSP requirements](https://source.android.com/docs/setup/start/requirements), [build](https://source.android.com/docs/setup/build/building), [Cuttlefish](https://source.android.com/docs/devices/cuttlefish/get-started) and [device testing](https://source.android.com/docs/setup/test)
- [Android permissions](https://developer.android.com/training/permissions/requesting), [eBPF traffic accounting](https://source.android.com/docs/core/data/ebpf-traffic-monitor) and [OTA](https://source.android.com/docs/core/ota)
- [VPN guide](https://developer.android.com/develop/connectivity/vpn), [VpnService](https://developer.android.com/reference/android/net/VpnService) and [ConnectivityManager](https://developer.android.com/reference/android/net/ConnectivityManager)
- [WorkManager scheduling](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work), [app signing](https://developer.android.com/studio/publish/app-signing) and [PackageInstaller](https://developer.android.com/reference/android/content/pm/PackageInstaller)
- [Play device and network abuse policy](https://support.google.com/googleplay/android-developer/answer/9888379), [Play Integrity verdicts](https://developer.android.com/google/play/integrity/verdicts) and [DNS filtering limitations](https://adguard-dns.io/kb/adguard-home/faq/)
- [GeckoView](https://mozilla.github.io/geckoview/), [Android compatibility](https://source.android.com/docs/compatibility) and [Android security bulletins](https://source.android.com/docs/security/bulletin)

**Start now with phase 0.** End the first session with a host readiness verdict for each track, an evidence-backed architecture recommendation, passing or blocked policy tests, the smallest next build command and the next unresolved engineering risk. Do not substitute a launcher, mock dashboard or VPN-only prototype for the completed OS.
