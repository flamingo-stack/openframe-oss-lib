# Utils Storage Event

The Utils Storage Event module defines and validates the page-local event contract used to notify browser consumers that a `localStorage` entry has changed. It provides a single trusted decoding boundary between an untyped `CustomEvent` payload and strongly typed application code.

The module is implemented in `openframe-frontend-core/src/utils/storage-event.ts` and publishes the `LocalStorageUpdateDetail` interface together with the `readLocalStorageUpdateDetail` decoder.

## Purpose and Scope

Browser `storage` events do not cover every same-page update scenario, and application code may need to notify multiple React consumers after writing onboarding state or another local-storage value. The Utils Storage Event module standardizes that notification payload.

Its responsibilities are deliberately narrow:

- Define the shape of a `localStorageUpdate` event detail.
- Decode event data supplied through the untyped `CustomEvent.detail` property.
- Reject malformed or untrusted payloads without throwing.
- Normalize a missing `newValue` to `null`, preserving removal semantics.

The module does not write to `localStorage`, dispatch events, subscribe to events, parse serialized application state, or manage React lifecycle behavior. Those concerns remain with the dispatching and listening utilities.

## Module Architecture

The module consists of one data contract and one validation function.

```mermaid
flowchart LR
    EventSource["Page Event Source"] -->|"localStorageUpdate"| Decoder["readLocalStorageUpdateDetail"]
    Decoder -->|"valid detail"| Contract["LocalStorageUpdateDetail"]
    Decoder -->|"invalid detail"| Rejected["null"]
    Contract --> Consumer["Storage-Aware Consumer"]
```

### LocalStorageUpdateDetail

`LocalStorageUpdateDetail` is the public payload contract:

| Property | Type | Meaning |
| --- | --- | --- |
| `key` | `string` | The local-storage key that changed. |
| `newValue` | `string \| null` | The serialized replacement value, or `null` when the key was removed or storage was cleared. |

The value is intentionally serialized. The event contract transports the same representation used by local storage; consumers decide whether and how to deserialize it.

### readLocalStorageUpdateDetail

`readLocalStorageUpdateDetail(event: Event): LocalStorageUpdateDetail | null` is a non-throwing runtime decoder.

It returns a typed object only when:

1. The event exposes a `detail` property.
2. `detail` is a non-null object.
3. `detail.key` exists and is a string.
4. `detail.newValue` is a string, `null`, or `undefined`.

When `newValue` is absent or `undefined`, the function returns `null` for that field. Any other invalid shape returns `null` for the complete decode operation.

## Event Flow

The expected event flow begins in a storage-writing utility and ends in one or more consumers that refresh local state.

```mermaid
sequenceDiagram
    participant Writer as Storage Writer
    participant Page as Page Event Target
    participant Decoder as Event Decoder
    participant Consumer as Storage Consumer

    Writer->>Writer: Serialize the new value
    Writer->>Page: Dispatch localStorageUpdate with key and newValue
    Page->>Consumer: Invoke event listener
    Consumer->>Decoder: Pass the Event object
    Decoder-->>Consumer: Return LocalStorageUpdateDetail or null
    alt payload is valid
        Consumer->>Consumer: Match the storage key
        Consumer->>Consumer: Apply or remove local state
    else payload is invalid
        Consumer->>Consumer: Ignore the event
    end
```

In the current integration described by the source comments:

- `saveOnboardingState` in the onboarding-storage utility is a dispatcher.
- `useLocalStorage` and `useOnboardingState` are listeners.

These utilities remain responsible for deciding when to dispatch, which key to observe, and how to update application state after decoding.

## Validation Pipeline

The decoder treats every event as untrusted input, including events dispatched by unrelated code on the same page. It performs structural checks instead of using a type assertion.

```mermaid
flowchart TD
    Start["Receive Event"] --> HasDetail{{"Has detail property?"}}
    HasDetail -->|"No"| Invalid["Return null"]
    HasDetail -->|"Yes"| ObjectDetail{{"Is detail a non-null object?"}}
    ObjectDetail -->|"No"| Invalid
    ObjectDetail -->|"Yes"| KeyCheck{{"Is key a string?"}}
    KeyCheck -->|"No"| Invalid
    KeyCheck -->|"Yes"| ValueCheck{{"Is newValue string, null, or undefined?"}}
    ValueCheck -->|"No"| Invalid
    ValueCheck -->|"Yes"| Normalize["Normalize undefined to null"]
    Normalize --> Valid["Return typed detail"]
```

### Structural Guarding

The function accepts an `Event`, rather than requiring callers to cast to a particular custom-event type. This supports standard event-listener APIs while keeping the unsafe boundary in one place.

The check for `detail` is property-based. This allows the decoder to safely handle event-like objects and custom events without assuming that the runtime value is a particular browser implementation.

