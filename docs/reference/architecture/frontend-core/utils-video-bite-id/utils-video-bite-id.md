# Utils Video Bite Id

The Utils Video Bite Id module provides the shared identity rules for video-bite and teaser elements. It defines the identity shape, validates and repairs per-element identifiers, generates new identifiers, and exposes the single matching predicate used when video-bite arrays are merged or reconciled.

The module is intentionally small and isomorphic. It can run in browser-based administrative editing and in Node-based reconciliation without a runtime service dependency. Its source implementation is [video-bite-id.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/video-bite-id.ts).

## Purpose And Scope

The Utils Video Bite Id module solves two related problems:

- Establishing a stable identifier for each video-bite or teaser element.
- Determining whether an incoming element represents an existing element when URLs or identifiers have changed during media processing.

The module does not persist data, perform media transformation, call an API, or own the surrounding video-processing model. Instead, it supplies deterministic identity primitives to the writers and reconciliation code that manage those concerns.

The identity is scoped to the containing table, row, and column. An eight-character lowercase hexadecimal identifier is therefore a local element key rather than a globally unique database identifier.

## Core Component

### Bite Identity

`BiteIdentity` is the identity-relevant subset of a video-teaser-like value:

- `id` is optional and carries the stable eight-character element identifier.
- `url` is required and represents the current or incoming media URL.
- `source_url` is optional and preserves an earlier storage URL when processing changes the active URL, such as a transition to HLS.

The interface is deliberately narrower than the complete video-teaser type. Matchers and stampers only need these fields, which keeps the utility reusable across editor, ingestion, and reconciliation contexts.

## Public API

### `BITE_ID_RE`

`BITE_ID_RE` validates the identifier format. A valid value contains exactly eight lowercase hexadecimal characters. The regular expression checks format only; uniqueness is enforced by `ensureBiteIds` within the array being processed.

### `generateBiteId`

`generateBiteId()` creates an identifier by calling the local `randomId` helper, removing hyphens, and taking the first eight characters. The implementation keeps generation independent of browser-only APIs and uses no external package at this module boundary.

The generated value should be treated as unique within the relevant array and scope, not as a globally unique identifier.

### `ensureBiteIds`

`ensureBiteIds<T extends { id?: string }>(bites)` normalizes an array of elements:

1. It tracks identifiers already seen in the current array.
2. It preserves an identifier when it has the expected format and has not appeared earlier.
3. It generates a replacement for a missing, malformed, or duplicate identifier.
4. It repeats generation if the new value collides with an identifier already seen.
5. It returns a new array only when at least one element changed.

The result has two fields:

- `bites`, containing the normalized elements.
- `changed`, indicating whether persistence or downstream handling is required.

The unchanged fast path is significant: when all identifiers are valid and unique, the function returns the original array reference and sets `changed` to `false`. When normalization is required, changed elements are shallow copies with repaired identifiers, while unrelated properties are preserved.

### `matchBiteElement`

`matchBiteElement(existing, incoming)` is the module's single element-identity predicate. It considers an incoming element a match when any of the following conditions is true:

1. Both elements have an identifier and the identifiers are equal.
2. The incoming URL equals the existing current URL.
3. The incoming URL equals the existing `source_url`.

The predicate intentionally does not reject a match merely because both elements have different identifiers. Redelivered media ingest can regenerate an identifier, and stale editor data can retain an earlier URL. URL-based fallbacks allow those representations to refer to the same logical clip.

The predicate itself does not enforce one-to-one array matching. A caller comparing arrays must consume each existing element at most once, creating multiset behavior rather than allowing multiple incoming elements to bind to the same existing element.

## Architecture Overview

The module sits between video-bite data producers and the code that writes or reconciles arrays of elements. It has one direct utility dependency, `randomId`, and no dependency on persistence, networking, media services, or framework state.

```mermaid
flowchart LR
    Editor["Administrative Editor"] --> Normalizer["ensureBiteIds"]
    Ingest["Video Ingest"] --> Matcher["matchBiteElement"]
    Reconcile["Mux Reconciliation"] --> Matcher
    Normalizer --> Writers["Video-Bite Writers"]
    Matcher --> Writers
    Matcher --> Guard["Reconciliation Clobber Guard"]
    Normalizer --> Generator["generateBiteId"]
    Generator --> RandomId["randomId Helper"]
```

The editor path repairs element identity before a write. The ingestion and reconciliation paths use the same matching rule, preventing different callers from implementing incompatible notions of identity.

## Identity And Matching Model

A video-bite element can move through several URL states. For example, an editor may hold a plain storage URL, while a media pipeline may replace the active URL with an HLS URL and retain the original value in `source_url`. The matching order handles these representations without requiring the identifier to remain unchanged.

```mermaid
flowchart TD
    Incoming["Incoming Bite"] --> IdCheck{{"Both IDs Match?"}}
    IdCheck -->|"Yes"| Match["Existing Element Matches"]
    IdCheck -->|"No"| UrlCheck{{"Incoming URL Equals Existing URL?"}}
    UrlCheck -->|"Yes"| Match
    UrlCheck -->|"No"| SourceCheck{{"Incoming URL Equals Existing Source URL?"}}
    SourceCheck -->|"Yes"| Match
    SourceCheck -->|"No"| NoMatch["No Match"]
```

The checks are any-of matching legs, not a strict identity hierarchy. In particular, an identifier mismatch does not short-circuit URL checks.

