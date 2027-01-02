# Utils Social Platforms

The Utils Social Platforms module provides framework-independent helpers for normalizing platform names, classifying URLs, selecting social links, and constructing share URLs. It is a small TypeScript utility layer in `openframe-frontend-core` and deliberately does not define the platform catalog.

Platform metadata comes from the `channel_platforms` table. The module consumes caller-provided platform rows and preserves unknown platform names so newly configured database rows can flow through without a library release.

## Purpose and Design Principles

The module separates dynamic platform configuration from code-owned interoperability rules:

- **Database-owned vocabulary:** Platform names, display names, base URLs, URL patterns, categories, ordering, and share configuration belong to `channel_platforms`.
- **Code-owned normalization:** External spellings such as `x`, `fb`, and `yt` are mapped to the canonical names used by the table.
- **Code-owned host exceptions:** Alternate domains such as `x.com`, `youtu.be`, and `discord.gg` are additive exceptions for domains that a primary URL pattern may not represent.
- **Pure classification:** URL classification receives platform rows as an argument and performs no database access.
- **React-free contracts:** The types and helpers are suitable for server-only data-access code and scripts without importing React.
- **Exclusive rendered-link actions:** A social icon link must have either an `href` or an `onClick` callback, never neither and never both.

## Architecture Overview

```mermaid
flowchart LR
    Table["channel_platforms table"] --> Loader["Caller loads platform rows"]
    Loader --> Definition["SocialPlatformDefinition"]
    Definition --> Hosts["socialPlatformHosts"]
    Url["Incoming URL"] --> Classifier["classifySocialHost"]
    Hosts --> Classifier
    Classifier --> PlatformName["Canonical platform name"]
    External["External platform spelling"] --> Normalizer["normalizeSocialPlatform"]
    Normalizer --> PlatformName
    ShareRows["Share-enabled table rows"] --> Networks["ShareNetwork list"]
    Networks --> Share["PageShare"]
    Share --> Form["shareFormUrl"]
    Page["Page URL and title"] --> Form
    Links["Rendered social links"] --> Picker["pickSocialLink"]
    PlatformName --> Picker
```

The central boundary is `SocialPlatformDefinition`. It is a narrow read view containing only the platform identity and URL fields needed for host recognition and URL construction. The module does not load or own the complete platform list.

## Core Types

### SocialPlatformDefinition

`SocialPlatformDefinition` represents the subset of a `channel_platforms` row used by this module:

| Field | Type | Meaning |
| --- | --- | --- |
| `name` | `string` | Lowercase canonical platform key. |
| `baseUrl` | `string \| null \| undefined` | Primary platform URL, such as a site root. |
| `urlPattern` | `string \| null \| undefined` | URL pattern from which the primary host can be derived. |

The type intentionally excludes OAuth and media configuration. Those concerns have separate consumers.

### SocialIconLink

`SocialIconLink` describes a rendered social link and is a discriminated union:

- The anchor variant contains `href` and may not contain `onClick`.
- The action variant contains `onClick` and may not contain `href`.
- Both variants contain a `platform` name and may contain a display `label`.
- `visibility` can be `external` or `internal`.

Internal links are only intended for surfaces that explicitly opt in and must be gated by server-side policy.

### ShareNetwork

`ShareNetwork` describes a platform that supports page sharing:

| Field | Meaning |
| --- | --- |
| `platform` | The `channel_platforms.name` key. |
| `name` | The configured display name used by the share control. |
| `urlPattern` | A share URL template containing `{url}` and/or `{title}` placeholders. |

### PageShare

`PageShare` packages the share networks supplied to a page. `networks` is ordered according to the host's configured rows. Its optional `feed` is a link to the host's feed and is modeled as a link rather than an action.

## Platform Name Normalization

`normalizeSocialPlatform` lowercases and trims a supplied name, then resolves known aliases. It returns `null` for `null`, `undefined`, or blank input. Unknown non-blank names pass through unchanged after normalization.

The current alias map is:

| Input spelling | Canonical name |
| --- | --- |
| `x` | `twitter` |
| `mail` | `email` |
| `web` or `url` | `website` |
| `yt` | `youtube` |
| `ig` | `instagram` |
| `fb` | `facebook` |
| `generic` | `website` |

