# SensorGuard

Status: proposed. No AOSP source has been read or changed.

**Invariant:** ordinary capture is delivered only when Android permission and AppOps allow it, global switches allow it, the user is unlocked, the caller is eligible, and an unexpired OS grant matches that identity, sensor and session. If the service fails, new capture is denied and active capture stops.

## Grant lifecycle

```mermaid
stateDiagram-v2
    [*] --> Blocked
    Blocked --> Pending: eligible foreground request
    Pending --> Active: user approves and checks pass again
    Pending --> Blocked: deny, timeout or focus lost
    Active --> Revoked: session end, expiry, switch, lock, kill or global block
    Revoked --> Blocked
```

- A grant lives in memory only. It is bound to user, UID, signer, client Binder, session and sensor, with a monotonic deadline.
- Camera and microphone are separate grants. There is no permanent option and no preselected allow.
- The dialog belongs to SystemUI, rejects obscured touches and limits repeat prompts.
- No media lock or critical Binder thread waits for the user.
- Checks run again after approval and before the first frame or sample.

## Open question that decides the design (R01)

| Option | Benefit | Risk |
|---|---|---|
| Hold the open request asynchronously | Apps need no change | Apps or the camera service may time out |
| Refuse now, let the app retry after approval | Simple and safe | Some apps show an error and never retry |

Prototype both on Cuttlefish with an app that already holds `CAMERA`, and record which apps need a retry.

## Source map

Checked on branch `android17-qpr2-release` on 2026-12-30. **Existence only: none of this code has been read.**

| Area | Path |
|---|---|
| Camera service | `frameworks/av/services/camera/libcameraservice/CameraService.cpp` |
| Audio capture | `frameworks/av/services/audioflinger/AudioFlinger.cpp` |
| Audio policy | `frameworks/av/services/audiopolicy/service/AudioPolicyService.cpp` |
| Sensor privacy | `frameworks/base/services/core/java/com/android/server/sensorprivacy/SensorPrivacyService.java` |
| AppOps | `frameworks/base/services/core/java/com/android/server/appop/AppOpsService.java` |
| Permissions | `frameworks/base/services/core/java/com/android/server/pm/permission/PermissionManagerService.java` |
| Sensor dialog in SystemUI | `frameworks/base/packages/SystemUI/src/com/android/systemui/sensorprivacy/SensorUseStartedActivity.kt` |

Still to map: camera providers and HALs, AAudio's direct path, the window and activity services, PermissionController, telephony audio and hotword capture. A newer permission implementation, `PermissionService.kt`, probably handles most checks (*not verified*).

## Order of work

1. Camera only, one foreground app, Cuttlefish (phase 2).
2. Revocation on every trigger, measuring the last frame delivered. Target p95 below 250 ms.
3. Microphone, then calls (phase 3). Emergency calling is tested in a lab and never with live emergency calls.
