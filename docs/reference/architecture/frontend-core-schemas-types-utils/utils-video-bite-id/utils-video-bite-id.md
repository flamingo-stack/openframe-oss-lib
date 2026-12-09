# Utils Video Bite Id

The Utils Video Bite Id module provides the shared identity contract and matching utilities for video-bite and teaser elements. It makes the identity of a video element stable across browser-based administration, persistence, ingestion, and server-side Mux reconciliation.

The module is implemented in `openframe-frontend-core/src/utils/video-bite-id.ts` and exposes the `BiteIdentity` interface, the `BITE_ID_RE` validation pattern, `generateBiteId`, `ensureBiteIds`, and `matchBiteElement`.

## Purpose And Scope

Video bites are JSON elements stored in `video_bites` and `teasers` collections or fields. A bite can begin with a storage URL and later be rewritten to an HLS URL by the video pipeline. It can also be copied, re-saved from a stale editor session, or delivered again by an ingestion process.

The module addresses three related problems:

- Assigning a compact, valid identifier to every bite element.
- Detecting and repairing missing or duplicate identifiers within an array.
- Matching an incoming element to an existing element even when URLs or identifiers have changed during processing.

The implementation is deliberately isomorphic and dependency-light. It runs in both the browser-based administrative editor and the Node-based hub reconciliation sweep. Its only imported helper is `randomId`.

## Architecture Overview

The module is a small identity boundary used by two classes of callers: bite writers that merge results into stored data, and reconciliation logic that protects existing elements from accidental replacement.

```mermaid
flowchart LR
    Editor["Admin Editor"] --> Identity["Utils Video Bite Id"]
    Ingest["Video Ingest"] --> Identity
    Mux["Mux Reconciliation"] --> Identity
    Identity --> Stamp["ensureBiteIds"]
    Identity --> Match["matchBiteElement"]
    Stamp --> Stored["Stored Video Bites"]
    Match --> Merge["Merge Or Clobber Guard"]
    Merge --> Stored
    Identity --> Contract["BiteIdentity Contract"]
    Contract --> Teaser["Video Teaser Data"]
```

### Component Inventory

| Component | Kind | Responsibility |
|---|---|---|
| `BiteIdentity` | TypeScript interface | Defines the identity-relevant fields: optional `id`, required `url`, and optional `source_url`. |
| `BITE_ID_RE` | Regular expression | Accepts exactly eight lowercase hexadecimal characters. |
| `generateBiteId` | Function | Creates a new eight-character bite identifier from `randomId()`. |
| `ensureBiteIds` | Function | Validates, fills, and de-duplicates identifiers while preserving the input array reference when no change is required. |
| `matchBiteElement` | Function | Applies the canonical element-matching predicate across identifiers and URL forms. |

## Identity Model

### Bite Identity Fields

`BiteIdentity` intentionally models only the fields needed to decide whether two elements represent the same bite:

- `id`: an optional stable identifier assigned to the element.
- `url`: the current or incoming URL for the element.
- `source_url`: an optional original storage URL retained after a pipeline changes `url`, such as when a storage URL becomes an HLS URL.

Other `VideoTeaser` fields, such as presentation or transcript metadata, do not participate in identity matching.

```mermaid
classDiagram
    class BiteIdentity {
        +string id
        +string url
        +string source_url
    }
    class VideoTeaser {
        +string id
        +string url
        +string source_url
        +videoMetadata
    }
    VideoTeaser ..|> BiteIdentity : identity subset
```

### Identifier Format

`BITE_ID_RE` accepts identifiers matching `^[0-9a-f]{8}$`. In practical terms, an identifier contains eight lowercase hexadecimal characters. `generateBiteId` removes hyphens from the value returned by `randomId()` and takes the first eight characters.

The identifier is not globally unique. Its safety assumptions are narrower and explicit:

- Collision risk is considered within one bite array, typically with no more than approximately 100 elements.
- Identity is scoped by the containing table, row, and column.
- `ensureBiteIds` checks generated values against identifiers already seen in the current array and retries on collision.

## Identifier Normalization

`ensureBiteIds` accepts a read-only array of objects with an optional `id` and returns an object containing the normalized `bites` array and a `changed` flag.

For each element, the existing identifier is retained only when both conditions hold:

1. It is a string matching `BITE_ID_RE`.
2. It has not already appeared earlier in the array.

Every other element receives a newly generated identifier. The function records identifiers in a `Set` so generated values cannot duplicate valid or newly generated values in the same array.

