# Filter updates

Status: proposed.

```mermaid
flowchart LR
    SRC["Licensed sources"] --> PUB["Publisher: parse, test, sign"]
    PUB --> DL["Private staging on device"]
    DL --> CHK["Verify signature, sequence, expiry, size, digest"]
    CHK --> COMP["Compile and run canaries"]
    COMP --> ACT["Swap active snapshot"]
    CHK -- fail --> KEEP["Keep last good snapshot"]
    COMP -- fail --> KEEP
```

- **Schedule:** unique periodic work `os11shield.filter.refresh.v1`, every 24 hours with jitter, network required. Launch and reconnect queue one deduplicated catch-up job. Android may delay it, so no exact time is promised.
- **Staleness:** shown after 48 hours.
- **Manifest:** schema, channel, increasing sequence, issue and expiry times, minimum engine version, size, digest, URL, source notices, key ID.
- **Keys:** separate from the APK and OTA keys, with a rotation and revocation process.
- **Rollback:** only through an authorised, logged action. Replaying an older sequence is rejected.
- **User rules** are stored apart and survive every refresh.
- **Baseline:** a verified snapshot ships in the app, so filtering works offline from the first start.
- **No code** ever arrives through this channel. OS11 and the browser verify a snapshot themselves before using it.

Prefer an established signed-update design such as TUF to a custom one. That choice is open.

Which lists may be shipped is a licence question. See [upstream and licences](../development/upstream-and-licences.md).
