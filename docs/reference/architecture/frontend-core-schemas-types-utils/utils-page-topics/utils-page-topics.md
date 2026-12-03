# Utils Page Topics

The Utils Page Topics module defines the canonical topic vocabulary used to associate pages and page sections with contextual content. It gives every host the same rules for producing, validating, matching, and querying topics for FAQs, assistant prompts, and chat quick actions.

The module is a zero-import TypeScript leaf. A server-side reader and browser code can use the same pure functions without maintaining a separate route-to-topic registry.

## Purpose and Scope

The Utils Page Topics module solves four related problems:

- It turns a browser or host pathname into a stable page address.
- It removes a host mount prefix when a hub is embedded below a base path.
- It represents a page section as a page topic plus an anchor.
- It resolves hierarchical tags from the most specific match to broader parent topics.

A topic is path-based. A bare word is not a topic, and there is no second topic namespace for arbitrary labels.

## Architecture Overview

The module contains one local normalization pipeline and a small set of public operations built on top of it. There are no imports, external services, persistence concerns, or framework dependencies.

```mermaid
flowchart TD
    Input["Pathname, section, or tag"] --> Normalize["normalizePath"]
    Normalize --> Address["pageAddressFor"]
    Normalize --> Topic["pageTopicFor"]
    Topic --> Section["sectionTopicFor"]
    Topic --> Validate["normalizeTopic"]
    Validate --> Split["splitTopic"]
    Split --> Match["topicMatchesPath"]
    Match --> Candidates["topicCandidates"]
    Match --> Deepest["deepestTopic"]
```

### Runtime Boundary

The module is consumed by page surfaces that need contextual content. A host supplies its current pathname and, when applicable, the path at which the hub is mounted. Content records can then be tagged with page topics and selected using the same matching rules.

```mermaid
flowchart LR
    Browser["Browser or server request"] --> Page["Page pathname"]
    Page --> TopicResolver["Utils Page Topics"]
    TopicResolver --> Query["Topic candidates"]
    Query --> Content["FAQs, assistant cards, or quick actions"]
    Content --> Surface["Rendered page surface"]
```

## Canonical Path Model

### Page Addresses

`pageAddressFor(pathname)` returns the normalized address that preserves the host mount. Normalization performs the following operations:

1. Discards the query string and hash fragment.
2. Splits the remaining value into path segments.
3. Decodes each segment with `decodeURIComponent`.
4. Preserves a malformed escape sequence instead of throwing.
5. Lowercases each decoded segment.
6. Removes empty segments, including trailing slashes.
7. Returns `/` when no path segments remain.

Examples:

| Input | Page address |
| --- | --- |
| `/Help-Center/FAQs/?x=1` | `/help-center/faqs` |
| `/Blog/My-%50ost/#comments` | `/blog/my-post` |
| `/` | `/` |
| `///` | `/` |
| `/bad/%E0` | `/bad/%e0` |

The malformed escape example remains addressable because decoding is attempted per segment and failures fall back to the original segment before lowercasing.

### Host Mounts and Page Topics

`pageTopicFor(pathname, options)` produces the topic used to query content. Unlike a page address, a page topic omits the normalized `basePath` when the page is mounted below a host prefix.

```mermaid
flowchart TD
    Request["/help-center/roadmap"] --> NormalizeRequest["Normalize pathname"]
    NormalizeRequest --> Base["Normalize basePath /help-center"]
    Base --> Compare{{"Path is the mount or below it?"}}
    Compare -->|"Below mount"| Strip["Remove /help-center"]
    Compare -->|"At mount"| Home["Use /"]
    Compare -->|"Outside mount"| Keep["Keep normalized path"]
    Strip --> Result["/roadmap"]
    Home --> Result
    Keep --> Result
```

The cases are:

- With no `basePath`, the topic is the normalized pathname.
- At the mount itself, the topic is `/`.
- Below the mount, the mount prefix is removed at a segment boundary.
- Outside the mount, the normalized path is retained unchanged.
- A base path of `/` does not remove anything.

The boundary check prevents `/help-center-extra` from being treated as a child of `/help-center`.

## Sections and Topic Syntax

A section topic combines a page topic and an anchor with `#`:

```text
/page-path#section-anchor
```

