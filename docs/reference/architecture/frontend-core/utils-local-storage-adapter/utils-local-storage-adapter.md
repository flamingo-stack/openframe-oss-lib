# Utils Local Storage Adapter

The Utils Local Storage Adapter module provides a small, JSON-typed abstraction over browser Web Storage. It standardizes server-side rendering protection, unavailable-storage handling, JSON serialization, optional runtime validation, dynamic key namespacing, and non-fatal diagnostics for local and session storage operations.

The module is part of the Frontend Core library and is implemented in [`openframe-frontend-core/src/utils/local-storage-adapter.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/local-storage-adapter.ts).

## Purpose and Scope

The Utils Local Storage Adapter module is intended for browser-side, per-feature persistence where a feature needs a predictable interface rather than direct access to `window.localStorage` or `window.sessionStorage`.

It addresses five recurring concerns:

- **SSR safety:** Storage access is skipped when `window` is unavailable.
- **Restricted environments:** Sandboxed browsers and privacy modes that reject storage access are treated as storage-unavailable conditions.
- **Typed JSON values:** Values are serialized on save and parsed on load.
- **Partitioned keys:** An optional namespace can distinguish platform, tenant, or user state.
- **Non-fatal failures:** Parse, write, and clear failures return safely and emit warnings instead of breaking the caller.

The adapter is not a database, encryption layer, synchronization mechanism, or schema migration system. Values remain subject to the security and capacity characteristics of browser Web Storage.

## Architecture Overview

The module has two public types and one factory-backed implementation:

```mermaid
flowchart TD
    Consumer["Feature Consumer"] --> Factory["createLocalStorageAdapter<T>"]
    Factory --> Adapter["LocalStorageAdapter<T>"]
    Adapter --> KeyResolver["Dynamic Key Resolver"]
    Adapter --> StorageSelector["getStorage(backend)"]
    StorageSelector --> LocalBackend["window.localStorage"]
    StorageSelector --> SessionBackend["window.sessionStorage"]
    Adapter --> JsonCodec["JSON.parse and JSON.stringify"]
    Adapter --> Validator["Optional Runtime Validator"]
    Adapter --> Diagnostics["console.warn"]
```

`createLocalStorageAdapter<T>` captures the supplied options and returns an object implementing `LocalStorageAdapter<T>`. Each operation resolves the storage backend and key at call time, so a namespace can change during the page lifetime.

## Public API

### `LocalStorageAdapter<T>`

The adapter interface exposes four operations:

| Member | Return type | Behavior |
| --- | --- | --- |
| `load()` | `T \| null` | Reads, parses, optionally validates, and returns a value. |
| `save(value)` | `void` | Serializes and writes a value. |
| `clear()` | `void` | Removes the current resolved key. |
| `resolveKey()` | `string` | Returns the key calculated for the current call. |

The `load()` method uses `null` for missing values, unavailable storage, invalid JSON, and failed validation. It does not throw for those conditions.

### `LocalStorageAdapterOptions<T>`

| Option | Type | Default | Description |
| --- | --- | --- | --- |
| `key` | `string` | Required | Base storage key. |
| `namespace` | `() => string \| null \| undefined` | None | Optional dynamic prefix. A truthy result is joined to `key` with a period. |
| `validate` | `(parsed: unknown) => parsed is T` | None | Optional runtime shape check. A falsey result makes `load()` return `null`. |
| `logTag` | `string` | `[local-storage]` | Prefix used in warnings for parse, write, and clear failures. |
| `backend` | `WebStorageBackend` | `local` | Selects persistent local storage or tab-scoped session storage. |

The backend type is the union `'local' | 'session'`.

## Operation Flow

Every read, write, and clear operation first obtains the selected browser storage object. This makes the same adapter safe to instantiate in shared modules and invoke from both server-rendered and browser-rendered code.

```mermaid
flowchart TD
    Start["Adapter Operation"] --> Environment{{"Browser window available?"}}
    Environment -->|"No"| SafeReturn["Return safely"]
    Environment -->|"Yes"| Access["Access selected storage backend"]
    Access --> StorageCheck{{"Storage access succeeds?"}}
    StorageCheck -->|"No"| SafeReturn
    StorageCheck -->|"Yes"| Key["Resolve namespace and base key"]
    Key --> Operation{{"Load, save, or clear?"}}
    Operation --> Load["Read and parse JSON"]
    Operation --> Save["Serialize and write JSON"]
    Operation --> Clear["Remove item"]
    Load --> Result["Return value or null"]
    Save --> Result
    Clear --> Result
```

## Read Path

`load()` follows this sequence:

1. Select the local or session backend.
2. Return `null` if the browser environment or backend is unavailable.
3. Resolve the current key.
4. Read the raw string with `getItem()`.
5. Return `null` when no value exists.
6. Parse the string with `JSON.parse()`.
7. Run `validate`, when supplied.
8. Return the parsed value as `T` when validation succeeds or no validator is configured.
9. Catch failures, warn with the configured diagnostic tag, and return `null`.

```mermaid
sequenceDiagram
    participant Caller as "Feature Consumer"
    participant Adapter as "LocalStorageAdapter"
    participant Browser as "Web Storage"
    participant Validator as "Runtime Validator"
    Caller->>Adapter: load()
    Adapter->>Adapter: getStorage(backend)
    Adapter->>Adapter: resolveKey()
    Adapter->>Browser: getItem(resolved key)
    Browser-->>Adapter: JSON string or null
    Adapter->>Adapter: JSON.parse(raw value)
    Adapter->>Validator: validate(parsed value)
    Validator-->>Adapter: true or false
    Adapter-->>Caller: T or null
```

Malformed JSON and storage read errors are deliberately indistinguishable from a missing value to callers, although a warning is emitted for failures caught by the operation.

## Write and Clear Paths

`save(value)` resolves the backend and key, serializes the value with `JSON.stringify()`, and calls `setItem()`. Serialization errors and quota errors are caught and logged.

`clear()` resolves the backend and key and calls `removeItem()`. Errors are caught and logged in the same way.

Neither operation throws an error to the caller when storage is unavailable or the browser rejects the operation. This behavior is useful for optional UI state, but callers that must guarantee persistence should verify the result through their own application-level strategy.

## Dynamic Key Resolution

The base key is always required. When `namespace()` returns a truthy string, the effective key is:

```text
<namespace>.<key>
```

When the resolver returns `null`, `undefined`, or another falsey value, the effective key is simply `key`.

The resolver is invoked for every `load()`, `save()`, `clear()`, and `resolveKey()` call. This supports state partitioning that can change while the page remains open, such as a platform switch or a proxy-authenticated user change.

```mermaid
flowchart LR
    Call["Operation Call"] --> Namespace["Invoke namespace()"]
    Namespace --> Present{{"Namespace present?"}}
    Present -->|"Yes"| Combined["namespace.key"]
    Present -->|"No"| Base["key"]
    Combined --> Storage["Use resolved key"]
    Base --> Storage
```

Changing the namespace changes which key is read or written. The adapter does not copy, delete, migrate, or reconcile values between the old and new namespaces.

## Backend Selection

The default backend is local storage. It persists across browser sessions and is suitable for non-sensitive preferences such as UI state, feature-flag opt-ins, or chat history metadata.

Session storage is selected with `backend: 'session'`. It is cleared when the browser tab or session ends and is intended for auth-adjacent values such as bearer tokens, act-as identity, or proxy credentials. Session storage can reduce the lifetime of an exposed value, but it does not protect a value from JavaScript running in the same origin. Sensitive values should still be minimized, scoped, and handled according to the application security model.

```mermaid
flowchart TD
    Options["Adapter Options"] --> Backend{{"backend configured?"}}
    Backend -->|"No"| Local["localStorage"]
    Backend -->|"backend: local"| Local
    Backend -->|"backend: session"| Session["sessionStorage"]
    Local --> Lifetime["Survives browser sessions"]
    Session --> TabLifetime["Ends with tab session"]
```

## Validation and Type Safety

The generic type parameter `T` provides compile-time guidance to consumers, while `validate` provides an optional runtime boundary for untrusted persisted data. Browser storage contains strings and can outlive the code version that wrote them, so the validator is important when the stored shape may change or when the data is used across releases.

A validator should check the fields and value types that the consumer actually relies on. For example:

```typescript
interface PanelPreferences {
  compact: boolean;
}

const panelPreferences = createLocalStorageAdapter<PanelPreferences>({
  key: 'panel-preferences',
  validate: (value): value is PanelPreferences => {
    if (!value || typeof value !== 'object') return false;
    const candidate = value as Partial<PanelPreferences>;
    return typeof candidate.compact === 'boolean';
  },
});
```

The adapter does not provide versioning, migrations, default values, or automatic repair. A feature that needs those behaviors should implement them around the adapter or in its validator and load flow.

## Failure Handling

The implementation treats browser storage as an optional capability:

| Failure condition | Result | Diagnostic behavior |
| --- | --- | --- |
| `window` is unavailable | `load()` returns `null`; writes and clears do nothing | None |
| Backend access throws | Same safe result | None from backend selection |
| Stored JSON cannot be parsed | `load()` returns `null` | `console.warn` with `parse failed` |
| Validation rejects parsed data | `load()` returns `null` | No warning from the adapter |
| Serialization or quota write fails | `save()` returns `void` | `console.warn` with `write failed` |
| Removal fails | `clear()` returns `void` | `console.warn` with `clear failed` |

Warnings include the configured `logTag` and the key resolved at the time of the failure. The caught error is passed as an additional warning argument, which preserves diagnostic details without changing the public API.

## Usage Pattern

A consumer creates one adapter for a logical value and uses the returned interface for all persistence operations:

```typescript
const identityStorage = createLocalStorageAdapter<{ userId: string }>({
  key: 'identity',
  namespace: () => currentPlatformId,
  backend: 'session',
  validate: (value): value is { userId: string } => {
    return Boolean(
      value &&
      typeof value === 'object' &&
      typeof (value as { userId?: unknown }).userId === 'string',
    );
  },
  logTag: '[identity-storage]',
});

identityStorage.save({ userId: 'user-123' });
const identity = identityStorage.load();
identityStorage.clear();
```

The example uses session storage because the value is identity-related. A non-sensitive preference would normally use the default local backend.

## Design Constraints and Operational Guidance

- Use stable base keys that identify one logical value.
- Use namespaces when state must be partitioned by user, tenant, platform, or authentication context.
- Resolve the namespace from current state rather than capturing a value that can become stale.
- Use `validate` for persisted objects whose shape matters after upgrades or account changes.
- Treat `null` from `load()` as “not usable,” not only “key absent.”
- Do not store secrets merely because session storage is selected. Session storage limits lifetime, but it does not provide encryption or XSS isolation.
- Do not assume `save()` succeeded solely because it returned. The adapter intentionally has no acknowledgment channel.
- Avoid storing large payloads because browser quotas vary and serialization is synchronous.
- Use `resolveKey()` in tests to verify namespace partitioning without depending on browser implementation details.

## Testing Considerations

Tests for consumers of the Utils Local Storage Adapter should cover both normal browser behavior and capability failures:

1. A missing key returns `null`.
2. A valid JSON value is parsed and returned.
3. A malformed value returns `null` and warns.
4. A validator rejection returns `null`.
5. A namespace is recomputed for each operation.
6. Local and session backends select the corresponding browser property.
7. Server-side execution does not access `window`.
8. Storage access, write, quota, and removal exceptions do not escape the adapter.
9. `resolveKey()` reflects both namespaced and unnamespaced configurations.

When testing warnings, assert the diagnostic prefix and failure category rather than relying on a browser-specific error message.

## Component Summary

| Component | Responsibility |
| --- | --- |
| `LocalStorageAdapter<T>` | Public operation contract for loading, saving, clearing, and resolving a value. |
| `LocalStorageAdapterOptions<T>` | Configuration contract for keys, namespaces, validation, diagnostics, and backend choice. |
| `WebStorageBackend` | Restricts backend selection to local or session storage. |
| `getStorage()` | Applies the SSR guard and converts storage-access exceptions into an unavailable backend. |
| `createLocalStorageAdapter<T>()` | Captures configuration and returns the operational adapter. |
| `resolveKey()` | Computes the current namespaced key lazily. |

## Summary

The Utils Local Storage Adapter is a defensive boundary around browser Web Storage. It gives Frontend Core features a consistent JSON-based API while making SSR, private browsing, quota failures, malformed persisted data, and changing user or platform namespaces explicit and non-fatal. Its most important policy choice is backend selection: local storage is the default for durable UI state, while session storage is available for values whose lifetime should end with the tab.
