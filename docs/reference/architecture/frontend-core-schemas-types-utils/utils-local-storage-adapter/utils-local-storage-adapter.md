# Utils Local Storage Adapter

The Utils Local Storage Adapter module provides a small, JSON-typed facade over the browser Web Storage API. It standardizes server-side rendering protection, unavailable-storage handling, JSON serialization, runtime validation, dynamic key namespacing, and silent recovery from browser storage failures.

The adapter supports both `localStorage` and `sessionStorage`. Local storage is appropriate for durable, non-sensitive browser state, while session storage is intended for authentication-adjacent values that should disappear when the browser tab closes.

## Module Scope

The module is implemented in `openframe-frontend-core/src/utils/local-storage-adapter.ts` and exposes two public types plus one factory function:

- `WebStorageBackend` selects the `local` or `session` browser backend.
- `LocalStorageAdapter<T>` defines the load, save, clear, and key-resolution operations.
- `LocalStorageAdapterOptions<T>` configures keys, namespaces, validation, diagnostic tags, and backend selection.
- `createLocalStorageAdapter<T>` creates an adapter instance from those options.

The source implementation is available at [the Utils Local Storage Adapter source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/local-storage-adapter.ts).

## Architecture Overview

The adapter separates storage concerns into three layers:

1. **Adapter contract** exposes typed operations to feature code.
2. **Key and serialization policy** resolves the current key, converts values to and from JSON, and optionally validates parsed data.
3. **Browser capability boundary** selects the requested Web Storage backend while protecting callers from SSR and browser access failures.

```mermaid
flowchart TD
    FeatureCode["Feature Code"] --> Factory["createLocalStorageAdapter<T>"]
    Factory --> Adapter["LocalStorageAdapter<T>"]
    Adapter --> KeyResolver["Dynamic Key Resolver"]
    Adapter --> JsonPolicy["JSON Read and Write Policy"]
    Adapter --> StorageGuard["SSR and Access Guard"]
    StorageGuard --> LocalBackend["window.localStorage"]
    StorageGuard --> SessionBackend["window.sessionStorage"]
    KeyResolver --> LocalBackend
    KeyResolver --> SessionBackend
    JsonPolicy --> LocalBackend
    JsonPolicy --> SessionBackend
```

## Core Components

### LocalStorageAdapter

`LocalStorageAdapter<T>` is the operational interface returned by the factory. It deliberately exposes no raw `Storage` object, so feature code does not need to duplicate browser checks or JSON handling.

| Operation | Result | Behavior |
| --- | --- | --- |
| `load()` | `T` or `null` | Reads the resolved key, parses JSON, and optionally validates the result. |
| `save(value)` | `void` | Serializes a value as JSON and writes it to the resolved key. |
| `clear()` | `void` | Removes the resolved key. |
| `resolveKey()` | `string` | Returns the key produced for the current namespace value. |

A missing value, unavailable browser storage, invalid JSON, or a failed runtime validation produces `null` from `load()`. Storage and parsing failures are handled internally rather than propagated to the feature caller.

### LocalStorageAdapterOptions

`LocalStorageAdapterOptions<T>` configures an adapter instance.

| Option | Type | Default | Purpose |
| --- | --- | --- | --- |
| `key` | `string` | Required | Base key used when no namespace is present. |
| `namespace` | `() => string \| null \| undefined` | None | Dynamically supplies a prefix on every read, write, and clear operation. |
| `validate` | `(parsed: unknown) => parsed is T` | None | Rejects parsed values that do not match the expected runtime shape. |
| `logTag` | `string` | `[local-storage]` | Prefix for warnings generated after parse, write, or clear failures. |
| `backend` | `WebStorageBackend` | `local` | Selects persistent local storage or tab-scoped session storage. |

### Storage Selection Guard

The private `getStorage` helper returns `null` in either of these situations:

- Code is running without a `window`, such as during server-side rendering.
- Accessing the selected browser storage throws, as can occur in sandboxed contexts or some private-browsing environments.

