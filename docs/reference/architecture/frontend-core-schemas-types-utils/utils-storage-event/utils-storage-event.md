# Utils Storage Event

The Utils Storage Event module defines and validates the page-local event contract used to notify listeners that a `localStorage` entry changed. It provides one public interface, `LocalStorageUpdateDetail`, and one decoder, `readLocalStorageUpdateDetail`.

The decoder is intentionally defensive: events dispatched by any code running on the page are treated as untrusted input. Invalid payloads are rejected by returning `null`, and missing `newValue` data is normalized to the removal signal `null`.

## Module Scope

The Utils Storage Event module is a small TypeScript boundary between custom DOM events and application code. It does not write to `localStorage`, register listeners, or dispatch events itself. Instead, it centralizes the payload shape and parsing rules that those operations share.

The implementation is located in [`openframe-frontend-core/src/utils/storage-event.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/storage-event.ts).

## Responsibilities

- Define the `localStorageUpdate` event detail shape.
- Represent the changed storage key as a string.
- Represent the serialized replacement value as a string or `null`.
- Decode an event without throwing for malformed input.
- Reject details that are absent, non-object values, or have an invalid `key` or `newValue`.
- Normalize missing or `undefined` `newValue` values to `null`.
- Provide a single contract for the documented dispatcher and listeners.

The module deliberately does not parse the serialized value. A `newValue` string remains serialized so that the receiving feature can apply the data format appropriate to its storage key.

## Architecture Overview

```mermaid
flowchart LR
    StorageWriter["Storage Writer"] -->|"localStorageUpdate"| EventBoundary["Custom Event Boundary"]
    EventBoundary --> Decoder["readLocalStorageUpdateDetail"]
    Decoder -->|"valid detail"| StorageListener["Storage Listener"]
    Decoder -->|"null"| Ignore["Ignore Invalid Event"]
    StorageWriter -.-> Onboarding["saveOnboardingState"]
    StorageListener -.-> LocalStorageHook["useLocalStorage"]
    StorageListener -.-> OnboardingHook["useOnboardingState"]
```

The documented integration points are:

- **Dispatcher:** `saveOnboardingState` emits the custom event after a storage update.
- **Listeners:** `useLocalStorage` and `useOnboardingState` consume the event through the shared decoder.
- **Boundary:** `readLocalStorageUpdateDetail` converts an untyped DOM event into either a trusted module contract or `null`.

Those integrations are named by the source module comments; their implementation details belong to their respective modules.

## Public API

### `LocalStorageUpdateDetail`

`LocalStorageUpdateDetail` is the payload contract for a `localStorageUpdate` custom event.

| Property | Type | Meaning |
| --- | --- | --- |
| `key` | `string` | The storage key that changed. |
| `newValue` | `string \| null` | The serialized new value. `null` indicates that the key was removed or storage was cleared. |

The interface contains no timestamp, source identifier, parsed value, or operation type. Consumers infer the operation from `newValue`: a string represents a replacement value, while `null` represents removal or clearing.

### `readLocalStorageUpdateDetail`

```typescript
function readLocalStorageUpdateDetail(
  event: Event,
): LocalStorageUpdateDetail | null
```

The function performs the following checks in order:

1. Confirm that the event exposes a `detail` property.
2. Read `detail` as `unknown` rather than trusting the DOM event type.
3. Reject `null`, primitives, and other non-object details.
4. Require `key` to exist and be a string.
5. Treat an absent or `undefined` `newValue` as `null`.
6. Reject non-null, non-undefined `newValue` values that are not strings.
7. Return a newly shaped `LocalStorageUpdateDetail` object.

The function never throws for the invalid input classes described by its contract. Callers can therefore use a null check as the complete validation branch.

## Event Contract

The event name documented by the module is `localStorageUpdate`. Its detail is expected to have the following logical shape:

```typescript
interface LocalStorageUpdateDetail {
  key: string;
  newValue: string | null;
}
```

The event is page-local. It is a custom event contract rather than the browser's native `StorageEvent` contract. This distinction matters because a custom event's `detail` is broadly typed, and a listener registered for a non-standard event name is commonly exposed to a generic `Event` type.

## Validation Flow

```mermaid
flowchart TD
    Start["Receive Event"] --> HasDetail{{"Has detail property?"}}
    HasDetail -->|"No"| Reject["Return null"]
    HasDetail -->|"Yes"| ObjectDetail{{"Is detail a non-null object?"}}
    ObjectDetail -->|"No"| Reject
    ObjectDetail -->|"Yes"| ValidKey{{"Is key a string?"}}
    ValidKey -->|"No"| Reject
    ValidKey -->|"Yes"| ReadValue["Read newValue"]
    ReadValue --> MissingValue{{"Is value absent or undefined?"}}
    MissingValue -->|"Yes"| Normalize["Normalize to null"]
    MissingValue -->|"No"| ValidValue{{"Is value null or a string?"}}
    ValidValue -->|"No"| Reject
    ValidValue -->|"Yes"| ReturnDetail["Return validated detail"]
    Normalize --> ReturnDetail
```

### Accepted Inputs

The decoder accepts details with:

- A string `key` and a string `newValue`.
- A string `key` and `newValue: null`.
- A string `key` with no `newValue` property.
- A string `key` with `newValue: undefined`.

The last two forms are returned with `newValue: null`. This makes an incomplete removal payload equivalent to the explicit removal representation.

### Rejected Inputs

The decoder returns `null` when:

- The event has no `detail` property.
- `detail` is `null`.
- `detail` is a primitive such as a string, number, or boolean.
- `key` is absent or not a string.
- `newValue` is a value other than `null`, `undefined`, or a string.

Extra properties are not rejected. The decoder selects only `key` and `newValue`, which keeps the contract forward-compatible with event producers that attach unrelated metadata.

## Data Flow During an Update

```mermaid
sequenceDiagram
    participant Writer as Storage Writer
    participant Event as Custom Event
    participant Decoder as Event Decoder
    participant Listener as Storage Listener
    Writer->>Event: Dispatch localStorageUpdate with detail
    Event->>Decoder: Deliver Event
    Decoder->>Decoder: Validate key and newValue
    alt Payload is valid
        Decoder-->>Listener: LocalStorageUpdateDetail
        Listener->>Listener: Apply key-specific state update
    else Payload is invalid
        Decoder-->>Listener: null
        Listener->>Listener: Ignore malformed event
    end
```

The listener remains responsible for deciding what to do with a valid key and serialized value. The Utils Storage Event module does not select a storage key, deserialize application state, or trigger a re-render.

## Consumer Guidance

A listener should treat the decoder result as optional data and stop processing when it is `null`:

```typescript
function handleLocalStorageUpdate(event: Event): void {
  const detail = readLocalStorageUpdateDetail(event);
  if (detail === null) return;

  if (detail.newValue === null) {
    // The storage key was removed or cleared.
    return;
  }

  // detail.newValue is serialized and can be decoded by the owning feature.
}
```

Consumers should not:

- Cast `event.detail` directly to `LocalStorageUpdateDetail`.
- Assume every event with the `localStorageUpdate` name came from a trusted dispatcher.
- Parse `newValue` inside this utility's validation step.
- Treat an empty string as removal; only `null` carries that meaning.
- Depend on extra properties that are not part of the public contract.

## Error-Handling Model

The decoder uses a non-throwing rejection model:

| Condition | Result |
| --- | --- |
| Valid string key and valid serialized value | A new `LocalStorageUpdateDetail` object |
| Valid key and explicit `null` value | A detail object with `newValue: null` |
| Valid key and missing or undefined value | A detail object with `newValue: null` |
| Any invalid event or detail shape | `null` |

This model is appropriate for event handling because malformed custom events should not interrupt unrelated page behavior. It also keeps validation at the boundary, before application-specific code consumes the payload.

## Security And Trust Boundary

A custom event is not inherently trustworthy merely because its name matches the expected event name. Any code executing in the page can potentially dispatch an event with that name and an arbitrary `detail` value. The decoder therefore:

- Reads the payload through `unknown`.
- Performs runtime type checks instead of assertions.
- Constructs a fresh result containing only validated fields.
- Avoids invoking methods or parsing attacker-controlled serialized data.

The returned contract validates shape, not semantic content. For example, a string `newValue` may still contain malformed JSON or data that is not valid for the storage key. The owning listener must validate or deserialize that value according to its own feature contract.

## Component Relationships

```mermaid
flowchart TD
    Contract["LocalStorageUpdateDetail"] --> Decoder["readLocalStorageUpdateDetail"]
    Decoder --> OnboardingState["useOnboardingState"]
    Decoder --> LocalStorage["useLocalStorage"]
    SaveState["saveOnboardingState"] --> Contract
    SaveState --> EventName["localStorageUpdate"]
    EventName --> Decoder
```

The module is a shared utility rather than a state-management layer:

- `LocalStorageUpdateDetail` gives producers and consumers a common compile-time shape.
- `readLocalStorageUpdateDetail` gives consumers a common runtime validation path.
- `saveOnboardingState` is identified as the dispatcher in the source comment.
- `useLocalStorage` and `useOnboardingState` are identified as listeners in the source comment.

The module tree also contains a separate local-storage adapter and onboarding-storage utility. Those modules own storage access and onboarding persistence behavior; this module owns only the custom event payload boundary.

## Testing Considerations

Tests for this module should cover both the runtime guard and normalization behavior:

- An ordinary `Event` without `detail` returns `null`.
- A `CustomEvent` with `detail: null` returns `null`.
- Primitive details return `null`.
- Missing or non-string keys return `null`.
- String values are preserved exactly, including the empty string.
- Explicit `null` is preserved as `null`.
- Missing and `undefined` values normalize to `null`.
- Numeric, boolean, object, and array values for `newValue` return `null`.
- Additional detail properties do not affect the result.
- Valid results contain only `key` and normalized `newValue`.

A useful test invariant is that malformed input never causes `readLocalStorageUpdateDetail` to throw.

## Design Summary

Utils Storage Event establishes a narrow, defensive contract for page-local storage update notifications. Its most important design choices are:

1. **Centralized decoding:** listeners do not duplicate ad hoc `any`-based payload checks.
2. **Runtime validation:** TypeScript interfaces alone cannot validate a custom event at runtime.
3. **Explicit removal signal:** `null` consistently represents a removed or cleared storage key.
4. **Serialized-value preservation:** parsing remains with the feature that owns the storage format.
5. **Fail-closed behavior:** invalid events produce `null` and do not throw.

These choices keep storage synchronization lightweight while preventing malformed custom event data from crossing into application state unchecked.
