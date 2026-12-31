# 0003: App toolchain and SDK levels

Date: 2026-12-30. Status: accepted. Built and tested on macOS arm64.

| Item | Choice | Reason |
|---|---|---|
| Minimum SDK | 29 | First release with `getConnectionOwnerUid`, which the per-app firewall needs |
| Compile SDK | 37 | Highest supported by the chosen Android Gradle Plugin |
| Target SDK | 36 | Meets Play's current rule. Target 37 also makes LAN access a runtime permission, which needs its own design for forwarded traffic |
| Android Gradle Plugin | 9.5.3 | Latest stable when checked |
| Gradle | 9.9.4 | Distribution and wrapper checksums match the published values |
| Kotlin | 2.5.0 | Declared explicitly, because the plugin's built-in default is older |
| JDK | 17 | Required by the plugin |
| NDK | 28.2.13676358, packet lab only | OS11Shield has no native code yet. The lab also needs Go 1.27.5 and Rust 1.101.0 |

Dependencies are verified by SHA-256. The values were recorded on first download, so they detect later changes but do not prove the first download was genuine. The Gradle wrapper and the two AAPT2 entries were compared with published checksums.

Compose, Room and WorkManager are planned but not added, because nothing uses them yet.

Sources: [AGP 9.5](https://developer.android.com/build/releases/agp-9-5-0-release-notes), [built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin), [Play target SDK](https://support.google.com/googleplay/android-developer/answer/11926878).