Returning `null` lets every public operation become a safe no-op when storage is unavailable.

## Key Resolution

The base key is combined with a namespace only when the namespace callback returns a truthy value:

```text
namespace + "." + key
```

For example, a base key of `chat.draft` and a namespace of `tenant-a.user-42` resolve to `tenant-a.user-42.chat.draft`. Without a namespace, the resolved key remains `chat.draft`.

The namespace callback is evaluated at call time, not at adapter construction time. This is important when the active platform, tenant, or user can change during the lifetime of a page. Existing adapter instances therefore follow the current identity boundary for subsequent operations.

```mermaid
flowchart LR
    Call["load, save, or clear"] --> Namespace["Evaluate namespace()"]
    Namespace --> HasNamespace{{"Namespace available?"}}
    HasNamespace -->|"Yes"| Combined["namespace.key"]
    HasNamespace -->|"No"| Base["key"]
    Combined --> StorageOp["Use resolved key"]
    Base --> StorageOp
```

## Read Flow

`load()` follows a fail-safe read pipeline:

1. Select the configured backend.
2. Return `null` when the backend is unavailable.
3. Resolve the key using the current namespace.
4. Return `null` when the key has no stored value.
5. Parse the stored string as JSON.
6. Run `validate` when supplied.
7. Return the parsed value when validation succeeds.
8. Log a warning and return `null` when parsing or storage access fails.

```mermaid
flowchart TD
    Start["load()"] --> Select["Select configured backend"]
    Select --> Available{{"Storage available?"}}
    Available -->|"No"| Empty["Return null"]
    Available -->|"Yes"| Read["Read resolved key"]
    Read --> Present{{"Stored value present?"}}
    Present -->|"No"| Empty
    Present -->|"Yes"| Parse["Parse JSON"]
    Parse --> Parsed{{"Parse succeeds?"}}
    Parsed -->|"No"| Warn["Warn and return null"]
    Parsed -->|"Yes"| Validate{{"Validator accepts value?"}}
    Validate -->|"No"| Empty
    Validate -->|"Yes"| Value["Return typed value"]
```

## Write and Clear Flows

### Save

`save(value)` resolves the backend and current key, serializes the value with `JSON.stringify`, and writes the result. If storage is unavailable or the write fails, the adapter emits a warning with the configured diagnostic tag and returns without throwing.

### Clear

`clear()` resolves the same current key and calls `removeItem`. It follows the same unavailable-storage and warning behavior as `save()`.

```mermaid
sequenceDiagram
    participant Feature as Feature Code
    participant Adapter as Adapter
    participant Guard as Storage Guard
    participant Browser as Browser Storage
    Feature->>Adapter: save(value)
    Adapter->>Guard: getStorage(backend)
    Guard-->>Adapter: Storage or null
    alt Storage unavailable
        Adapter-->>Feature: Return without writing
    else Storage available
        Adapter->>Adapter: Resolve namespace and serialize JSON
        Adapter->>Browser: setItem(resolvedKey, json)
        alt Write fails
            Adapter-->>Feature: Warn and return
        else Write succeeds
            Adapter-->>Feature: Return
        end
    end
```

## Backend Selection and Security

The default backend is `local`, which persists values across browser sessions. Use it for non-sensitive preferences and durable UI state, such as:

- UI state
- Chat history metadata
- Feature-flag opt-ins

Select `session` for authentication-adjacent data, such as bearer tokens, act-as identity, or proxy credentials. Session storage is still accessible to JavaScript and is not a substitute for preventing cross-site scripting, but it limits persistence to the lifetime of the tab.

```mermaid
flowchart LR
    ValueClass["Stored Value Classification"] --> Durable{{"Safe to persist across sessions?"}}
    Durable -->|"Yes"| Local["backend: local"]
    Durable -->|"No or auth-adjacent"| Session["backend: session"]
    Local --> LifetimeLocal["Survives browser sessions"]
    Session --> LifetimeSession["Cleared when tab closes"]
```

