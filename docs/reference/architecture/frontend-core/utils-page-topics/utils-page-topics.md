# Utils Page Topics

The Utils Page Topics module defines the canonical addressing model used to associate a page, or a section within a page, with page-specific content. It provides one shared set of pure TypeScript functions for browser and server code, avoiding separate route-to-topic maps.

The module is a leaf utility in the `frontend-core` package. Its only core component is the `PageTopicOptions` interface; the surrounding implementation also exposes the normalization, matching, candidate-generation, and selection functions that make page topics useful to FAQ blocks, assistant prompts, and chat quick actions.

## Purpose And Scope

Utils Page Topics answers four related questions:

- What is the normalized address of the current page?
- What topic should a mounted page ask for?
- Does a stored tag apply to a page or section?
- Which tags should a host query, ordered from most specific to least specific?

The model treats a topic as a page path, optionally followed by one section anchor:

- Page topic: `/pricing`
- Section topic: `/pricing#ai-token-rates`
- Home topic: `/`

A bare word is not a topic. A topic always starts with `/`.

## Role In The Frontend Core Package

The utility sits between page routing and content or interaction surfaces. Pages provide their current pathname and, when necessary, the host mount. Content records and quick actions store page-path tags rather than relying on a central route map.

```mermaid
flowchart LR
    PageRuntime["Page Runtime"] --> TopicUtility["Utils Page Topics"]
    TopicUtility --> PageStamp["Page Address Stamp"]
    TopicUtility --> TopicQuery["Normalized Topic Query"]
    TopicQuery --> FAQ["FAQ Content"]
    TopicQuery --> Assistant["Assistant Card"]
    TopicQuery --> QuickActions["Chat Quick Actions"]
    ContentTags["Stored Page Tags"] --> TopicMatch["Topic Matching"]
    TopicUtility --> TopicMatch
    TopicMatch --> FAQ
    TopicMatch --> Assistant
    TopicMatch --> QuickActions
```

The module has no imports, no I/O, and no framework dependency. This makes the same rules available during server rendering and in the browser.

## Core API

### `PageTopicOptions`

`PageTopicOptions` configures a host mount:

- `basePath`: optional normalized path under which the hub's pages are mounted, such as `/help-center`.

When a base path is present, a pathname inside that mount is converted to the corresponding hub topic. A pathname outside the mount remains unchanged.

### `pageAddressFor`

`pageAddressFor(pathname)` returns the normalized page address while preserving the host mount. It is appropriate when a page needs to display or stamp the address that the browser is using.

Normalization performs these operations:

1. Removes the query string and hash fragment.
2. Splits the path into segments.
3. Decodes each segment.
4. Lowercases each segment.
5. Removes empty segments, including trailing slashes.
6. Returns `/` when no path segments remain.

Malformed percent escapes are retained in the affected segment instead of throwing.

### `pageTopicFor`

`pageTopicFor(pathname, options)` returns the topic used to query page-specific content.

With no `basePath`, it is equivalent to the normalized page address. With a mount, it removes the mount only when the pathname is the mount itself or lies below it:

| Input | Options | Result |
| --- | --- | --- |
| `/Blog/My-Post/?x=1` | none | `/blog/my-post` |
| `/help-center/roadmap` | `{ basePath: '/help-center' }` | `/roadmap` |
| `/help-center` | `{ basePath: '/help-center' }` | `/` |
| `/devices` | `{ basePath: '/help-center' }` | `/devices` |

The mount comparison is itself normalized, so casing, encoded segments, query strings, and trailing slashes do not change the result.

### `sectionTopicFor`

`sectionTopicFor(pathname, section, options)` combines the page topic and a section anchor with `#`:

```typescript
sectionTopicFor('/pricing', ' AI-Token-Rates ')
// '/pricing#ai-token-rates'
```

The function trims and lowercases the section string. It does not validate the resulting anchor against the stricter topic validation expression; callers that accept untrusted or persisted values should use `normalizeTopic` when validating a complete topic.

### `splitTopic`

`splitTopic(topic)` divides the first `#` into a page and an optional section:

```typescript
splitTopic('/pricing')
// { page: '/pricing', section: null }

splitTopic('/pricing#ai-token-rates')
// { page: '/pricing', section: 'ai-token-rates' }
```

This function is structural rather than validating. It can therefore return values that are not valid topics if the input is malformed.