## Identifier Normalization Flow

`ensureBiteIds` is intended for arrays that may have been edited, copied, imported, or produced by older code. Its normalization behavior is local to one invocation and does not mutate the input elements in place.

```mermaid
flowchart TD
    Start["Bite Array"] --> Inspect["Inspect Next Element"]
    Inspect --> Valid{{"Valid Unseen ID?"}}
    Valid -->|"Yes"| Preserve["Preserve Element"]
    Valid -->|"No"| Generate["Generate Replacement ID"]
    Generate --> Collision{{"ID Already Seen?"}}
    Collision -->|"Yes"| Generate
    Collision -->|"No"| Stamp["Shallow Copy With ID"]
    Preserve --> More{{"More Elements?"}}
    Stamp --> More
    More -->|"Yes"| Inspect
    More -->|"No"| Result["Return Array And Changed Flag"]
```

This flow handles three repair cases:

- A missing `id`.
- An `id` with invalid format.
- A repeated `id` caused, for example, by copying an existing bite.

## Array Reconciliation Contract

When a caller reconciles an incoming array with an existing array, it should apply `matchBiteElement` as a one-to-one matching operation:

```mermaid
sequenceDiagram
    participant Incoming as Incoming Array
    participant Matcher as Match Predicate
    participant Existing as Existing Array
    participant Writer as Array Writer
    Incoming->>Matcher: Compare next incoming element
    Matcher->>Existing: Search unused existing elements
    Existing-->>Matcher: Return first matching candidate
    Matcher-->>Writer: Bind candidate at most once
    Writer->>Writer: Preserve or update the bound element
    Incoming->>Matcher: Continue until all incoming elements are processed
```

The at-most-once rule is outside the predicate because it depends on array-level state. Without it, duplicate incoming URLs could repeatedly match one existing element and accidentally clone its identifier across multiple output elements.

## Data And Side-Effect Boundaries

| Concern | Responsibility of this module |
| --- | --- |
| Element identity shape | Defines `BiteIdentity` |
| Identifier format | Defines and exports `BITE_ID_RE` |
| Identifier generation | Generates eight-character lowercase hexadecimal candidates |
| Duplicate repair | Re-stamps duplicate and invalid identifiers within an array |
| Matching | Applies ID and URL fallback rules |
| Persistence | Not handled |
| Media conversion | Not handled |
| API or database access | Not handled |
| Array-level one-to-one consumption | Required from callers |

The functions are synchronous and deterministic with respect to their inputs except for generated identifiers. `ensureBiteIds` preserves input references on the no-change path and creates shallow copies only for elements that require a new identifier.

## Integration Guidance

### Before Persisting Edited Bites

Call `ensureBiteIds` on the complete bite array before persistence. If `changed` is `false`, callers can avoid an unnecessary write. If it is `true`, persist the returned `bites` array rather than the original array.

### During Ingest Reconciliation

Use `matchBiteElement` for each incoming element and mark an existing candidate as consumed after it is matched. Do not replace the predicate with an identifier-only comparison because redelivery and URL transitions can produce different identifiers for the same clip.

### During Clobber Protection

When deciding whether an incoming result may overwrite an existing array, use the same predicate as the merge path. Keeping both operations on the shared predicate prevents a clip from being considered the same during one operation and different during another.

### When Copying Or Constructing Elements

Do not intentionally reuse an existing element identifier for a newly independent element. If copied data enters an array, `ensureBiteIds` will re-stamp the duplicate, but producers should still preserve the distinction between cloning a logical element and creating a new one.

## Edge Cases And Invariants

- An absent identifier is repaired.
- An identifier containing uppercase hexadecimal characters is invalid because the accepted format is lowercase only.
- An identifier of fewer or more than eight characters is invalid.
- A correctly formatted identifier repeated later in the same array is re-stamped.
- Generated identifiers are checked against identifiers already seen in the current array.
- Two elements with different identifiers may still match when their URLs establish continuity.
- `existing.source_url` is considered only when it is present.
- The predicate does not compare `source_url` values to each other.
- The input array is treated as read-only by the normalizer; changed elements are copied rather than mutated.
- One-to-one consumption is an array reconciliation invariant and must be implemented by the caller.

## Testing Considerations

Tests for consumers of this module should cover both individual functions and array-level behavior:

1. Accept a valid, unique eight-character lowercase hexadecimal identifier.
2. Replace missing, malformed, and duplicate identifiers.
3. Confirm that an unchanged array returns the same array reference and `changed === false`.
4. Confirm that normalization returns `changed === true` and preserves unrelated element fields.
5. Match equal identifiers.
6. Match equal current URLs even when identifiers differ or are absent.
7. Match an incoming URL against an existing `source_url`.
8. Reject unrelated identifiers and URLs.
9. Verify that an array reconciler consumes each existing element at most once.
10. Verify that repeated generated candidates are retried when they collide with an already-seen identifier.

## Operational Summary

Utils Video Bite Id is a focused identity boundary for video-bite data. `BiteIdentity` limits the matching surface, `BITE_ID_RE` defines the accepted key format, `generateBiteId` supplies repair values, `ensureBiteIds` makes arrays safe to persist, and `matchBiteElement` centralizes continuity rules across merge and reconciliation paths. Its value comes from consistency: every writer that uses these primitives applies the same identity semantics across editor sessions, redelivered ingests, and media URL transitions.