```mermaid
flowchart TD
    Start["Receive Bite Array"] --> Inspect["Inspect Next Element"]
    Inspect --> Valid{"Valid, Unique Id?"}
    Valid -->|"Yes"| Keep["Keep Existing Element"]
    Valid -->|"No"| Generate["Generate New Id"]
    Generate --> Collision{"Id Already Seen?"}
    Collision -->|"Yes"| Generate
    Collision -->|"No"| Stamp["Copy Element With New Id"]
    Keep --> More{"More Elements?"}
    Stamp --> More
    More -->|"Yes"| Inspect
    More -->|"No"| Result["Return Array And Changed Flag"]
```

### Reference Preservation

The function uses copy-on-write behavior:

- If every element already has a valid, unique identifier, it returns the original array reference cast to the mutable result type and sets `changed` to `false`.
- If any element is changed, it returns a new array and sets `changed` to `true`.

This allows persistence callers to skip an unnecessary write when no identifier repair was needed. When an element is repaired, the element itself is copied with object spread, so unrelated properties remain intact.

### Duplicate Handling

Duplicate identifiers are treated as invalid for the later occurrence. The first occurrence keeps its identifier; each later occurrence receives a new identifier. This is important for copied bites because two array elements must not share the same identity.

The function does not compare URLs while normalizing identifiers. It only guarantees identifier validity and uniqueness within the supplied array. URL-based association belongs to `matchBiteElement` and to the caller's multiset-matching strategy.

## Element Matching

`matchBiteElement(existing, incoming)` is the single canonical predicate for deciding whether two bite elements represent the same logical item.

The predicate evaluates these matching legs:

1. **Identifier match**: both elements have an identifier and the identifiers are equal.
2. **Current URL match**: `incoming.url` equals `existing.url`.
3. **Original URL match**: `incoming.url` equals `existing.source_url`.

The identifier check is not an exclusion rule. Different identifiers do not immediately make elements different because a redelivered ingest can regenerate an identifier for the same clip. URL checks still run in that case.

```mermaid
flowchart TD
    Begin["Compare Existing And Incoming"] --> IdCheck{"Both Ids Exist And Match?"}
    IdCheck -->|"Yes"| Same["Match"]
    IdCheck -->|"No"| UrlCheck{"Incoming Url Equals Existing Url?"}
    UrlCheck -->|"Yes"| Same
    UrlCheck -->|"No"| SourceCheck{"Incoming Url Equals Existing Source Url?"}
    SourceCheck -->|"Yes"| Same
    SourceCheck -->|"No"| Different["No Match"]
```

### Why URL Matching Has Two Forms

A video pipeline can transform an element from an original storage URL to an HLS URL. During that transition, different callers may hold different representations:

- A current stored element may have the HLS URL in `url` and the original storage URL in `source_url`.
- An incoming element may still use the original storage URL in `url`.
- A stale editor session may submit the pre-transformation URL.

The `source_url` comparison lets these representations resolve to the same element without requiring every producer to have the latest transformed value.

## Array-Level Matching Contract

The predicate matches one pair of elements only. A caller matching an entire incoming array against an existing array must consume each existing element at most once.

This is multiset matching rather than unrestricted searching. Without the one-to-one constraint, several incoming elements with the same URL could all match one existing element and incorrectly clone its identifier.

```mermaid
sequenceDiagram
    participant Writer as Bite Writer
    participant Normalizer as Utils Video Bite Id
    participant Existing as Existing Array
    participant Incoming as Incoming Array
    Writer->>Normalizer: ensureBiteIds(incoming)
    Normalizer-->>Writer: normalized bites and changed flag
    Writer->>Incoming: Select next incoming element
    Writer->>Normalizer: matchBiteElement(existing, incoming)
    Normalizer->>Existing: Test id, url, and source_url legs
    Existing-->>Normalizer: Candidate match
    Normalizer-->>Writer: Match result
    Writer->>Existing: Consume each matched element once
    Writer->>Writer: Merge or preserve according to match result
```

## End-To-End Processing Flow

A typical write or reconciliation flow is:

1. Receive a bite array from an editor, ingest process, or reconciliation job.
2. Call `ensureBiteIds` to repair missing and duplicate identifiers.
3. Persist the repaired array only when `changed` is `true`, when persistence is otherwise required, or when the caller is handling a new write.
4. Match incoming elements to existing elements using `matchBiteElement`.
5. Enforce one-to-one consumption when matching arrays.
6. Merge metadata or apply a clobber guard based on the match result.

