# Utils Social Platforms

The Utils Social Platforms module provides framework-independent TypeScript primitives for handling social-platform names, URL host classification, and platform-specific link selection. It sits in the frontend utility layer and is intentionally JSX-free so server-only data-access code, hub scripts, and browser-facing components can share the same behavior without importing React.

The module does **not** define the platform catalog. Platform rows are loaded from the `channel_platforms` table, which remains the source of truth for platform names, display metadata, URL configuration, categories, and ordering. This module supplies the normalization and classification rules that the table cannot represent, such as external aliases and alternate hosts.

Source: [social-platforms.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/social-platforms.ts)

## Module Role

Utils Social Platforms addresses four related concerns:

- Representing the presentation-relevant portion of a database platform row.
- Normalizing external spellings such as `x`, `fb`, and `yt` to canonical platform names.
- Classifying URLs against platform rows supplied by the caller.
- Selecting a link for a requested platform using case-insensitive, alias-aware matching.

The module deliberately avoids a hardcoded union of platform names. A database administrator can add a row to `channel_platforms` without requiring a frontend release or a TypeScript vocabulary change.

## Architecture Overview

The module is a pure utility boundary between platform configuration, external profile data, and rendered social-link consumers.

```mermaid
flowchart LR
    Table["channel_platforms rows"] -->|"loaded by caller"| Definition["SocialPlatformDefinition"]
    Definition --> Hosts["socialPlatformHosts"]
    Url["External URL"] --> Classifier["classifySocialHost"]
    Hosts --> Classifier
    Classifier --> PlatformName["Canonical platform name"]
    Alias["External platform spelling"] --> Normalize["normalizeSocialPlatform"]
    Normalize --> PlatformName
    Links["Profile or rendered links"] --> Picker["pickSocialLink"]
    Normalize --> Picker
    Picker --> Selected["Selected link"]
```

### Source Of Truth Boundary

The `channel_platforms` table owns the platform vocabulary and presentation configuration. The module accepts that vocabulary through function parameters instead of importing a repository, database client, or singleton list.

The `SocialPlatformDefinition` interface exposes only the fields required for URL identification:

| Field | Type | Purpose |
| --- | --- | --- |
| `name` | `string` | Canonical, lowercase platform key from `channel_platforms.name`. |
| `baseUrl` | `string \| null \| undefined` | Primary platform URL when no URL pattern is available. |
| `urlPattern` | `string \| null \| undefined` | URL template whose host identifies the platform. |

Display names, icons, categories, ordering, OAuth settings, and media configuration are intentionally outside this interface.

## Core Types And Constants

### `SocialPlatformDefinition`

`SocialPlatformDefinition` is a narrow read model. It lets callers pass database-backed platform configuration into URL classification without coupling this module to persistence details.

`urlPattern` takes precedence over `baseUrl` when extracting a primary host. This supports patterns such as `https://twitter.com/{username}` while still allowing a base URL fallback.

### `SOCIAL_PLATFORM_ALIASES`

`SOCIAL_PLATFORM_ALIASES` maps external spellings to canonical database names:

| Alias | Canonical name |
| --- | --- |
| `x` | `twitter` |
| `mail` | `email` |
| `web` and `url` | `website` |
| `yt` | `youtube` |
| `ig` | `instagram` |
| `fb` | `facebook` |
| `generic` | `website` |

The map is additive normalization knowledge, not a list of supported platforms. An unknown value is preserved rather than rejected.

### `SOCIAL_PLATFORM_ALT_HOSTS`

`SOCIAL_PLATFORM_ALT_HOSTS` contains hostnames that are valid for a platform but cannot be represented reliably by its primary `baseUrl` or `urlPattern`:

- `twitter`: `x.com`
- `youtube`: `youtu.be`
- `discord`: `discord.gg`
- `telegram`: `telegram.org`
- `facebook`: `fb.com`

Alternate hosts are keyed by the database platform name. If a platform row is absent from the caller-provided list, its alternate hosts do not classify any URL.

### `SocialIconLink`

`SocialIconLink` describes a rendered social link and uses a discriminated union to require exactly one interaction mode:

- An anchor link with `href`.
- An action link with `onClick`, such as a share popup or copy-to-clipboard operation.

