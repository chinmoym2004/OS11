# Protected browser

Status: proposed. The engine choice waits for the prototype in [ADR 0004](../decisions/0004-browser-and-packet-stack.md).

One module serves OS11Shield on stock phones and the OS11 browser. Filter rules are data. Code ships only inside signed app releases.

## What is promised

| Claim | Position |
|---|---|
| Blocks known ad and tracker requests in this browser | Goal, tested with local fixtures |
| Hides known page ads on YouTube's mobile site | Goal, checked in dated manual tests |
| Removes every YouTube video ad | **Never claimed** |
| Filters the YouTube app or other browsers | **Never claimed** |

A test session in which no ad was served does not count as a pass. Record removed page ads, blocked media attempts, visible ads, skipped tests and broken playback separately.

If a filter breaks a page, the user can add a visible site exception and undo it later.

## Risk

The browser is the largest attack surface in the app. GeckoView releases about every two weeks, so a release process that ships an engine update within days is a condition for including it (R04).