Do not treat the adapter as an encryption layer. Values written to either Web Storage backend remain readable by JavaScript running in the page context. Sensitive values should be minimized, scoped with a dynamic namespace where appropriate, and protected by the application's broader browser security controls.

## Runtime Validation

TypeScript generics provide compile-time expectations, but data read from Web Storage is untrusted serialized data. The optional `validate` callback closes that gap:

- It receives the JSON-parsed value as `unknown`.
- It returns a type predicate, such as `value is Preferences`.
- A falsey result causes `load()` to return `null`.
- Validation failures do not produce a warning because they represent an expected invalid or stale value rather than a storage exception.

A validator should check the fields that the consuming feature requires, including nested values when those values affect behavior.

## Error Handling and Diagnostics

The adapter intentionally favors availability over error propagation:

| Failure | Public behavior | Diagnostic behavior |
| --- | --- | --- |
| SSR or missing `window` | Read returns `null`; write and clear do nothing | No warning |
| Storage access throws | Same safe behavior | No warning from backend selection |
| JSON parsing or read failure | `load()` returns `null` | Warns with `parse failed for key ...` |
| JSON serialization or write failure | `save()` returns | Warns with `write failed for key ...` |
| Removal failure | `clear()` returns | Warns with `clear failed for key ...` |
| Validator rejects value | `load()` returns `null` | No warning |

Warnings include the resolved key and the configured `logTag`. Because the namespace is resolved lazily, diagnostics identify the key associated with the current call rather than the key that existed when the adapter was created.

## Usage Pattern

The following example creates a session-scoped adapter for a token and partitions it by the active user. The example uses a validator so malformed or stale data is rejected during reads.

```typescript
type SessionToken = {
  accessToken: string;
  expiresAt: number;
};

const tokenStorage = createLocalStorageAdapter<SessionToken>({
  key: 'auth.token',
  namespace: () => getActiveUserId(),
  backend: 'session',
  validate: (value): value is SessionToken => {
    if (!value || typeof value !== 'object') return false;
    const token = value as Partial<SessionToken>;
    return typeof token.accessToken === 'string'
      && typeof token.expiresAt === 'number';
  },
  logTag: '[auth-storage]',
});

const token = tokenStorage.load();
tokenStorage.save({ accessToken: 'example', expiresAt: Date.now() });
tokenStorage.clear();
```

The adapter does not automatically migrate keys when a namespace changes. A feature that changes identity boundaries must decide whether to clear, migrate, or intentionally leave the old partitioned value in place.

## Integration Guidance

### Server-Side Rendering

Adapters can be safely constructed in shared modules because browser storage is accessed only when an operation runs. Calls made during server rendering return an empty result or no-op rather than accessing `window`.

### Reactivity and Cross-Tab Updates

The adapter is an imperative storage wrapper. It does not subscribe to the browser `storage` event, publish application state updates, or trigger component rerenders. Features that need synchronization should compose this adapter with their own state or event mechanism.

### Key Ownership

Each feature should use a stable, descriptive base key and a namespace when values are tenant- or user-specific. Avoid reusing a key for unrelated payload shapes, and pair schema changes with validation or an explicit migration strategy.

### Testing

`resolveKey()` is exposed specifically to make key behavior observable in tests. Tests can verify:

- Base-key behavior without a namespace.
- Namespace changes between calls.
- Local versus session backend selection.
- Null results for missing, malformed, or rejected values.
- Safe behavior when `window` or storage access is unavailable.
- Warning behavior for read, write, and clear failures.

## Operational Summary

The Utils Local Storage Adapter is a deliberately thin boundary around Web Storage. Its main value is consistency: every feature receives the same SSR guard, backend selection, dynamic namespace handling, JSON conversion, optional runtime validation, and non-throwing failure semantics. Use local storage for durable non-sensitive state, use session storage for auth-adjacent state, and add feature-level synchronization or migration behavior when the use case requires more than a single-key persistence facade.