### Key Validation

The `key` field is mandatory and must be a string. An event without a usable storage key cannot be routed to the correct consumer, so it is rejected.

An empty string is still a string and is therefore accepted by the decoder. Whether an empty key is meaningful is left to the caller that owns the storage convention.

### New Value Validation

The `newValue` field represents the serialized value associated with the key:

- A string means the key now has a serialized value.
- `null` means the key was removed or storage was cleared.
- `undefined` is treated as an omitted removal value and normalized to `null`.
- Any other type causes the entire payload to be rejected.

This normalization gives listeners one removal representation instead of requiring them to handle both an absent property and an explicit `null`.

## Integration Model

The module sits between event production and state synchronization.

```mermaid
flowchart TD
    StorageWriter["saveOnboardingState"] --> SerializedValue["Serialized local-storage value"]
    SerializedValue --> EventDispatch["localStorageUpdate CustomEvent"]
    EventDispatch --> LocalStorageHook["useLocalStorage"]
    EventDispatch --> OnboardingHook["useOnboardingState"]
    LocalStorageHook --> Decoder["readLocalStorageUpdateDetail"]
    OnboardingHook --> Decoder
    Decoder --> KeyMatch["Match the observed key"]
    KeyMatch --> StateUpdate["Update or clear consumer state"]
```

The shared decoder prevents each listener from independently inspecting an `any` payload. This has three practical benefits:

- **Consistency:** every listener applies the same acceptance rules.
- **Safety:** malformed page events are ignored rather than causing a listener exception.
- **Maintainability:** changes to the event contract have one validation location.

## Usage Pattern

A listener should decode first, then verify that the event concerns the key it owns, and only then update state.

```typescript
function handleStorageUpdate(event: Event, observedKey: string): void {
  const detail = readLocalStorageUpdateDetail(event);
  if (detail === null || detail.key !== observedKey) return;

  if (detail.newValue === null) {
    // Remove or reset the local state for the observed key.
    return;
  }

  // Deserialize detail.newValue using the consumer's state format.
}
```

The decoder does not deserialize `newValue` because storage formats are consumer-specific. For example, one consumer may store JSON while another may store a scalar string. Keeping deserialization outside this module preserves the generic event contract.

## Error Handling And Trust Boundary

`readLocalStorageUpdateDetail` never throws for malformed input. It returns `null` for all of the following cases:

- The supplied event has no `detail` property.
- `detail` is `null`.
- `detail` is a primitive value such as a string or number.
- `key` is absent or not a string.
- `newValue` is a non-string, non-null value.

Callers should treat `null` as an instruction to ignore the event. They should not attempt to recover by asserting the original payload into `LocalStorageUpdateDetail`.

The decoder validates shape, not meaning. It does not verify that the key exists in storage, that the serialized value can be parsed, or that the event came from a particular dispatcher. Those checks belong to the storage abstraction or state-specific consumer.

## Removal And Clear Semantics

The contract uses `newValue: null` for both removal and clearing behavior. This mirrors the browser storage convention and avoids inventing a second event shape for deletion.

Consumers should be prepared for a valid event whose `newValue` is `null` even when the key was previously present. A null value should normally cause the consumer to remove its cached value or restore its default state.

## Design Characteristics

### Small Public Surface

Only one interface and one decoder are needed to share the event contract. The small API reduces coupling between storage writers and consumers.

### Runtime Validation At The Boundary

TypeScript interfaces disappear at runtime. The decoder restores the safety guarantee at the point where untyped event data enters application code.

### Non-Throwing Behavior

Events are ambient page-level messages. A malformed event should not interrupt rendering, React effects, or unrelated event listeners. Returning `null` makes failure explicit and easy to ignore.

### Consumer-Owned Interpretation

The module validates transport data but does not impose a serialization format or state schema. This allows the same event mechanism to support multiple local-storage consumers.

## Operational Considerations

When adding a new dispatcher or listener:

1. Use the `localStorageUpdate` event name and the `LocalStorageUpdateDetail` shape.
2. Keep `newValue` serialized in the event payload.
3. Call `readLocalStorageUpdateDetail` before reading payload fields.
4. Ignore a `null` decode result.
5. Match the decoded `key` before changing local state.
6. Treat `newValue === null` as removal or clearing.
7. Deserialize non-null values in the consumer that owns the storage schema.

When changing the contract, update the decoder and all dispatchers and listeners together. The function is a shared compatibility boundary for same-page storage synchronization.

## Summary

The Utils Storage Event module provides the typed, validated contract for `localStorageUpdate` events. `LocalStorageUpdateDetail` describes the key and serialized value, while `readLocalStorageUpdateDetail` safely converts untrusted event data into that contract. Dispatching and state-management utilities remain outside the module, allowing the module to focus on reliable event transport and validation.
