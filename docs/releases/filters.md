# Filter releases

Status: proposed. Design: [filter updates](../architecture/filter-updates.md).

For each bundle the publisher job must:

1. Fetch only approved sources and record their versions.
2. Confirm each licence and include its notice.
3. Parse, normalise and remove duplicates. Report unsupported syntax.
4. Run fixtures that must stay blocked and fixtures that must stay reachable.
5. Stop for human review if the size or the set of domains changes unexpectedly.
6. Sign the manifest with the filter key and increase the sequence.

**Bad bundle published:** issue a corrected bundle with a higher sequence. Never reuse a sequence number.

**Key compromised:** revoke it through the rotation process and ship the new trusted key in an app update. This must be rehearsed before launch.

No bundle may be published until the licence review (R11) is finished.
