# Recovery

Status: outline. No procedure here has been tested, and there is no device to recover.

| Problem | Intended recovery |
|---|---|
| App update breaks OS11Shield on stock Android | Install a fixed, higher version. Uninstalling removes the VPN |
| Network blocked after removing the app with lockdown on | Turn off "Block connections without VPN" in Android's VPN settings |
| Policy blocks too much | Offline reset in the app. On OS11 also in system settings |
| Bad filter bundle | Previous good snapshot stays active |
| OS11Shield broken on OS11 | OS controls keep working. Removing updates restores the factory version |
| Failed OTA | Automatic return to the previous slot |
| Device does not boot | Signed factory image for that exact model, with the maker's procedure |

Before any physical release, each supported model needs its own guide covering firmware prerequisites, backup, data-wipe warning, restore steps and relock conditions.

There are deliberately no generic flash or relock commands here. On the wrong device or state they can make a phone permanently unusable.
