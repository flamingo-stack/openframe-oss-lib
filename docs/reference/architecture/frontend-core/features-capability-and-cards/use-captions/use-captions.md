# Use Captions

The Use Captions module is the frontend hook that centralizes caption URL configuration for video and media features in OpenFrame. It binds the ambient chat runtime's caption endpoint configuration to a small, memoized API, so caption consumers do not need to read runtime endpoint values or reconstruct caption routes themselves.

The module is part of the `@flamingo-stack/openframe-frontend-core` package and is implemented in [`use-captions.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/use-captions.ts). Its pure URL derivation functions are implemented in [`captions-url.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/captions-url.ts).

## Purpose

Use Captions provides one runtime-aware boundary for caption URL generation. It has three responsibilities:

- Read the current `ChatRuntime` endpoint configuration through `useChatRuntime`.
- Expose helpers for entity rows, entity identities, and rebasing already-derived URLs.
- Keep URL derivation stable with `useMemo` while the runtime endpoint configuration remains unchanged.

The hook deliberately contains no caption parsing, fetching, SRT conversion, media rendering, or error handling. Those concerns remain with the consumers and with the pure helpers in the caption URL module.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Video or media consumer"] --> Hook["useCaptions hook"]
    Hook --> Runtime["useChatRuntime"]
    Runtime --> Endpoints["ChatRuntime endpoints"]
    Hook --> EntityHelper["getEntityCaptionUrls"]
    Hook --> IdentityHelper["getEntityCaptionUrlsById"]
    Hook --> RebaseHelper["rebaseCaptionsUrl"]
    EntityHelper --> URLs["EntityCaptionUrls"]
    IdentityHelper --> URLs
    RebaseHelper --> URLs
```

The hook is an adapter between React runtime state and endpoint-agnostic URL helpers:

1. A consumer calls `useCaptions()` inside a React component or another hook.
2. The hook reads the current runtime with `useChatRuntime()`.
3. It extracts `endpoints`, or uses `null` when no runtime is available.
4. It memoizes three functions that close over that endpoint configuration.
5. The consumer calls the appropriate helper to obtain caption track URLs.

## Public API

The module exports the `CaptionsApi` interface and the `useCaptions` hook.

### `CaptionsApi`

| Member | Signature | Purpose |
| --- | --- | --- |
| `forEntity` | `(entityType: string, entity: CaptionSrtFields \| null \| undefined) => EntityCaptionUrls` | Builds available caption and highlight-caption URLs from an entity row and its SRT fields. URL availability is presence-gated by the entity data. |
| `forEntityId` | `(entityType: string, entityId: string \| number) => Required<EntityCaptionUrls>` | Builds both URLs from an entity type and identity alone. It is suitable when the caller has no SRT field information, such as a chat card. |
| `rebase` | `<T extends string \| null \| undefined>(url: T) => T \| string` | Moves a previously generated default-relative caption URL onto the configured caption route base. Non-caption and empty values pass through. |

### `CaptionsEndpoints`

The runtime endpoint configuration includes an optional `captionsUrlPrefix` value. This is a plain route base without query parameters. For example, an embed host can configure `` `/content/api/captions` ``.

When the value is absent, the URL helpers use the same-origin default route `` `/api/captions` ``.

### `CaptionSrtFields`

The entity-oriented helper accepts an object containing:

- `id: string | number`
- `srt_content?: string | null`
- `highlight_srt_content?: string | null`

The SRT fields determine whether the corresponding URLs are returned for an entity row. The identity-oriented helper does not inspect these fields and returns both URL properties.

### `EntityCaptionUrls`

The result object can contain:

- `captionsUrl?: string`
- `highlightCaptionsUrl?: string`

The optional properties allow `forEntity` to represent missing caption variants without fabricating a URL.

## URL Construction

Caption URLs follow an entity route shape rooted at the resolved caption base:

```text
{captionsBase}/{entityType}/{entityId}
{captionsBase}/{entityType}/{entityId}?variant=highlight
```

With the default same-origin base, an entity whose type is `video` and whose ID is `42` produces the following identity-based URLs:

```text
/api/captions/video/42
/api/captions/video/42?variant=highlight
```

If a host supplies a prefix such as `` `/content/api/captions` ``, the same identity produces:

```text
/content/api/captions/video/42
/content/api/captions/video/42?variant=highlight
```

The module delegates the exact presence-gating and URL assembly rules to `captions-url.ts`. This keeps the hook focused on runtime binding rather than duplicating derivation logic.

## Helper Selection

```mermaid
flowchart TD
    Start["Need caption URLs"] --> HasFields{{"Have entity SRT fields?"}}
    HasFields -->|"Yes"| Entity["Call forEntity(entityType, entity)"]
    HasFields -->|"No"| Identity["Call forEntityId(entityType, entityId)"]
    Entity --> Optional["Use optional URL properties"]
    Identity --> Required["Use both required URL properties"]
    Optional --> Playback["Pass URLs to media playback"]
    Required --> Playback
    Playback --> Rebase{{"URL came from default route and host differs?"}}
    Rebase -->|"Yes"| RebaseCall["Call rebase(url)"]
    Rebase -->|"No"| Keep["Use URL unchanged"]
    RebaseCall --> End["Caption URL ready"]
    Keep --> End