This behavior is intentionally not validation. A newly added database platform remains usable even when it is absent from the alias map.

```typescript
normalizeSocialPlatform('  FB  ') // 'facebook'
normalizeSocialPlatform('new-network') // 'new-network'
normalizeSocialPlatform('   ') // null
```

## Host Matching and URL Classification

### Exact and Subdomain Matching

`hostMatches` compares hostnames case-insensitively after removing a leading `www.`. It returns `true` for an exact host or a subdomain of the supplied domain, but not for a merely similar suffix.

```typescript
hostMatches('www.github.com', 'github.com') // true
hostMatches('status.github.com', 'github.com') // true
hostMatches('notgithub.com', 'github.com') // false
```

### Host Extraction

The internal `hostOf` helper parses a value as a URL. Values without a scheme are treated as HTTPS values for parsing. Invalid or empty values produce `null`. For a platform row, `socialPlatformHosts` uses the host from `urlPattern` when available and otherwise falls back to `baseUrl`.

### Alternate Hosts

`SOCIAL_PLATFORM_ALT_HOSTS` contains the small set of hardcoded alternate domains that platform rows cannot express through their primary URL pattern:

| Platform key | Alternate host |
| --- | --- |
| `twitter` | `x.com` |
| `youtube` | `youtu.be` |
| `discord` | `discord.gg` |
| `telegram` | `telegram.org` |
| `facebook` | `fb.com` |

The map is keyed by platform name. An alternate contributes only when the caller supplied a matching platform row. This prevents an absent database row from making a platform appear to exist.

### Classification Flow

```mermaid
flowchart TD
    Start["Receive URL and platform rows"] --> Parse["Parse URL host"]
    Parse --> Valid{{"URL parses?"}}
    Valid -->|"No"| Null["Return null"]
    Valid -->|"Yes"| Iterate["Inspect each platform row"]
    Iterate --> Hosts["Build primary and alternate hosts"]
    Hosts --> Match{{"Host matches a platform?"}}
    Match -->|"Yes"| Canonical["Return platform.name"]
    Match -->|"No"| More{{"More rows?"}}
    More -->|"Yes"| Iterate
    More -->|"No"| Website["Return website"]
```

`classifySocialHost` has three outcomes:

1. The matching configured platform's `name` when a host matches.
2. `'website'` when the URL is valid but matches no supplied row.
3. `null` when the input is not a parseable URL.

The `'website'` fallback represents the table's catch-all row; the function does not query or verify that row itself.

## Share URL Construction

`shareFormUrl` fills a share pattern in one pass. It replaces `{url}` and `{title}` with URL-encoded values from the page object. A title that happens to contain the text `{url}` is not processed recursively because replacement is performed against the original pattern only.

```typescript
const shareUrl = shareFormUrl(
  'https://share.example.test/?url={url}&title={title}',
  {
    url: 'https://openframe.ai/docs?page=1',
    title: 'OpenFrame documentation',
  },
);
```

The resulting query values are encoded with `encodeURIComponent`, so page URLs, spaces, and punctuation are safe to place in the share form URL. The function does not validate the pattern, add missing parameters, or open a browser window.

## Social Link Selection

`pickSocialLink` finds the first item in any read-only array whose `platform` field normalizes to the requested platform. Its generic constraint accepts mapped profile records and `SocialIconLink` values alike.

```mermaid
flowchart TD
    Input["Links and requested platform"] --> Target["Normalize requested platform"]
    Target --> Usable{{"Target exists and links exist?"}}
    Usable -->|"No"| Missing["Return undefined"]
    Usable -->|"Yes"| Scan["Scan links in array order"]
    Scan --> Normalize["Normalize link.platform"]
    Normalize --> Equal{{"Names equal?"}}
    Equal -->|"Yes"| Found["Return first matching link"]
    Equal -->|"No"| Remaining{{"More links?"}}
    Remaining -->|"Yes"| Scan
    Remaining -->|"No"| Missing
```

The lookup is case-insensitive and alias-aware. It returns `undefined` when the requested platform is blank, the link list is absent, or no item matches. It does not mutate the input list.

