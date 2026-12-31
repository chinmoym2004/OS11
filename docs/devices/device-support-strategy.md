# Device support

**Supported devices: none.** OS11 will never claim to run on any Android phone. Each model and region is evaluated separately.

| Stage | Meaning |
|---|---|
| Experimental | Boots. Data loss expected |
| Developer preview | Core functions tested, known gaps listed |
| Beta | Daily use, OTA and recovery tested |
| Stable | All release gates met, safe relock verified on that model |
| End of support | No security updates |

## Order

1. Cuttlefish.
2. One reference phone, chosen in phase 8.
3. Others one at a time. A generic system image that boots counts only as experimental evidence.

## Choosing the reference phone

All must be yes before buying or unlocking one:

- Official bootloader unlock for that exact model, region and carrier.
- Relocking with our own verified boot key is supported and documented.
- Kernel source is available, and vendor files may be redistributed or fetched by the user.
- Firmware updates will continue for the planned support period.
- A tested factory restore route exists.

Google does not publish Pixel phone device trees in the AOSP 17 manifest. Even a Pixel therefore needs work to assemble them.

## Record for each device

Codename, region, bootloader, kernel, camera, audio, NFC, Wi-Fi, Bluetooth, GPS, biometrics, modem, VoLTE, VoWiFi, 5G, battery, verified boot, encryption, relock, OTA, recovery.

Unlocking, flashing, wiping and relocking each need explicit approval.
