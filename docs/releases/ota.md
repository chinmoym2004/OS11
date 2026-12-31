# OS11 OTA releases

Status: proposed. Blocked by the missing build host. `scripts/build/release.sh` and `scripts/test/ota.sh` do not exist yet.

1. Build the `user` target and its target-files package.
2. Sign with release keys using the pinned branch's own tools.
3. Check verified boot, rollback index and device assertions.
4. Generate full and incremental packages.
5. Test on Cuttlefish, then lab hardware: normal update, power loss, full disk, low battery, corrupt payload, fallback to the other slot.
6. Move through internal, developer preview, beta and stable.

A failed update must return to the previous working slot. Downgrades are not assumed to be safe.

Publish the patch level, hashes, supported devices, known limits, SBOM and recovery steps with every release. Publishing and production signing need explicit approval.
