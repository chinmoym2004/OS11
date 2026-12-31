# 0001: Build OS11 on AOSP

Date: 2026-12-30. Status: accepted for phases 1 to 7. Revisit before phase 8.

## Decision

Start from upstream AOSP on Cuttlefish. Keep OS11 changes as Repo projects or a reviewable patch series.

## Why

The first proof is a camera gate on virtual hardware, and AOSP supports Cuttlefish directly. Starting elsewhere would add another project's patches to the code we must understand first.

## Compared on 2026-12-30

| Base | Current state | Hardware | Licence and redistribution | Why not now |
|---|---|---|---|---|
| AOSP | Android 17 QPR2, `android-17.0.0_r2` | Cuttlefish. The manifest has no Pixel phone device trees | Mostly Apache-2.0, GPL-2.0 kernel | Chosen |
| GrapheneOS | On 17 QPR2 since build 2026120400 | Pixel 6a to 10 in production, Pixel 11 experimental | MIT for its own work, plus upstream. Name and logo are trademarked | Strongest hardening. Its patches would sit underneath ours |
| CalyxOS | Version 8 on Android 17 | Pixel, Fairphone, Motorola | Not verified | Bundles choices, such as microG, that we want to evaluate separately |
| LineageOS | 24.0, pinned to `android-17.0.0_r1` | Broadest | Not verified | Device coverage is a phase 8 question |
| /e/OS | 4.6.1 on Android 14 to 16 | Broad, via LineageOS | Not verified | Behind on platform version |

## Cost we accept

- Phase 8 must supply device trees and vendor files itself, and check the right to redistribute them. If that is too expensive, compare GrapheneOS and LineageOS again and record a new decision.
- AOSP receives platform fixes shortly after *quarterly* bulletins. That is our reading of Google's schedule, and it means plain AOSP may lag in other months. See R08.
