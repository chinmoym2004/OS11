# VPN life cycle prototype on Android 10, 14 and 16

*Recorded before the app was renamed from AadiShield to OS11Shield. Names, paths and hashes are as they were. Current builds use `os11shield` in their place.*

Date: 2026-12-31. Result: **pass, on virtual hardware only**. This says nothing about physical phones.

The prototype opens and closes a local tunnel. It **does not forward, filter or read traffic**. Only documentation addresses (`192.0.2.0/24` and `2001:db8::/32`) are routed into it.

| Item | API 29 | API 34 | API 36 |
|---|---|---|---|
| Image (`default`, arm64-v8a) | Revision 8 | Revision 2 | Revision 2 |
| Fingerprint, `Android/sdk_phone64_arm64/…:userdebug/test-keys` | `emulator64_arm64:10/QSR1.211112.002/7910984` | `emu64a:14/UE1A.230829.036.A1/11228894` | `emu64a:16/BE2A.250530.026.D1/13818094` |
| Instrumented tests | 10 of 10 | 10 of 10 | 10 of 10 |

Debug APK SHA-256: `b7695f98231b9ac4e85ea1df0b19b836705c28fb0acea2723491842b90de79ce`. Built from uncommitted changes on top of `dbedee9`.

## What the tests show

Seven tests cover the VPN, three cover the launch screen. One launch test, for the status bar, is skipped below API 35 but still counted.

- Refusing consent starts nothing, and the screen says so.
- Start, Pause, Resume and Stop work from the app. Pause and Stop work from the notification.
- When another VPN app takes over, the tunnel closes and the app reports it.
- Starting without consent fails with a reported reason and no crash.
- Test addresses use the tunnel only while it runs. Ordinary IPv4 and IPv6 addresses never do.

**A takeover during a pause goes unnoticed.** Android tells the app nothing, so the screen keeps saying "paused" until the user presses Resume, which then stops with a reason.

## Start timing

Milliseconds from the start request, 20 starts each. Consent was already given, the app was open and its process was running. The three emulators ran at the same time on one Mac.

| Step finished | API 29, median / max | API 34, median / max | API 36, median / max |
|---|---|---|---|
| Service in the foreground | 7 / 18 | 8.5 / 60 | 6.5 / 18 |
| Tunnel open | 13 / 24 | 16 / 67 | 13.5 / 27 |

A real packet stack will add to this. Phones will differ.

## Fresh install by script

On all three versions: install, press Start, accept the VPN. On API 34 and 36 notifications were refused first.

- The service reached the foreground, and stayed there 3 seconds after going to the home screen.
- A web request by host name succeeded before, during and after the VPN ran.
- Force-stopping the app removed the tunnel.
- With notifications refused, the notification and its Pause and Stop buttons do not appear. The app's own buttons remain.

`ping` was unreliable on the API 34 and 36 emulators with the VPN on and off alike, so it is not used as evidence.

## Do the tests catch a broken service?

Six scratch copies had one fault each. Every fault made at least one test fail.

| Fault | Run on |
|---|---|
| Revocation ignored | API 29 |
| Refusal not reported | API 29 |
| Tunnel left open on Pause | API 29 |
| Default route added | API 36 |
| Missing tunnel treated as success | API 36 |
| Service never enters the foreground | API 34 |

The first version of the tunnel fault only dropped the reference without closing it. It was caught on API 34 by one test, not the one that checks Pause. The version listed keeps the tunnel open, and the Pause check catches it.

## Not tested

Phones, API 30 to 33 and 35, forwarding, removing the VPN in Settings, always-on, reboot, work profiles, network changes, long runs, battery managers, starting from a dead process, TalkBack.

## Reproduce

Start one emulator per API level as in the [first run](../install-launch/README.md): ports 5580 (API 36), 5582 (API 29) and 5584 (API 34). Then:

```bash
ANDROID_SERIAL=emulator-5580,emulator-5582,emulator-5584 ./gradlew :apps:aadishield:connectedDebugAndroidTest
```

This run used `adb install` and `am instrument` with the same APKs instead of that Gradle task. Timings are in logcat under `VpnTiming`.
