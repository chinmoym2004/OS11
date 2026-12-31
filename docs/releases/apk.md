# AadiShield releases

Status: proposed. Release builds are unsigned and no signing key exists.

1. Build in controlled CI from a tagged commit.
2. Sign with the dedicated APK key, held offline or in a managed key service.
3. Run `apksigner verify --verbose --print-certs`. Record SHA-256, signer, version, minimum bridge and schema versions.
4. Test the update over the previous version: data, policies, and VPN state after restart.
5. Publish hash, notes, SBOM and licences.

## Decide before the first public release

- **Signing identity.** Different signers cannot update each other. Decide on Play signing before anyone installs a build.
- **Application ID.** `com.aaditech.aadishield` is a proposal. Verify ownership first.
- **Channel.** Direct distribution first, because Play policy may refuse the full app (R10).

Debug builds use `com.aaditech.aadishield.debug`, so they never overwrite a real installation.

On OS11 the same signed file is imported as a regular product app with `presigned: true`. It gets no platform signature and no privileged permissions. Compare its certificate after the build with the original.