The optional `visibility` field is either `external` or `internal`. Internal links must only be rendered by surfaces that explicitly opt in and must be gated server-side. The type does not itself enforce that authorization policy.

## Function Reference

### `normalizeSocialPlatform`

```typescript
normalizeSocialPlatform(
  platform: string | null | undefined,
): string | null
```

Behavior:

1. Returns `null` for `null`, `undefined`, an empty string, or whitespace-only input.
2. Converts nonblank input to lowercase.
3. Trims surrounding whitespace.
4. Resolves a known alias through `SOCIAL_PLATFORM_ALIASES`.
5. Returns an unknown normalized name unchanged.

Examples:

```typescript
normalizeSocialPlatform(' X ');       // 'twitter'
normalizeSocialPlatform('FB');        // 'facebook'
normalizeSocialPlatform('LinkedIn');  // 'linkedin'
normalizeSocialPlatform('   ');        // null
```

Because unknown names pass through, callers that require a valid configured platform must still validate the result against their loaded `channel_platforms` rows.

### `hostMatches`

```typescript
hostMatches(
  hostname: string | null | undefined,
  domain: string,
): boolean
```

`hostMatches` performs a case-insensitive exact-or-subdomain comparison. It removes a leading `www.` from both values, then accepts either the exact bare domain or a hostname ending in `.` followed by that domain.

```typescript
hostMatches('www.github.com', 'github.com'); // true
hostMatches('docs.github.com', 'github.com'); // true
hostMatches('notgithub.com', 'github.com');   // false
```

The boundary-aware suffix check prevents a lookalike host such as `notgithub.com` from matching `github.com`.

### `socialPlatformHosts`

```typescript
socialPlatformHosts(
  platform: SocialPlatformDefinition,
): string[]
```

This function returns the primary host followed by configured alternate hosts. The primary host is extracted from `urlPattern`, or from `baseUrl` if the pattern does not provide a usable URL. Invalid or absent URL values contribute no primary host.

The function does not deduplicate hosts. In normal configuration the primary host and alternate host entries are distinct, and consumers use the result for matching rather than identity comparison.

### `classifySocialHost`

```typescript
classifySocialHost(
  url: string | null | undefined,
  platforms: readonly SocialPlatformDefinition[],
): string | null
```

Classification flow:

- If `url` cannot be parsed as a URL, return `null`.
- For each supplied platform, compare the URL hostname with its primary and alternate hosts.
- On the first match, return that platform's `name`.
- If the URL is valid but matches no supplied row, return `website`.

```mermaid
flowchart TD
    Input["URL and loaded platform rows"] --> Parse{{"URL parses?"}}
    Parse -->|"No"| Null["Return null"]
    Parse -->|"Yes"| Rows["Inspect each platform row"]
    Rows --> Match{{"Primary or alternate host matches?"}}
    Match -->|"Yes"| Name["Return platform.name"]
    Match -->|"No"| More{{"More rows?"}}
    More -->|"Yes"| Rows
    More -->|"No"| Website["Return website"]
```

The fallback `website` is a deliberate catch-all for valid URLs. It is not proof that a `website` row was included in the supplied array; it reflects the module's classification contract and the table's intended catch-all semantics.

Example:

```typescript
const platforms = [
  {
    name: 'youtube',
    baseUrl: 'https://youtube.com/',
    urlPattern: 'https://youtube.com/{username}',
  },
  {
    name: 'discord',
    baseUrl: 'https://discord.com/',
    urlPattern: null,
  },
] as const;

classifySocialHost('https://youtu.be/example', platforms); // 'youtube'
classifySocialHost('https://discord.gg/example', platforms); // 'discord'
classifySocialHost('https://example.org/profile', platforms); // 'website'
classifySocialHost('not a URL', platforms); // null
```

### `pickSocialLink`

```typescript
pickSocialLink<T extends { platform: string }>(
  links: readonly T[] | null | undefined,
  platform: string,
): T | undefined
```

`pickSocialLink` searches any link-like shape containing a `platform` field. It normalizes both the requested platform and each candidate, so aliases and case differences work consistently with the rest of the module.

It returns the first matching entry, or `undefined` when the input list is absent, the requested platform is blank, or no candidate matches.