```

### Use `forEntity` for Entity Rows

Use `forEntity` when the caller has the complete entity record. It allows the URL layer to omit a caption variant when its source SRT content is absent. Consumers should treat the returned properties as optional before passing them to a media track or fetch operation.

```typescript
const captions = useCaptions();
const tracks = captions.forEntity('video', video);

if (tracks.captionsUrl) {
  // Attach the regular captions track.
}

if (tracks.highlightCaptionsUrl) {
  // Attach the highlight captions track.
}
```

### Use `forEntityId` for Identity-Only Data

Use `forEntityId` when only the entity type and ID are available. This is useful for data assembled from lightweight references or chat cards. The returned type requires both URL properties because the helper does not have SRT metadata with which to gate availability.

```typescript
const captions = useCaptions();
const tracks = captions.forEntityId('video', videoId);

const regularTrack = tracks.captionsUrl;
const highlightTrack = tracks.highlightCaptionsUrl;
```

### Use `rebase` for Existing Relative URLs

Use `rebase` when a URL was already created against the default `/api/captions` route but must work inside a host that configured a different prefix. The helper preserves `null`, `undefined`, empty strings, and URLs that do not start with the default caption path.

```typescript
const captions = useCaptions();
const hostAwareUrl = captions.rebase('/api/captions/video/42');
```

The operation is intentionally narrow: it rebases only URLs beginning with the default caption path followed by a slash. It does not rewrite arbitrary URLs or alter query parameters.

## Runtime Binding and Memoization

The implementation obtains the runtime endpoint configuration as follows:

```typescript
const endpoints = useChatRuntime()?.endpoints ?? null;
```

It then returns the API from `useMemo` with `endpoints` as its dependency. This provides two useful properties:

- The helper functions are recreated when the runtime endpoint configuration changes.
- Re-renders with the same endpoint object reuse the same API object and closures.

The hook is marked as a client module and therefore must run in a client-side React context. It does not attempt to access browser globals directly; runtime access is provided by the chat runtime context.

## Runtime States

| Runtime state | Endpoint base used by helpers | Expected behavior |
| --- | --- | --- |
| Runtime exists and `captionsUrlPrefix` is configured | Configured prefix | Generated URLs target the host-provided caption route. |
| Runtime exists without a caption prefix | `/api/captions` | Generated URLs remain same-origin and relative. |
| No runtime is available | `/api/captions` | The hook still returns a usable API using the default route. |
| Existing URL is not under `/api/captions/` | Not applicable | `rebase` returns the original value unchanged. |
| Existing URL is empty, `null`, or `undefined` | Not applicable | `rebase` preserves the original empty value and type. |

## Component Interaction

```mermaid
sequenceDiagram
    participant Consumer as "Caption Consumer"
    participant Hook as "useCaptions"
    participant Context as "Chat Runtime Context"
    participant URL as "Caption URL Helpers"

    Consumer->>Hook: useCaptions()
    Hook->>Context: useChatRuntime()
    Context-->>Hook: ChatRuntime or null
    Hook-->>Consumer: Memoized CaptionsApi
    Consumer->>Hook: forEntity or forEntityId
    Hook->>URL: Derive URLs with endpoints
    URL-->>Hook: EntityCaptionUrls
    Hook-->>Consumer: Caption track URLs