`sectionTopicFor(pathname, section, options)` trims and lowercases the supplied section, then appends it to the result of `pageTopicFor`. For example, a mounted page can produce `/roadmap#milestones` even though its page address is `/help-center/roadmap`.

`normalizeTopic(value)` is the validating entry point for externally supplied topic values:

- Non-string values return `null`.
- Values that do not start with `/` return `null`.
- Page-only topics are normalized through `pageTopicFor`.
- Section anchors are lowercased and must begin with a lowercase letter or digit.
- Anchors may contain letters, digits, hyphens, and underscores, with a maximum length of 64 characters.
- Invalid anchors return `null`.

`SECTION_ANCHOR` validates the anchor after lowercasing. Therefore, uppercase input such as `#AI-Token-Rates` is accepted and canonicalized to `#ai-token-rates`.

`splitTopic(topic)` is deliberately structural rather than validating: it splits at the first `#`, returning the page portion and either the complete remaining anchor or `null` when no hash exists.

## Matching Semantics

### Page Coverage

A page tag without an anchor covers:

- The exact page represented by the tag.
- Descendant pages whose paths begin with the tag followed by `/`.
- All sections of those pages.

The root tag `/` covers only the home page. It does not cover every page. This special case prevents the root topic from becoming an implicit global fallback.

A section tag, such as `/pricing#ai-token-rates`, covers only that exact page and section. It does not cover the page generally, sibling sections, or descendant pages.

```mermaid
flowchart TD
    Tag["Tag /blog"] --> Exact["/blog"]
    Tag --> Child["/blog/my-post"]
    Tag --> Section["/blog/my-post#comments"]
    SectionTag["Tag /pricing#ai-token-rates"] --> ExactSection["/pricing#ai-token-rates"]
    SectionTag --> NoPage["Not /pricing"]
    SectionTag --> NoSibling["Not /pricing#billing"]
```

### `isPagePathTopic`

`isPagePathTopic(tag)` performs a lightweight namespace check: it returns `true` when the value starts with `/`. It does not normalize or fully validate the value. Callers handling external data should use `normalizeTopic` before matching.

### `topicMatchesPath`

`topicMatchesPath(tag, place)` returns `false` when either value does not pass the path-prefix check. It then compares the structural page and section portions:

- A section tag matches only when both page and section are identical.
- A page tag uses exact-or-descendant page coverage and matches every section under a covered page.
- A bare word is not considered a topic and matches nothing, including itself.

The function does not normalize its arguments. This is intentional: hosts should normalize an address or topic before querying. It also means callers should not expect case, trailing slash, query, or hash cleanup from this predicate.

## Candidate Resolution

`topicCandidates(place)` returns the tags that can be written for a place, ordered from most specific to least specific. It returns an empty array for a value that does not begin with `/`.

For a page:

```text
Place:      /blog/my-post
Candidates: /blog/my-post, /blog, /
```

For a section:

```text
Place:      /pricing#ai-token-rates
Candidates: /pricing#ai-token-rates, /pricing, /
```

The first element for a section is the exact section topic. The remaining candidates are page topics, so a page-level tag can provide fallback content for that section. The root page is represented as `/` and is included only when the ancestry reaches the home page.

```mermaid
sequenceDiagram
    participant Page as Page surface
    participant Resolver as Utils Page Topics
    participant Store as Content store
    Page->>Resolver: topicCandidates("/blog/my-post")
    Resolver-->>Page: ["/blog/my-post", "/blog", "/"]
    Page->>Store: Find records for candidates
    Store-->>Page: Most specific available content
```

`deepestTopic(tags, path)` provides the inverse operation for an existing tag collection. It scans the iterable, keeps tags that match the page or section, and returns the longest matching tag. A more specific page path is longer than its parent, and an exact section tag is longer than its page tag in the normal topic format.

If no tag matches, the function returns `null`. If multiple matching tags have equal length, the first matching tag encountered wins because replacement occurs only when a candidate is strictly longer.

## Public API Reference

### `PageTopicOptions`

```typescript
interface PageTopicOptions {
  basePath?: string;
}
```

`basePath` identifies where a host mounts the hub's pages. It is normalized before comparison, so casing, query strings, hashes, and trailing slashes do not affect the mount boundary.

### `pageAddressFor`