### `normalizeTopic`

`normalizeTopic(value)` validates and canonicalizes an unknown value. It returns a normalized topic or `null`.

Validation rules include:

- The value must be a string.
- Whitespace around the value is removed.
- The value must start with `/`.
- A page portion is normalized through `pageTopicFor`.
- A section anchor must begin with a lowercase letter or digit after lowercasing.
- An anchor may contain lowercase letters, digits, hyphens, and underscores.
- An anchor is limited to 64 characters.

Examples:

| Input | Result |
| --- | --- |
| `'/Pricing/'` | `'/pricing'` |
| `'/pricing#AI_Token_Rates'` | `'/pricing#ai_token_rates'` |
| `'pricing'` | `null` |
| `'/pricing#'` | `null` |
| `'/pricing#ai token rates'` | `null` |
| `'/pricing#%E0'` | `null` |

`normalizeTopic` accepts an optional mount only indirectly through its use of `pageTopicFor` with default options; callers that need mounted-page conversion should first derive the topic with `pageTopicFor` or use the topic-specific result before validation.

### `isPagePathTopic`

`isPagePathTopic(tag)` performs a deliberately small predicate: it returns `true` when the string begins with `/`. It does not normalize or validate the remainder. Use `normalizeTopic` for canonical validation and use `topicMatchesPath` for semantic matching.

### `topicMatchesPath`

`topicMatchesPath(tag, place)` determines whether a tag applies to a page or section.

For page-only tags:

- The tag applies to the tagged page.
- The tag applies to descendants of the tagged page.
- `/` applies only to `/`, not to every page.

For section tags:

- The tag applies only when both page portions and section portions are identical.
- A section tag does not cover descendant pages.
- A page-only tag still covers the page's sections and descendant sections.

Invalid values, including bare words, match nothing.

### `topicCandidates`

`topicCandidates(place)` returns possible tags in deepest-first order. A page contributes its own path and each parent path. A section contributes the section topic first, followed by the page hierarchy.

Examples:

```typescript
topicCandidates('/blog/my-post')
// ['/blog/my-post', '/blog', '/']

topicCandidates('/pricing#ai-token-rates')
// ['/pricing#ai-token-rates', '/pricing', '/']

topicCandidates('blog')
// []
```

The function checks only that the place starts with `/`; hosts should normalize a user or browser pathname before calling it.

### `deepestTopic`

`deepestTopic(tags, path)` selects the longest matching tag, or returns `null` when no tag applies. Because page hierarchy makes more-specific paths longer, this implements the fallback rule in which a record page inherits its list page's topic until a more specific tag is available.

The function accepts any iterable, including arrays, sets, and generators. It does not normalize tags before matching, so persisted tags should be normalized at ingestion or before selection.

## Addressing And Matching Model

The topic model has two dimensions: page hierarchy and optional section identity.

```mermaid
flowchart TD
    Input["Pathname Or Topic"] --> Normalize["Normalize Path Or Topic"]
    Normalize --> Page["Page Topic"]
    Normalize --> SectionCheck{"Section Anchor Present?"}
    SectionCheck -->|"No"| Page
    SectionCheck -->|"Yes"| Section["Section Topic"]
    Page --> Candidate["Generate Parent Candidates"]
    Section --> Candidate
    Candidate --> Select["Select Deepest Matching Tag"]
    Select --> Surface["FAQ, Assistant, Or Quick Actions"]
```

For a page such as `/blog/my-post`, the hierarchy is:

```text
/blog/my-post
/blog
/
```

The root topic is intentionally special. It covers only the home page, preventing a home-page record from becoming a global fallback for every route. A non-root page tag covers the page itself and paths below it using a slash-delimited boundary, so `/blog` does not incorrectly match `/blogger`.

## Request And Content Flow

A typical host computes a topic from the current route, searches records tagged with candidate topics, and chooses the most specific match.

```mermaid
sequenceDiagram
    participant Browser as Browser Page
    participant Topics as Utils Page Topics
    participant Host as Content Host
    participant Records as Tagged Records
    Browser->>Topics: pageTopicFor(pathname, options)
    Topics-->>Browser: normalized page topic
    Browser->>Topics: topicCandidates(topic)
    Topics-->>Browser: deepest-first candidates
    Browser->>Host: query topic candidates
    Host->>Records: inspect page and section tags
    Records-->>Host: matching records
    Host->>Topics: deepestTopic(tags, path)
    Topics-->>Host: selected topic or null
    Host-->>Browser: FAQ, assistant card, or quick actions
```

