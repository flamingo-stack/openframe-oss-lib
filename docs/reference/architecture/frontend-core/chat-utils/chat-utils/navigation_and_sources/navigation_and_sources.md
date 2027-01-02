# Navigation And Sources

The Navigation And Sources sub-module provides one source-row CTA, record destination, tab policy, and navigation execution path for cards, chips, citations, search results, and embedded links.

## Pipeline

```mermaid
flowchart LR
    input["Source or Record"] --> cta["resolveSourceRowCTA"]
    cta --> destination["Record Destination"]
    destination --> policy["navLinkTarget"]
    policy --> execute["executeNavigation"]
    execute --> host["Host Router or Browser"]
```

`SourceRowCTA` contains a safe URL, platform, icon, label, Ask eligibility, and optional `ChatRef`. URLs come from the server or the host composer; the library does not invent record routes. `CardDestination` combines a reference with fetched row data and preserves document paths.

## Navigation Rules

Host mode follows explicit tab choice, platform comparison, and cross-origin fallback. Embed mode resolves relative links against `defaultContentOrigin` and generally opens externally, while host-owned relative routes remain in-app. Modifier and non-primary clicks remain browser-native. Primary clicks use the host router, same-page hash handling, or browser fallback through one executor.

`splitCitedSources` preserves reading order, canonicalizes record identities, separates cited from uncited rows, and groups each half by table. `chatChipClass` keeps citation, inline-card, search-row, and tracking-strip styling in one token family.

## Related Generated Reference

See [Navigation And Sources Reference](../../navigation_and_sources.md).
