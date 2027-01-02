# Utils First Touch Attribution

The Utils First Touch Attribution module preserves the attribution context from a visitor's first landing page and makes it available to later form submissions. It captures selected campaign parameters once per browser tab, stores only a sanitized landing page, and merges the stored values into submit bodies without overwriting explicit form values.

The module is a frontend utility in the `openframe-frontend-core` package. Its implementation is available in [`first-touch-attribution.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/first-touch-attribution.ts).

## Purpose and Problem

Server-side attribution extraction can inspect a submitted request body and, when necessary, the `referer` header. The `referer` is the page from which a form is submitted, not necessarily the page where the visitor first arrived. A visitor can land on a URL containing campaign parameters, navigate to another page, and submit from a clean URL. At that point, the attribution data is no longer available through the referer.

Utils First Touch Attribution addresses this gap by maintaining a small session-scoped record:

1. Capture the first URL containing a tracked attribution parameter.
2. Keep the first record unchanged for the rest of the tab session.
3. Sanitize the landing URL before storage.
4. Read the record when a form is submitted.
5. Merge it into the request body while allowing explicit body values to win.

The server can therefore continue preferring body-supplied attribution without requiring a server-side behavior change.

## Responsibilities

- Parse selected UTM parameters and the Reddit Ads click identifier from a URL.
- Capture attribution only when the current session has no record.
- Preserve first-touch semantics by never replacing a non-empty stored record.
- Store attribution in session storage through the shared local-storage adapter.
- Restrict persisted and replayed keys to an explicit allowlist.
- Reduce the landing URL to its origin and pathname, excluding query strings and fragments.
- Remain safe for server-side rendering by avoiding module-scope access to `window`.
- Confirm that a write persisted before returning captured data.
- Merge attribution into arbitrary submit bodies without replacing explicit values.
- Provide a clear operation for tests and consent-withdrawal flows.

## Architecture Overview

The module is intentionally small and delegates Web Storage mechanics to the shared `createLocalStorageAdapter`. The attribution utility owns URL parsing, record policy, validation, and merge semantics.

```mermaid
flowchart LR
    BrowserPage["Browser page view"] --> Attribution["Utils First Touch Attribution"]
    Attribution --> Parser["Tracked parameter parser"]
    Attribution --> Sanitizer["Landing URL sanitizer"]
    Attribution --> Adapter["Shared local-storage adapter"]
    Adapter --> Session["Per-tab session storage"]
    Form["Form submit"] --> Merge["Submit-body merge"]
    Merge --> Attribution
    Merge --> Api["Application API"]
```

## Public API

### FirstTouchAttribution

`FirstTouchAttribution` is the persisted and replayed record shape. All fields are optional so callers can handle partial records and empty results without special sentinel values.

| Field | Type | Description |
| --- | --- | --- |
| `utm_source` | `string` | Traffic source, such as an advertising or social platform. |
| `utm_medium` | `string` | Marketing medium. |
| `utm_campaign` | `string` | Campaign identifier or name. |
| `utm_content` | `string` | Content or creative variant. |
| `utm_term` | `string` | Search or targeting term. |
| `rdt_cid` | `string` | Reddit Ads click identifier. |
| `landing_url` | `string` | Sanitized origin and pathname of the first tracked landing URL. |
| `captured_at` | `string` | ISO timestamp generated when the record is first captured. |

The storage key is the exported constant `FIRST_TOUCH_ATTRIBUTION_KEY`, whose value is `of.first_touch_attribution`.

### `sanitizeLandingUrl(url)`

Returns a safe landing-page identifier or `undefined`.

Behavior:

- Parses the input with the platform `URL` constructor.
- Accepts only `http:` and `https:` URLs.
- Returns `origin + pathname`.
- Drops the query string and fragment wholesale.
- Returns `undefined` for malformed URLs or unsupported schemes.

Dropping the query and fragment is deliberate. Landing URLs can contain OAuth codes, password-reset tokens, magic-link tokens, access tokens, email addresses, or other personal data. The sanitized value may be copied into every submit body and forwarded to downstream systems, so retaining only the page path prevents sensitive URL material from entering API or CRM records.

### `parseAttributionFromUrl(url)`

Returns a `FirstTouchAttribution` object containing only non-empty tracked parameters. Each value is trimmed before it is stored. Invalid URLs and URLs without tracked values produce `{}`.

The tracked parameter set is:

```typescript
const TRACKED_PARAMS = [
  'utm_source',
  'utm_medium',
  'utm_campaign',
  'utm_content',
  'utm_term',
  'rdt_cid',
] as const;
```

The parser does not include `landing_url` or `captured_at`; those values are added by the capture operation.

### `captureFirstTouchAttribution(options?)`

Captures attribution from the first eligible URL in the current session.

The optional argument is:

| Option | Type | Default | Description |
| --- | --- | --- | --- |
| `url` | `string` | `window.location.href` | URL to inspect. Useful for tests and controlled integrations. |

The operation follows this policy:

1. Return `{}` immediately during SSR.
2. Load the existing session record.
3. Return the existing non-empty record without modification.
4. Parse tracked parameters from the supplied URL or the current browser location.
5. Return `{}` if no tracked parameters are present.
6. Sanitize the URL and construct a new record.
7. Save the record through the session-backed adapter.
8. Load the record again and return only what storage verifiably retained.

The final read-back is important because the adapter's `save()` method returns no value and can swallow storage failures. If session storage is blocked or full, the function returns `{}` rather than reporting an in-memory record that a later read cannot recover.

### `getFirstTouchAttribution()`

Reads the current session record and returns either the validated `FirstTouchAttribution` value or `{}`. It also returns `{}` during SSR.

### `withFirstTouchAttribution(body)`

Merges the stored record into a submit body and returns the merged object.

The precedence order is:

```typescript
const merged = { ...storedAttribution, ...body };
```

Consequently, values explicitly supplied by the form win over stored values. After merging, properties whose values are `undefined`, `null`, or an empty string are removed. This keeps empty form fields from being sent as meaningless attribution values while preserving non-empty explicit values.

A typical use is:

```typescript
const payload = withFirstTouchAttribution({
  email,
  name,
});

await fetch('/api/waitlist', {
  method: 'POST',
  headers: { 'content-type': 'application/json' },
  body: JSON.stringify(payload),
});
```

The endpoint in this example is illustrative; callers should use the endpoint defined by their application.

### `clearFirstTouchAttribution()`

Clears the session record. It is a no-op during SSR. The function is exposed for tests and for a consent-withdrawal path.

## Capture and Submit Flow

```mermaid
sequenceDiagram
    participant Page as Browser page
    participant Utility as Attribution utility
    participant Storage as Session storage adapter
    participant Form as Form handler
    participant API as Application API
    Page->>Utility: captureFirstTouchAttribution()
    Utility->>Storage: load()
    alt existing record
        Storage-->>Utility: validated first-touch record
        Utility-->>Page: existing record
    else no record
        Utility->>Utility: parse tracked parameters
        Utility->>Utility: sanitize origin and pathname
        Utility->>Storage: save new record
        Utility->>Storage: load for persistence confirmation
        Storage-->>Utility: persisted record or empty result
        Utility-->>Page: captured record or empty result
    end
    Form->>Utility: withFirstTouchAttribution(body)
    Utility->>Storage: load validated record
    Storage-->>Utility: stored attribution
    Utility-->>Form: explicit body values plus attribution
    Form->>API: submit merged payload
```

## First-Touch Invariant

The module treats the first non-empty stored record as authoritative for the tab session. A later page view with different campaign parameters cannot replace it.

```mermaid
flowchart TD
    Start["Page view"] --> Load["Load session record"]
    Load --> Existing{{"Record exists?"}}
    Existing -->|"Yes"| Keep["Return existing record"]
    Existing -->|"No"| Parse["Parse tracked parameters"]
    Parse --> Tracked{{"Tracked values found?"}}
    Tracked -->|"No"| Empty["Return empty object"]
    Tracked -->|"Yes"| Build["Build sanitized first-touch record"]
    Build --> Save["Save to session storage"]
    Save --> Verify["Read back persisted record"]
    Verify --> Result["Return verified record or empty object"]
```

This is first-touch attribution, not last-touch attribution. It is safe to call `captureFirstTouchAttribution()` on every page view because an existing record is returned unchanged.

## Storage Design

### Session-Scoped Storage

The module passes `backend: 'session'` to `createLocalStorageAdapter` and uses the fixed key `of.first_touch_attribution`.

Session scope is intentional:

- Attribution is useful for a single visit.
- Closing the tab removes the record and avoids persisting a visitor identifier across visits.
- Per-tab storage prevents two tabs from racing over a shared record.

A local-storage implementation would have a time-of-check/time-of-use race: two tabs could both observe no record and then write different first-touch values. Web Storage does not provide compare-and-swap, so the module does not expose a persistence option that would weaken the first-touch invariant. If cross-session persistence becomes necessary, an atomic server-side cookie strategy is a better fit.

### Validation Boundary

`makeAdapter()` configures a runtime validator before any stored record is returned. The validator requires:

- A non-null object.
- No array value.
- Only keys in the attribution allowlist.
- A string value for every stored property.

The allowlist contains the six tracked parameters, `landing_url`, and `captured_at`. This protects submit payloads from arbitrary properties planted in session storage. Anything returned by `load()` is spread into a request body, so validation is a security boundary rather than merely a type check.

## Server-Side Rendering Safety

The module is imported by server-safe consumers, so it never touches `window` at module scope. Browser checks occur inside the public operations:

- `captureFirstTouchAttribution()` returns `{}` when `window` is unavailable.
- `getFirstTouchAttribution()` returns `{}` when `window` is unavailable.
- `clearFirstTouchAttribution()` does nothing when `window` is unavailable.

URL parsing itself is performed only when capture is running in a browser context, and the optional URL argument makes parsing deterministic in tests.

## Security and Privacy Properties

### URL Minimization

Only the origin and pathname are stored as `landing_url`. Query strings and fragments are always removed rather than filtered selectively. This avoids a stale allowlist when a new authentication or tracking flow introduces a sensitive parameter.

### Payload Minimization

Only explicitly tracked attribution fields can be captured or replayed. Stored values must be strings, and invalid records are ignored.

### Explicit-Value Precedence

A form field supplied at submit time wins over a stored value. This prevents stale attribution from replacing a value intentionally collected or corrected by the form.

### No False Success on Storage Failure

Capture reads after writing and returns only the persisted value. Blocked, unavailable, or quota-exceeded storage therefore results in an empty attribution record instead of transient success.

## Operational Behavior and Edge Cases

| Situation | Result |
| --- | --- |
| Server-side rendering | Public storage operations return an empty record or no-op. |
| URL has no tracked parameters | No record is created. |
| URL has blank tracked values | Blank values are ignored. |
| URL contains surrounding whitespace in a parameter | The value is trimmed. |
| Existing non-empty record | The existing record is returned unchanged. |
| Malformed URL | Parsing returns no attribution; sanitization returns `undefined`. |
| Non-HTTP scheme | Attribution parameters can be parsed, but no landing URL is stored. |
| Storage write is blocked or fails | Capture returns `{}` after read-back verification. |
| Stored data has unknown keys or non-string values | Validation rejects the record. |
| Submit body contains an explicit non-empty value | The body value overrides stored attribution. |
| Submit body value is `undefined`, `null`, or `''` | The merged property is removed. |
| Clear operation | The current session record is deleted. |

## Recommended Integration Pattern

Call capture during the initial page-view lifecycle, before a visitor submits a form. Then wrap every relevant submit body with `withFirstTouchAttribution()`.

```typescript
captureFirstTouchAttribution();

function buildSubmitBody(email: string, campaignOverride?: string) {
  return withFirstTouchAttribution({
    email,
    ...(campaignOverride ? { utm_campaign: campaignOverride } : {}),
  });
}
```

The capture call is idempotent, so repeated calls from route transitions are safe. Submit handlers should still call `withFirstTouchAttribution()` at the point where the payload is built so the latest validated session record is used.

## Testing Guidance

Tests should cover the policy boundaries rather than only the happy path:

- SSR calls do not access browser storage.
- The first tracked URL is captured.
- A later tracked URL does not overwrite the first record.
- URLs without tracked parameters produce no record.
- Parameter values are trimmed and blank values are excluded.
- Query strings and fragments are absent from `landing_url`.
- Unsupported schemes do not produce a landing URL.
- Invalid stored shapes are rejected by the adapter validator.
- Storage failures do not produce a false-success return value.
- Explicit submit-body values take precedence over stored values.
- Empty merged values are removed.
- Clearing the record makes subsequent reads return an empty object.

The `url` option on `captureFirstTouchAttribution()` should be preferred in unit tests because it avoids dependence on the current browser location.

## Design Summary

Utils First Touch Attribution is a narrowly scoped boundary between browser navigation and form submission. It captures campaign context once, retains only safe and allowlisted data, uses per-tab storage to preserve the first-touch invariant, and verifies persistence before claiming success. Its SSR guards and shared storage adapter allow it to be used by frontend modules that may also be imported in server-rendered environments.
