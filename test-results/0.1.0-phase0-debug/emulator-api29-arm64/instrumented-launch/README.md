# Instrumented launch test on Android 10 and 16

*Recorded before the app was renamed from AadiShield to OS11Shield. Names, paths and hashes are as they were. Current builds use `os11shield` in their place.*

Date: 2026-12-31. Result: **pass, on virtual hardware only**. This says nothing about physical phones.

| Item | API 29 | API 36 |
|---|---|---|
| Image (`default`, arm64-v8a) | Revision 8 | Revision 2 |
| Fingerprint | `Android/sdk_phone64_arm64/emulator64_arm64:10/QSR1.211112.002/7910984:userdebug/test-keys` | `Android/sdk_phone64_arm64/emu64a:16/BE2A.250530.026.D1/13818094:userdebug/test-keys` |
| Launcher opens a screen that claims no protection | Pass | Pass |
| App requests no permissions | Pass | Pass |
| Status bar icons contrast with the background | Skipped, applies from API 35 | Pass, light mode |

Debug APK SHA-256: `dc56161b987f121ec24617bc5d1d3fd40f0ade0447502ffbae9b65e0dc6387c5`. AndroidX Test runner 1.7.0.

`light.png` is API 29 in light mode. The status bar is readable there without the API 35 theme.

## Does the test catch a broken app?

A scratch copy had three faults at once: one capability line missing, an added `INTERNET` permission, and the status bar fix turned off. On API 36 all three tests failed. On API 29 the two that apply failed. Each failure named its own fault. This run was before the rename to OS11, which changed one label.

Not tested: API 30 to 35, dark mode in the automated test, reboot, uninstall, network traffic, TalkBack.

## Reproduce

Start one emulator per API level as in the [first run](../../emulator-api36-arm64/install-launch/README.md), using `system-images;android-29;default;arm64-v8a` on port 5582 for API 29. Then:

```bash
ANDROID_SERIAL=emulator-5580,emulator-5582 ./gradlew :apps:aadishield:connectedDebugAndroidTest
```
