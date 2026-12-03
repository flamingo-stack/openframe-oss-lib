# Utils First Touch Attribution

The Utils First Touch Attribution module captures campaign attribution from a visitor's first landing-page URL, keeps it for the current browser tab, and merges it into later form submissions. It preserves the first observed attribution, avoids storing sensitive URL data, remains safe during server-side rendering, and fails closed when browser storage is unavailable or malformed.

The module is implemented in [`openframe-frontend-core/src/utils/first-touch-attribution.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/first-touch-attribution.ts). It is published as part of the `@flamingo-stack/openframe-frontend-core` package.

## Purpose And Scope

Server-side attribution extraction can inspect a submitted request body or the `referer` header. The header identifies the page from which the form was submitted, not necessarily the page where the visitor first arrived. If a visitor lands on a campaign URL and navigates before submitting a form, the campaign parameters may no longer be available at submit time.

Utils First Touch Attribution addresses that gap by:

- Reading selected attribution parameters from the landing URL.
- Saving the first non-empty attribution record in tab-scoped `sessionStorage`.
- Retaining the first record when later page views contain different campaigns.
- Recording only the landing origin and pathname, never the query string or fragment.
- Merging stored values into submit bodies without overriding explicit form values.
- Returning an empty object during server-side rendering or when persistence fails.

This module captures first touch for one browser-tab session. It is not a cross-session identity, analytics database, consent-management system, or last-touch attribution tracker.

## Architecture Overview

The module has one public data contract, a URL parsing and sanitization layer, a session-backed persistence boundary, and a submit-payload enrichment layer.

```mermaid
flowchart TD
    PageView["Page View"] --> Capture["captureFirstTouchAttribution"]
    Capture --> Parse["parseAttributionFromUrl"]
    Capture --> Sanitize["sanitizeLandingUrl"]
    Capture --> Adapter["Session Storage Adapter"]
    Adapter --> Record["Validated FirstTouchAttribution Record"]
    Submit["Form Submit"] --> Merge["withFirstTouchAttribution"]
    Merge --> Read["getFirstTouchAttribution"]
    Read --> Adapter
    Merge --> Body["Enriched Submit Body"]
    Body --> Server["Application API"]
```

### Components And Responsibilities

| Component | Responsibility |
| --- | --- |
| `FirstTouchAttribution` | Defines the allowed attribution fields and diagnostic metadata. |
| `TRACKED_PARAMS` | Limits URL extraction to five UTM fields and the Reddit Ads click identifier. |
| `ALLOWED_KEYS` | Limits values accepted from storage and replayed into API payloads. |
| `sanitizeLandingUrl` | Converts a URL to `origin + pathname`, excluding query parameters and fragments. |
| `parseAttributionFromUrl` | Reads non-empty tracked parameters and trims their values. |
| `makeAdapter` | Creates a validated, session-scoped storage adapter for the module's key. |
| `captureFirstTouchAttribution` | Captures the first attribution record and verifies that persistence succeeded. |
| `getFirstTouchAttribution` | Reads the current tab's validated attribution record. |
| `withFirstTouchAttribution` | Merges stored attribution into a submit body while preserving explicit body values. |
| `clearFirstTouchAttribution` | Removes the current record, primarily for tests and consent-withdrawal flows. |

## Data Contract

The `FirstTouchAttribution` interface contains optional fields so callers can represent partial campaign data:

- `utm_source`: Campaign source, such as a platform or publisher.
- `utm_medium`: Campaign medium, such as paid, email, or social.
- `utm_campaign`: Campaign name.
- `utm_content`: Creative or variant identifier.
- `utm_term`: Paid-search term or targeting term.
- `rdt_cid`: Reddit Ads click identifier.
- `landing_url`: Sanitized landing page containing only the origin and pathname.
- `captured_at`: ISO timestamp for diagnosing stale records.

The storage key is `of.first_touch_attribution`. The key is used with the session backend, so the record is isolated to the current tab and normally disappears when that tab closes.

## URL Processing

### Attribution Parameter Parsing

`parseAttributionFromUrl` constructs a new record and examines only the parameters in `TRACKED_PARAMS`. A parameter is included when its value exists and remains non-empty after trimming. Unknown parameters are ignored. Invalid URLs return an empty object rather than throwing.

```typescript
const attribution = parseAttributionFromUrl(
  'https://example.test/signup?utm_source=reddit&utm_campaign=launch&utm_medium=%20paid%20',
)

// {
//   utm_source: 'reddit',
//   utm_campaign: 'launch',
//   utm_medium: 'paid',
// }
```

The parser does not treat arbitrary query parameters as attribution. This prevents unrelated request data from becoming part of future submit bodies.

### Landing URL Sanitization

`sanitizeLandingUrl` parses a candidate URL and accepts only `http:` and `https:` schemes. It returns the URL's origin and pathname:

```typescript
sanitizeLandingUrl('https://example.test/signup?code=secret#access_token=secret')
// 'https://example.test/signup'
```

Invalid URLs and non-HTTP schemes return `undefined`. Dropping the entire query string and fragment is intentional. Those portions can contain OAuth codes, state values, magic-link tokens, password-reset tokens, access tokens, email addresses, or other personally identifiable information. Because the attribution record is merged into submit bodies and may be forwarded to downstream systems, storing the raw URL would unnecessarily propagate those values.

## Capture Lifecycle

`captureFirstTouchAttribution` is designed to be called on every page view. It is idempotent and first-touch preserving.

```mermaid
flowchart TD
    Start["Capture Called"] --> Browser{{"Browser Runtime?"}}
    Browser -->|"No"| EmptySsr["Return Empty Object"]
    Browser -->|"Yes"| Load["Load Session Record"]
    Load --> Existing{{"Record Exists?"}}
    Existing -->|"Yes"| ReturnExisting["Return Existing Record"]
    Existing -->|"No"| Parse["Parse Tracked Parameters"]
    Parse --> HasParams{{"Any Attribution?"}}
    HasParams -->|"No"| EmptyParams["Return Empty Object"]
    HasParams -->|"Yes"| Build["Build Record With Timestamp"]
    Build --> Save["Save Validated Record"]
    Save --> Verify["Read Record Back"]
    Verify --> Result["Return Persisted Record Or Empty Object"]
```

The sequence is:

1. Check whether `window` exists. Server-side rendering returns `{}` immediately.
2. Create the session-backed adapter.
3. Load an existing record.
4. Return the existing record if it contains any fields. Later campaign parameters cannot overwrite it.
5. Select the configured URL or use `window.location.href`.
6. Parse tracked parameters. If none are present, return `{}` and do not create a record.
7. Sanitize the URL and add `landing_url` only when sanitization succeeds.
8. Add `captured_at` using the current ISO timestamp.
9. Save the record.
10. Load it again and return only what was verifiably persisted.

### First-Touch Invariant

The existing-record check occurs before URL parsing and saving. Consequently, a later call with different parameters is a no-op. This preserves the campaign associated with the first qualifying landing page rather than replacing it with a later referral or bookmark.

### Persistence Verification

The adapter's `save` operation does not provide a persistence result. Browser storage can be blocked or exhausted, including in private-browsing environments. The module therefore reads the record back after saving. If the record cannot be recovered, capture returns `{}` rather than claiming success for data that future calls cannot retrieve.

## Submit Enrichment

`withFirstTouchAttribution` is intended to wrap every form body immediately before serialization or submission.

```typescript
const body = withFirstTouchAttribution({
  email,
  name,
})

await fetch('/api/signup', {
  method: 'POST',
  headers: { 'content-type': 'application/json' },
  body: JSON.stringify(body),
})
```

The merge order is important:

1. Read the stored attribution record.
2. Spread stored values first.
3. Spread the caller's body second, so explicit form values win.
4. Delete fields whose merged values are `undefined`, `null`, or an empty string.
5. Return the original body shape extended with attribution fields.

```mermaid
sequenceDiagram
    participant View as Page View
    participant Attr as Attribution Utility
    participant Store as Session Storage
    participant Form as Form
    participant Api as Application API
    View->>Attr: captureFirstTouchAttribution()
    Attr->>Store: load existing record
    Store-->>Attr: first-touch record or empty
    Attr->>Store: save and verify when needed
    Form->>Attr: withFirstTouchAttribution(body)
    Attr->>Store: load validated record
    Store-->>Attr: attribution fields
    Attr-->>Form: body with explicit values preserved
    Form->>Api: submit enriched payload
```

The module itself does not perform network calls and does not select an API endpoint. The caller is responsible for invoking the wrapper on the payload sent to its form endpoint.

## Storage And Validation

The implementation delegates Web Storage access to `createLocalStorageAdapter` rather than using `sessionStorage` directly. It selects the `session` backend and supplies the diagnostic tag `[first-touch-attribution]`.

The adapter validates every loaded value before returning it. A valid stored value must be:

- A non-null object.
- Not an array.
- Composed only of keys in `ALLOWED_KEYS`.
- Composed only of string values.

Invalid, planted, or malformed records are treated as unavailable. This is significant because anything returned by storage is spread into a submit body. Allowlist validation prevents arbitrary keys from being injected into an API payload through browser storage.

The session scope is deliberate:

- First-touch attribution is useful for a single visit.
- The record does not persist an identifier across visits.
- Per-tab storage avoids cross-tab races between `load()` and `save()`.
- Shared `localStorage` could allow two tabs to observe an empty record and overwrite the first capture.
- Web Storage has no compare-and-swap operation, so the module does not offer an unsafe local-storage option.

If cross-session attribution becomes necessary, it should be designed as a server-side cookie or another atomic server-controlled mechanism rather than by weakening this client-side invariant.

## Public API

### `sanitizeLandingUrl`

```typescript
function sanitizeLandingUrl(url: string): string | undefined
```

Returns the HTTP(S) origin and pathname, or `undefined` for an invalid URL or unsupported scheme. It never returns a query string or fragment.

### `parseAttributionFromUrl`

```typescript
function parseAttributionFromUrl(url: string): FirstTouchAttribution
```

Returns tracked, trimmed parameters from a URL. Invalid URLs and URLs without tracked values produce `{}`.

### `captureFirstTouchAttribution`

```typescript
function captureFirstTouchAttribution(
  options: { url?: string } = {},
): FirstTouchAttribution
```

Captures the first qualifying attribution record. The optional URL makes deterministic tests and controlled integrations possible. During server-side rendering, without campaign parameters, or after an unsuccessful persistence attempt, the function returns `{}`.

### `getFirstTouchAttribution`

```typescript
function getFirstTouchAttribution(): FirstTouchAttribution
```

Returns the validated session record or `{}`. It is safe to call during server-side rendering.

### `withFirstTouchAttribution`

```typescript
function withFirstTouchAttribution<T extends Record<string, unknown>>(
  body: T,
): T & FirstTouchAttribution
```

Returns a cleaned copy of the supplied body with stored attribution merged underneath explicit caller values.

### `clearFirstTouchAttribution`

```typescript
function clearFirstTouchAttribution(): void
```

Clears the stored record in a browser context and does nothing during server-side rendering.

## Integration Guidance

A typical browser integration captures attribution as early as practical, such as in the application shell or landing-page entry point:

```typescript
import {
  captureFirstTouchAttribution,
  withFirstTouchAttribution,
} from './utils/first-touch-attribution'

captureFirstTouchAttribution()

function submitLead(email: string) {
  return fetch('/api/leads', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify(withFirstTouchAttribution({ email })),
  })
}
```

Integration rules:

- Call capture on page views, not only when a form is rendered.
- Call the enrichment function at submission time so the latest validated record is used.
- Spread the enriched result into the actual request body; merely calling the getter does not affect a request.
- Allow explicit form fields to remain authoritative.
- Do not manually add the raw current URL to a payload.
- Use `clearFirstTouchAttribution` when a product flow intentionally withdraws or resets the stored record.
- Keep server-side consumers safe by calling browser-dependent functions only through their runtime-safe APIs; the functions themselves guard access to `window`.

## Security And Privacy Properties

The module uses defense in depth at the URL and storage boundaries:

1. **Parameter allowlist:** Only campaign fields required by attribution are extracted.
2. **URL sanitization:** Query strings and fragments are discarded wholesale.
3. **Scheme restriction:** Non-HTTP(S) URLs do not produce landing-page values.
4. **Storage-key allowlist:** Loaded records cannot add arbitrary payload keys.
5. **String-only values:** Unexpected nested objects, arrays, numbers, and booleans are rejected.
6. **Explicit-value precedence:** User-entered or server-prepared body values are not overwritten by stored attribution.
7. **Session scope:** Attribution does not create a cross-visit identifier in browser storage.
8. **SSR guard:** Module functions do not require `window` to exist at import time or execution time on the server.

The record is still included in downstream form requests when present. Consumers should therefore treat attribution fields as untrusted client input and validate them on the server like all other request data.

## Failure Modes And Observability

| Situation | Behavior |
| --- | --- |
| Called during server-side rendering | Returns `{}`; no browser storage is accessed. |
| URL is invalid | Parsing returns `{}`; sanitization returns `undefined`. |
| URL has no tracked values | No record is created; returns `{}`. |
| Existing record is present | Existing record is returned; later values are ignored. |
| Storage is blocked or full | Save may no-op; read-back fails and capture returns `{}`. |
| Stored value has unknown keys | Validation rejects it and reads behave as if no record exists. |
| Stored value contains non-string fields | Validation rejects it. |
| Explicit body field conflicts with stored field | Explicit body value wins. |
| Clear is called during SSR | No-op. |

Storage parse and write failures are delegated to the adapter's diagnostic logging behavior, using the module-specific log tag. The module does not throw for malformed URLs, unavailable browser storage, or server-side execution.

## Testing Considerations

Tests should cover both the pure URL behavior and browser lifecycle behavior:

- Parse each tracked parameter and verify whitespace trimming.
- Ignore unknown parameters and blank values.
- Return `{}` for malformed URLs.
- Keep only origin and pathname in sanitized landing URLs.
- Reject non-HTTP(S) schemes.
- Capture a record on the first qualifying URL.
- Preserve the first record when capture is called again with different parameters.
- Return `{}` when no tracked parameters are present.
- Verify that `captured_at` is an ISO string.
- Simulate blocked or non-persistent storage and verify the read-back result is `{}`.
- Reject arrays, unknown keys, and non-string stored values.
- Confirm that explicit submit-body values override stored values.
- Confirm that nullish and empty-string merged values are removed.
- Verify that all public functions are safe when `window` is unavailable.
- Confirm that clearing removes the record and allows a later capture.

The optional `url` argument on `captureFirstTouchAttribution` is useful for deterministic tests without changing the browser's location.

## Design Boundaries

Utils First Touch Attribution intentionally does not:

- Track every page view.
- Update an existing record with last-touch values.
- Persist attribution across browser sessions.
- Store a raw URL, query string, or fragment.
- Decide which API receives a submission.
- Validate campaign semantics such as whether a source is recognized.
- Replace server-side request validation.
- Coordinate writes across browser tabs.

These boundaries keep the module small, predictable, and safe to reuse across client-side form flows.

## Source Reference

For the complete implementation, see [`first-touch-attribution.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/first-touch-attribution.ts) in the OpenFrame OSS Library repository.