```typescript
function pageAddressFor(pathname: string): string;
```

Returns the normalized pathname while preserving the host mount.

### `pageTopicFor`

```typescript
function pageTopicFor(
  pathname: string,
  options: PageTopicOptions = {},
): string;
```

Returns the normalized page topic, stripping the configured mount prefix when appropriate.

### `sectionTopicFor`

```typescript
function sectionTopicFor(
  pathname: string,
  section: string,
  options: PageTopicOptions = {},
): string;
```

Returns a page topic followed by a trimmed, lowercased section anchor. This constructor does not enforce the 64-character anchor expression; use `normalizeTopic` when validating untrusted or persisted topic values.

### `splitTopic`

```typescript
function splitTopic(topic: string): {
  page: string;
  section: string | null;
};
```

Splits a topic at its first hash without normalizing or validating either side.

### `normalizeTopic`

```typescript
function normalizeTopic(value: unknown): string | null;
```

Validates and canonicalizes a topic value. It is the appropriate boundary function for data received from APIs, content stores, or user-controlled configuration.

### `isPagePathTopic`

```typescript
function isPagePathTopic(tag: string): boolean;
```

Checks only whether a value begins with `/`. It is useful for fast classification, not full validation.

### `topicMatchesPath`

```typescript
function topicMatchesPath(tag: string, place: string): boolean;
```

Determines whether a tag covers a page or page section. Inputs are compared as supplied.

### `topicCandidates`

```typescript
function topicCandidates(place: string): string[];
```

Builds the exact-section, page, and ancestor-page candidates in descending specificity.

### `deepestTopic`

```typescript
function deepestTopic(
  tags: Iterable<string>,
  path: string,
): string | null;
```

Selects the longest tag that covers a page or section.

## Typical Integration Flow

A host should normalize the current address at its boundary, compute the topic used for contextual queries, and apply the same topic vocabulary to all page-specific content surfaces.

```mermaid
flowchart TD
    Current["Current pathname"] --> Address["pageAddressFor"]
    Current --> Topic["pageTopicFor with basePath"]
    Topic --> Section["sectionTopicFor when an anchor is active"]
    Section --> Validate["normalizeTopic for external values"]
    Topic --> Candidates["topicCandidates"]
    Candidates --> Lookup["Query tagged content"]
    Lookup --> Select["Prefer deepest available tag"]
    Select --> Faq["FAQ block"]
    Select --> Assistant["Ask the assistant card"]
    Select --> QuickActions["Chat quick actions"]
```

For record pages under a list page, tag content with the list page topic when shared content is intended. Add a deeper tag only when the record needs its own content. For a section, use an anchored tag for section-specific content while retaining the page tag as a fallback.

## Design Invariants

The following invariants are central to compatible use of the module:

- Page comparisons use one canonical path form: leading slash, decoded segments, lowercase segments, and no trailing slash.
- Query strings and hash fragments do not affect page addresses or page topics.
- Host mounts are removed only at a path-segment boundary.
- `/` is the home-page topic, not a universal wildcard.
- Page tags inherit down the page hierarchy and into sections.
- Anchored tags match one exact page section.
- The deepest matching tag is preferred.
- Malformed percent escapes do not make normalization throw.
- Topic matching functions do not silently normalize their arguments.
- The module has no route map, state, network access, or framework lifecycle.

## Operational Considerations

### Input Validation

Use `normalizeTopic` for persisted or externally supplied values. `isPagePathTopic` accepts strings such as `/anything`, including values that contain an invalid anchor. `sectionTopicFor` is a constructor for trusted section names rather than a complete validator.

### Mounted Hubs

Use `pageAddressFor` when displaying or logging the host-visible page address. Use `pageTopicFor` when querying content that was authored for the hub's route space. This distinction is important when the same hub is mounted at different host prefixes.

### Matching and Normalization Order

Normalize before calling `topicMatchesPath`, `topicCandidates`, or `deepestTopic` when values did not originate from the module's constructors. These functions intentionally keep their matching logic small and deterministic rather than applying implicit cleanup at every call site.

## Source Location

The implementation is in `openframe-frontend-core/src/utils/page-topics.ts` in the OpenFrame OSS Library repository. The module exposes the `PageTopicOptions` type and the page-topic functions described above from that source file.