```mermaid
flowchart LR
    Incoming["Incoming Bites"] --> Normalize["Normalize Ids"]
    Normalize --> Changed{"Changed?"}
    Changed -->|"Yes"| SaveNormalized["Persist Normalized Data"]
    Changed -->|"No"| MatchExisting["Match Against Existing Data"]
    SaveNormalized --> MatchExisting
    MatchExisting --> Consume["Consume Existing Elements Once"]
    Consume --> Merge["Merge Or Guard Replacement"]
    Merge --> Output["Stable Stored Bites"]
```

## Operational Characteristics

### Determinism And Stability

Existing valid identifiers are stable because normalization preserves them. New identifiers are random and therefore should not be regenerated for elements that already have valid unique identifiers.

The matching predicate is intentionally tolerant of identifier changes. This protects data continuity when an upstream process redelivers an element with a newly generated identifier.

### Complexity

For an array of `n` bites, `ensureBiteIds` performs one pass and uses a set for seen identifiers, giving expected `O(n)` behavior. The retry loop is only entered when a generated identifier collides with one already seen.

`matchBiteElement` performs a constant number of field checks and is `O(1)`. Whole-array matching complexity depends on the caller's candidate-search strategy and must additionally enforce one-time consumption of existing elements.

### Runtime Compatibility

The implementation uses plain TypeScript data structures and functions. It does not depend on browser-only APIs, framework state, or server-only APIs, which allows the same identity behavior in browser and Node runtimes.

## Usage Guidance

### Normalize Before Persisting

Call `ensureBiteIds` at the boundary where bite arrays enter a write or reconciliation path. Treat the `changed` flag as a persistence optimization, not as a signal that the input was invalid in every other respect. The function validates only identifier shape and uniqueness.

### Use The Canonical Predicate

Do not duplicate matching logic in individual writers. Use `matchBiteElement` so identifier equality, current URL equality, and original URL equality remain consistent across merge and reconciliation paths.

### Preserve One-To-One Semantics

When matching arrays, maintain a set or equivalent record of existing elements that have already been consumed. A successful predicate result must not make the same existing element available for another incoming element.

### Keep Identity Separate From Presentation

Do not add display labels, transcript text, timestamps, or other mutable metadata to the identity predicate unless the identity contract is deliberately changed. Those fields can change without changing which clip the element represents.

## Edge Cases

| Case | Normalization Behavior | Matching Behavior |
|---|---|---|
| Missing `id` | Generates an identifier. | Can still match through URL fields. |
| Uppercase or non-hex `id` | Replaces the identifier. | The invalid identifier is not treated as a trusted identity. |
| Duplicate `id` in one array | Keeps the first occurrence and replaces later occurrences. | Array-level callers must still consume matches once. |
| Different ids for the same clip | Preserves valid ids during normalization. | May match through `url` or `source_url`. |
| HLS `url` with original storage `source_url` | Leaves valid identity fields unchanged. | An incoming original URL can match `source_url`. |
| Empty or malformed URL | Does not validate or repair the URL. | URL matching follows exact equality; callers own broader input validation. |
| Generated-id collision | Retries until the new id is absent from the current array. | No collision is exposed within the normalized array. |

## Boundaries And Non-Responsibilities

The module does not:

- Validate that a URL is reachable or points to a video.
- Verify that an identifier is globally unique across rows or tables.
- Persist data or communicate with Mux, storage, MongoDB, or an API.
- Decide which metadata wins during a merge.
- Perform whole-array matching by itself.
- Normalize URL casing, query parameters, redirects, or alternate URL formats.

Those concerns belong to the surrounding writer, persistence, ingestion, and reconciliation components.

## Maintenance Notes

`video-bite-id.ts` is the single source of truth for stable per-element identity and the shared matching predicate. Changes to the identifier format or predicate can affect editor writes, redelivered ingests, Mux reconciliation, and stored JSON data simultaneously.

Before changing the public interface or matching rules, review all callers that merge or reconcile `video_bites` and `teasers`. In particular, preserve these compatibility properties unless the data migration plan explicitly addresses them:

- Existing eight-character lowercase hexadecimal identifiers remain valid.
- A different identifier does not automatically prevent URL-based matching.
- `source_url` remains a supported bridge between pre-transformation and post-transformation URLs.
- Array-level callers continue to enforce one-to-one matching.
- No-change normalization continues to preserve the original array reference and report `changed: false`.