```typescript
const links = [
  { platform: 'x', href: 'https://x.com/example' },
  { platform: 'linkedin', href: 'https://linkedin.com/in/example' },
] as const;

pickSocialLink(links, 'twitter'); // first entry
pickSocialLink(links, ' LINKEDIN '); // second entry
pickSocialLink(null, 'twitter'); // undefined
```

## Data And Control Flow

The typical runtime path begins with a caller loading platform rows, then uses those rows to classify external URLs. Link selection is independent of URL parsing and can operate on mapped profile records or already-rendered link records.

```mermaid
sequenceDiagram
    participant Caller
    participant Config as channel_platforms
    participant Utils as Utils Social Platforms
    participant Consumer
    Caller->>Config: Load platform rows
    Config-->>Caller: Return name and URL configuration
    Caller->>Utils: classifySocialHost(url, rows)
    Utils->>Utils: Extract hostname
    Utils->>Utils: Check primary and alternate hosts
    Utils-->>Caller: Return platform name or website
    Caller->>Utils: pickSocialLink(links, platform)
    Utils->>Utils: Normalize requested and candidate names
    Utils-->>Consumer: Return first matching link
```

## Integration Guidance

### Loading Platform Rows

Callers should load `channel_platforms` through the existing data-access layer and pass the relevant rows into `classifySocialHost`. Do not recreate the table's platform list in this module or in a consumer.

A consumer may map a larger database record to the narrow interface:

```typescript
const definition: SocialPlatformDefinition = {
  name: row.name,
  baseUrl: row.base_url,
  urlPattern: row.url_pattern,
};
```

This keeps persistence naming and unrelated columns outside the utility boundary.

### Rendering Icons

Icon component lookup is intentionally separate from this module. The database's `icon_name` is resolved by the social icon row component. `SocialPlatformDefinition` should not be expanded with React components or JSX because server-only code and scripts also consume the normalization and classification functions.

### Handling Internal Links

Treat `visibility: 'internal'` as a policy signal, not as authorization. A server-side caller must decide whether the current surface and user may expose the link before passing it to a renderer.

### Handling Unknown Platforms

Unknown names are preserved by normalization. This allows newly added database rows and external data to flow through without being rejected by a stale compile-time union. When a consumer needs a configured platform, it should compare the normalized name with the names in its loaded rows.

## Invariants And Edge Cases

- Platform names are normalized for comparison but are returned from classification exactly as supplied by the matching row.
- A leading `www.` is ignored for host comparisons.
- Subdomains match their parent domain, while lookalike suffixes do not.
- `urlPattern` is preferred over `baseUrl` for primary-host extraction.
- Invalid URL strings return `null`; valid but unrecognized URLs return `website`.
- Alternate hosts only matter when their platform row is included in the caller's input.
- `pickSocialLink` returns the first match and does not merge or rank duplicate links.
- `SocialIconLink` prevents a link from having both `href` and `onClick`, or neither, at the type level.
- The module has no network calls, persistence access, React dependency, or mutable platform registry.

## Dependency And Packaging Context

Utils Social Platforms is part of the frontend-core TypeScript utilities published through the `@flamingo-stack/openframe-frontend-core` package. Its direct runtime behavior depends only on standard URL parsing and the caller-supplied platform definitions. It does not require a backend service or a configured external provider.

```mermaid
flowchart LR
    FrontendCore["openframe-frontend-core"] --> Social["Utils Social Platforms"]
    Social --> Rows["Caller-supplied channel_platforms rows"]
    Social --> Profiles["Profile and rendered link records"]
    Social --> Consumers["Server utilities, scripts, and UI components"]
```

## Testing Considerations

Tests for this module should cover behavior rather than a fixed platform catalog:

- Blank, mixed-case, whitespace-padded, aliased, and unknown platform names.
- Exact domains, `www.` domains, subdomains, and lookalike domains.
- Primary hosts extracted from URL patterns and base URLs.
- Invalid URLs, valid unrecognized URLs, and alternate hosts.
- Absent link arrays and duplicate matching links.
- Type-level exclusivity of `SocialIconLink` interaction fields.
- A newly supplied platform row being classifiable without changing this module's source.

The most important regression guard is ensuring that classification remains driven by the caller-provided rows. Adding a new database platform must not require adding a corresponding hardcoded union or primary-host map entry.