The library does not perform the query itself. It supplies deterministic values and matching behavior for the host that owns the content store.

## Section Behavior

Sections are not a second routing system. They are page topics with an anchor suffix.

For `/pricing#ai-token-rates`:

1. The section asks with the section topic.
2. A tag written as `/pricing#ai-token-rates` applies only to that exact section.
3. A tag written as `/pricing` applies to the page and its sections.
4. A tag written as `/` applies only when the page itself is `/`.
5. A tag for another section, such as `/pricing#billing`, does not match.

This allows section-specific content to override page-wide content while preserving the page-level fallback.

## Normalization Details

### Path Normalization

`normalizePath` is an internal helper used by the public address and page-topic functions. It strips everything after the first `?` or `#` before processing segments. Each segment is decoded independently. If decoding fails, the original segment is retained so address resolution remains non-throwing.

Because normalization lowercases decoded segments, encoded characters are decoded before case folding. Empty segments are discarded, which makes repeated slashes equivalent for topic comparison.

### Anchor Normalization

`sectionTopicFor` lowercases a trimmed anchor but does not remove a leading `#`. Callers should pass the anchor name rather than a hash-prefixed fragment. `normalizeTopic` validates complete topic values and limits section anchors to the pattern represented by `SECTION_ANCHOR`.

### Mounted Pages

A mount is removed only at a path boundary. With `basePath: '/help-center'`, `/help-center/roadmap` maps to `/roadmap`, while `/help-center-plus/roadmap` remains `/help-center-plus/roadmap`. The mount itself maps to `/`.

## Usage Guidance

### Choosing The Right Function

| Need | Function |
| --- | --- |
| Display or stamp the normalized browser address | `pageAddressFor` |
| Ask for content belonging to a mounted hub page | `pageTopicFor` |
| Address a page section | `sectionTopicFor` |
| Parse a topic into page and section | `splitTopic` |
| Validate unknown persisted or external input | `normalizeTopic` |
| Check the basic page-path shape | `isPagePathTopic` |
| Test whether one tag applies to a place | `topicMatchesPath` |
| Produce fallback tags from most specific to broadest | `topicCandidates` |
| Select the most specific matching tag | `deepestTopic` |

### Recommended Integration Pattern

```typescript
const topic = pageTopicFor(window.location.pathname, {
  basePath: '/help-center',
});

const sectionTopic = sectionTopicFor(
  window.location.pathname,
  'ai-token-rates',
  { basePath: '/help-center' },
);

const candidates = topicCandidates(sectionTopic);
```

Hosts should normalize route-derived values before generating candidates, validate values at content boundaries, and preserve canonical lowercase topics when writing new records.

## Edge Cases And Contracts

- Query strings and fragments in a pathname do not participate in page identity.
- A trailing slash does not create a separate page topic.
- Percent-decoded segments are compared by their decoded lowercase values.
- Malformed path escapes do not throw during address normalization.
- A malformed topic anchor is rejected by `normalizeTopic`.
- A bare string such as `blog` is not a topic and produces no candidates.
- Matching is path-boundary-aware; `/blog` covers `/blog/post` but not `/blogger`.
- Root is exact-only and is not a universal fallback.
- Section tags are exact to both page and anchor.
- `deepestTopic` uses tag string length as its specificity measure. Equal-length matching tags retain the first selected tag encountered by the iterable.
- The public helpers do not access storage, routing state, network services, or browser globals.

## Maintenance Considerations

Utils Page Topics is a compatibility boundary for content tags. Changes to normalization, mount stripping, anchor validation, or matching semantics can change which FAQs, assistant prompts, and quick actions appear on existing pages.

When changing this module, preserve these invariants unless a coordinated content migration is planned:

1. Equivalent URL spellings resolve to the same page topic.
2. A host mount is stripped only within its path boundary.
3. Page tags provide hierarchical fallback.
4. Section tags remain exact-match overrides.
5. The home topic remains home-only.
6. Server and browser callers receive the same deterministic results.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. Its package version in the repository ecosystem is `0.0.108`; downstream consumers may pin a different preview or release version, so topic behavior should be treated as a public compatibility surface.
