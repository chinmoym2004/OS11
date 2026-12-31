# Install and launch on a stock emulator

*Recorded before the app was renamed from AadiShield to OS11Shield. Names, paths and hashes are as they were. Current builds use `os11shield` in their place.*

Date: 2026-12-31. Result: **pass, on virtual hardware only**. This says nothing about physical phones.

| Item | Value |
|---|---|
| APK | `aadishield-debug.apk`, 0.1.0-phase0-debug, versionCode 1 |
| APK SHA-256 | `80380822fcf7f62ee39384d240f8c6c46a3f978be382ec7078c088624357816f` |
| Image | `system-images;android-36;default;arm64-v8a`, revision 2, no Google services |
| Fingerprint | `Android/sdk_phone64_arm64/emu64a:16/BE2A.250530.026.D1/13818094:userdebug/test-keys` |
| Security patch | 2025-07-05 |
| Emulator | 36.6.11.0, Pixel 8 profile, headless, on an Apple M3 Ultra |

| Check | Expected | Actual |
|---|---|---|
| Install, then install over the top | Success | Success |
| Launch | Activity resumed | Resumed |
| Permissions held or requested | None | None |
| Crashes and ANRs | 0 | 0 |
| Screen says it gives no protection | Yes | Yes |
| Dark mode, 2x text, landscape | Readable, scrolls to the end | Yes |
| Status bar in light mode | Readable | White on near-white at first, fixed, then readable |

Cold start, `am start -W` TotalTime, six launches: 374, 269, 345, 369, 295, 390 ms. An empty shell on a desktop CPU, so not a performance baseline.

`landscape.png` was taken before the status bar fix, which does not affect dark mode.

Not tested: other API levels, reboot, uninstall, network traffic, TalkBack.

## Reproduce

```bash
sdkmanager 'system-images;android-36;default;arm64-v8a'
echo no | avdmanager create avd -n AadiShield_API36 -k 'system-images;android-36;default;arm64-v8a' -d pixel_8
emulator -avd AadiShield_API36 -port 5580 -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics
adb -s emulator-5580 install -r apps/aadishield/build/outputs/apk/debug/aadishield-debug.apk
adb -s emulator-5580 shell am start -W -n com.aaditech.aadishield.debug/com.aaditech.aadishield.MainActivity
```