```

## Data Flow

```mermaid
flowchart LR
    Entity["Entity data"] --> Fields["ID and SRT fields"]
    Fields --> ForEntity["forEntity"]
    Identity["Entity type and ID"] --> ForId["forEntityId"]
    Runtime["Chat runtime"] --> Prefix["captionsUrlPrefix"]
    Prefix --> ForEntity
    Prefix --> ForId
    ForEntity --> Result["Caption URL result"]
    ForId --> Result
    Existing["Existing relative URL"] --> Rebase["rebase"]
    Prefix --> Rebase
    Rebase --> Result
```

## Design Boundaries

Use Captions intentionally does not own the following responsibilities:

- **Caption content storage:** SRT content remains on the entity or behind the caption route.
- **Caption parsing:** The hook returns URLs and does not parse SRT text.
- **Network requests:** Consumers or media components decide when and how to fetch tracks.
- **Track rendering:** Video players and media components attach the resulting URLs.
- **Runtime provisioning:** A host configures `ChatRuntime.endpoints`; this module only reads it.
- **Endpoint validation:** The helper assumes the configured prefix is a usable route base.

This separation keeps URL policy consistent while allowing video sections, release views, onboarding views, and chat-oriented consumers to choose their own rendering and loading behavior.

## Error And Edge-Case Behavior

The hook itself does not throw for a missing chat runtime. Missing runtime data resolves to the default caption path through the underlying URL helpers.

Callers should account for the following cases:

- `forEntity` can return neither URL, one URL, or both URLs depending on the entity's SRT fields.
- `forEntityId` returns URL strings even when the caller has not verified that caption content exists.
- Entity types and IDs are interpolated into the route by the pure helper. Callers should supply the canonical values expected by the caption endpoint.
- `rebase` is idempotent for URLs already using the configured prefix or for non-caption URLs.
- `null` and `undefined` are preserved by `rebase`, which makes it safe to use in optional media configuration pipelines.

## Testing And Maintenance Guidance

When changing this module, preserve the boundary between runtime binding and pure URL derivation:

1. Keep runtime reads in `useCaptions` and endpoint-independent behavior in `captions-url.ts`.
2. Update the `CaptionsApi` interface whenever a helper's return contract changes.
3. Preserve optional return properties for entity-row derivation unless all callers can guarantee caption presence.
4. Keep `rebase` non-destructive for unrelated URLs and empty values.
5. Verify behavior with and without `ChatRuntime`, including a custom `captionsUrlPrefix`.
6. Test both string and numeric entity IDs.
7. Test regular and highlight variants independently.

The code-graph snapshot currently reports no indexed tests directly attached to `useCaptions`; therefore, behavior should be validated through focused helper tests and consumer-level integration tests where available.

## Package And Integration Context

Use Captions is part of the published npm artifact `@flamingo-stack/openframe-frontend-core`. It is a frontend utility within the broader Frontend Core package, alongside caption URL types, video components, and media-oriented feature modules.

At runtime, the host application supplies the chat runtime context. The hook consumes only the endpoint portion needed for captions, which allows the same frontend components to operate with the default same-origin route or with a proxied or embedded route prefix.

## Source References

- [Use Captions implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/use-captions.ts)
- [Caption URL derivation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/captions-url.ts)
- [Chat runtime context](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/contexts/chat-runtime-context.tsx)
