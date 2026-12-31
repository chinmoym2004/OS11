# AOSP version

Checked 2026-12-30. Nothing has been downloaded or built, so every command here is untested.

| Item | Value |
|---|---|
| Release | Android 17 QPR2, API 37.2 |
| Tag | `android-17.0.0_r2`, build CP4A.261205.010 |
| Security patch level | 2026-12-05 |
| Moving branch | `android-latest-release`, currently `android17-qpr2-release` |
| Compatibility suite | CTS 17.2 |

**Pin the tag, not the branch.** `android-latest-release` moves. After the first sync, save `repo manifest -r` output in `manifests/`.

```bash
repo init --partial-clone --no-use-superproject -b android-17.0.0_r2 -u https://android.googlesource.com/platform/manifest
```

Expected Cuttlefish target: `aosp_cf_x86_64_only_phone-aosp_current-userdebug`. Confirm it with `lunch` on the synced tree.

## Keeping up

Google publishes platform source in the second and fourth quarters. Check the bulletin every month regardless, and record what our tree is missing. Tags named `android-security-17.0.0_r1` to `_r4` exist; their purpose is *not verified* and matters for this plan.

Before syncing, check for a newer tag and update this page. Foundation choice: [ADR 0001](../decisions/0001-aosp-foundation.md).