## Component Interaction

```mermaid
sequenceDiagram
    participant Source as "Platform source"
    participant Consumer as "Consumer"
    participant Utils as "Utils Social Platforms"
    participant UI as "Share or social UI"
    Source->>Consumer: "Provide channel_platforms rows"
    Consumer->>Utils: "Pass SocialPlatformDefinition values"
    Utils-->>Consumer: "Classified platform or website"
    Consumer->>Utils: "Normalize external platform spelling"
    Utils-->>Consumer: "Canonical name"
    Consumer->>Utils: "Build PageShare and choose links"
    Utils-->>UI: "ShareNetwork, PageShare, or SocialIconLink"
    UI->>Utils: "Fill share form pattern"
    Utils-->>UI: "Encoded share URL"
```

The utility layer is synchronous and side-effect free. Consumers own data loading, authorization, rendering, popup behavior, clipboard behavior, and navigation.

## Dependency Boundaries

```mermaid
flowchart TD
    Database["channel_platforms configuration"] --> Consumer["Data-loading consumer"]
    Consumer --> Module["Utils Social Platforms"]
    Module --> Types["Platform and link contracts"]
    Module --> Normalize["Name normalization"]
    Module --> Classify["Host classification"]
    Module --> ShareUrl["Share URL construction"]
    Module --> Pick["Link selection"]
    Types --> Server["Server-only DALs"]
    Types --> Scripts["Hub scripts"]
    Types --> Components["React UI consumers"]
    Classify --> Components
    ShareUrl --> Components
```

The module has no declared runtime dependency on the platform database, React, a router, a browser window, or a network client. The caller supplies all platform data and decides how results are used.

## Operational Process

A typical consumer follows this process:

1. Load the relevant `channel_platforms` rows through the application data layer.
2. Project the rows into `SocialPlatformDefinition` values when host classification is needed.
3. Normalize external platform labels before comparing them with configured names.
4. Classify incoming URLs by passing the loaded rows to `classifySocialHost`.
5. Build share networks from share-enabled configuration and package them in `PageShare`.
6. Call `shareFormUrl` only when a user selects a share network.
7. Use `pickSocialLink` to retrieve a matching profile or rendered link.
8. Render an anchor for `href` links or execute the `onClick` action for share and copy controls.

## Invariants and Edge Cases

- Blank platform input normalizes to `null`; callers should treat it as absent.
- Unknown non-blank platform names are preserved rather than rejected.
- `hostMatches` strips only a leading `www.` and requires an exact host or a dot-delimited subdomain.
- Invalid URLs classify as `null`, while valid unmatched URLs classify as `'website'`.
- Host classification depends on the rows passed to it; an alternate host cannot activate an absent platform row.
- `urlPattern` takes precedence over `baseUrl` when deriving a primary host.
- `shareFormUrl` encodes replacement values but does not validate or normalize the pattern.
- `pickSocialLink` returns the first matching entry, making input order significant when aliases produce duplicates.
- `SocialIconLink` prevents a dead link and an ambiguous link action at compile time through its union shape.
- `visibility: 'internal'` is a rendering and authorization concern; this module does not enforce access control.

## Testing Guidance

Tests for this module should focus on pure input/output behavior:

- Normalize casing, whitespace, aliases, unknown names, and blank values.
- Match exact hosts, `www` hosts, subdomains, and lookalike domains.
- Extract hosts from URL patterns and base URLs, including invalid values.
- Include and exclude alternate hosts according to the supplied platform rows.
- Classify valid matching URLs, valid unmatched URLs, and invalid inputs.
- Encode both URL and title placeholders in share patterns.
- Verify that `pickSocialLink` is alias-aware and returns the first match.
- Verify the `SocialIconLink` union at compile time for anchor and action variants.

## Integration Notes

The module belongs to the frontend utility surface and is especially useful where React-free imports are required. It complements, rather than replaces, the application code that reads `channel_platforms` and the UI code that owns icon components and interaction behavior.

The most important maintenance rule is to avoid adding a second hardcoded platform vocabulary here. When a platform is added or renamed, update the database configuration and add an alias or alternate host only when it represents an external spelling or domain that configuration cannot express.