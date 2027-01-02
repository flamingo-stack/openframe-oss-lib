# Utils Onboarding Storage

The Utils Onboarding Storage module provides a small, browser-safe persistence layer for onboarding walkthrough state. It stores completed and skipped step identifiers, tracks whether the walkthrough was dismissed, and records the most recent update time. The module centralizes state transitions so onboarding consumers can update local storage consistently and receive a custom event for synchronization.

The implementation is part of the published `@flamingo-stack/openframe-frontend-core` package. The source is available in [onboarding-storage.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/onboarding-storage.ts).

## Purpose and Scope

The module is designed for client-side onboarding flows that need to:

- Persist progress between browser sessions.
- Distinguish completed steps from intentionally skipped steps.
- Dismiss and later reset an entire walkthrough.
- Answer step-level and walkthrough-level status questions.
- Avoid browser-global access during server-side rendering.
- Notify application code when this module writes a new value.

It does not provide a remote persistence API, schema migration mechanism, expiration policy, user identity management, or conflict resolution between independent writers. The caller supplies the storage key, so key namespacing remains the caller's responsibility.

## Architecture Overview

The module has one state contract and three logical layers:

1. **State model** — `OnboardingState` defines the persisted JSON shape.
2. **Persistence operations** — `saveOnboardingState` and `loadOnboardingState` perform browser storage access and fallback handling.
3. **State transitions and queries** — completion, skip, dismiss, reset, and predicate functions build on the persistence operations.

```mermaid
flowchart TD
    Consumer["Onboarding Consumer"] --> Transitions["State Transitions"]
    Consumer --> Queries["Status Queries"]
    Transitions --> Loader["loadOnboardingState"]
    Transitions --> Saver["saveOnboardingState"]
    Queries --> Loader
    Loader --> State["OnboardingState"]
    State --> Saver
    Saver --> BrowserStorage["Browser localStorage"]
    Saver --> SyncEvent["localStorageUpdate CustomEvent"]
```

## State Model

`OnboardingState` contains four fields:

| Field | Type | Meaning |
| --- | --- | --- |
| `completedSteps` | `string[]` | Identifiers for steps the user completed. |
| `skippedSteps` | `string[]` | Identifiers for steps the user skipped. |
| `dismissed` | `boolean` | Whether the user dismissed the walkthrough. |
| `lastUpdated` | `string` | ISO timestamp generated when a state transition writes a value. |

The default state is equivalent to a new walkthrough:

```typescript
const defaultState = {
  completedSteps: [],
  skippedSteps: [],
  dismissed: false,
  lastUpdated: "<current ISO timestamp>",
};
```

The module initializes the default timestamp when the module is evaluated. A browser or server-side-rendering fallback therefore returns a default object whose timestamp reflects initialization rather than the time of each individual read.

## Public API

### `OnboardingState`

The exported interface is the persistence contract. Stored values are serialized as JSON and expected to contain the four fields listed above.

### `saveOnboardingState(key, state)`

Writes the supplied state to `localStorage` under `key`.

Behavior:

- Returns immediately when `window` is unavailable, which makes the function safe to call during server-side rendering.
- Serializes the state once for the storage write and event payload.
- Dispatches a `localStorageUpdate` event after a successful write.
- Places the storage and event operations inside a `try` block.
- Logs a warning and suppresses storage failures, such as unavailable or quota-exceeded storage.

The write is atomic at the utility-operation level: callers submit one complete `OnboardingState`, rather than mutating individual storage fields. It is not a transactional lock against concurrent tabs or unrelated writers.

### `loadOnboardingState(key)`

Reads and parses the value stored under `key`.

Behavior:

- Returns the default state during server-side rendering.
- Returns the default state when no value exists.
- Parses the stored JSON as `OnboardingState`.
- Returns the default state and logs a warning when parsing or storage access fails.

The function performs a type assertion after parsing; it does not validate that the decoded object has correctly shaped arrays, a boolean `dismissed` field, or a valid timestamp. Producers should therefore write values through the module's transition functions or otherwise preserve the contract.

### `markMultipleComplete(key, stepIds)`

Marks several steps as complete in one update.

The transition:

- Preserves all unrelated state fields.
- Adds the supplied identifiers to `completedSteps`.
- Removes duplicate completed identifiers with `Set`.
- Removes every supplied identifier from `skippedSteps`.
- Updates `lastUpdated`.
- Persists and returns the resulting state.

This operation makes completion take precedence over a previous skip for the same step.

### `markStepComplete(key, stepId)`

Convenience wrapper around `markMultipleComplete` for one step identifier. It inherits the same deduplication, skip removal, timestamp, persistence, and return behavior.

### `markStepSkipped(key, stepId)`

Marks one step as skipped.

The transition:

- Adds the identifier to `skippedSteps` without duplicates.
- Removes the identifier from `completedSteps`.
- Preserves other state fields.
- Updates `lastUpdated`.
- Persists and returns the resulting state.

Skipping therefore takes precedence over a prior completion for the same identifier.

### `dismissOnboarding(key)`

Sets `dismissed` to `true`, updates `lastUpdated`, persists the state, and returns the new state. It does not clear completed or skipped steps, so a later consumer can preserve progress if the walkthrough is shown again by another mechanism.

### `resetOnboardingState(key)`

Replaces the current value with a fresh walkthrough state:

- `completedSteps` becomes empty.
- `skippedSteps` becomes empty.
- `dismissed` becomes `false`.
- `lastUpdated` receives a new ISO timestamp.

The new state is persisted and returned. Reset is the operation that brings a dismissed walkthrough back to its initial state.

### `isStepComplete(key, stepId)`

Loads the state and returns whether `stepId` occurs in `completedSteps`.

### `isStepSkipped(key, stepId)`

Loads the state and returns whether `stepId` occurs in `skippedSteps`.

### `isOnboardingDismissed(key)`

Loads the state and returns the value of `dismissed`.

## Write Flow

All mutating helpers follow the same read, transform, write, and return sequence. The multi-step operation performs one save after constructing the complete state, so observers receive one update for the transition.

```mermaid
sequenceDiagram
    participant Consumer as Onboarding Consumer
    participant Transition as State Transition
    participant Storage as localStorage
    participant Window as Browser Window
    Consumer->>Transition: Request onboarding update
    Transition->>Storage: Read state by key
    Storage-->>Transition: JSON value or missing value
    Transition->>Transition: Build complete next state
    Transition->>Storage: Write serialized next state
    Transition->>Window: Dispatch localStorageUpdate
    Transition-->>Consumer: Return next state
```

## State Transition Rules

The transition rules keep the two step collections mutually exclusive for any identifier touched by a helper:

```mermaid
flowchart TD
    Start["Existing OnboardingState"] --> Decision{{"Requested transition"}}
    Decision -->|"Complete steps"| Complete["Add to completedSteps and remove from skippedSteps"]
    Decision -->|"Skip step"| Skip["Add to skippedSteps and remove from completedSteps"]
    Decision -->|"Dismiss"| Dismiss["Set dismissed to true"]
    Decision -->|"Reset"| Reset["Clear both step lists and set dismissed to false"]
    Complete --> Timestamp["Set lastUpdated"]
    Skip --> Timestamp
    Dismiss --> Timestamp
    Reset --> Timestamp
    Timestamp --> Persist["Persist complete state"]
    Persist --> Return["Return new state"]
```

The module does not globally reconcile pre-existing invalid data. For example, if a value loaded from storage already contains the same identifier in both arrays, a read-only predicate simply checks its corresponding array. A subsequent completion or skip operation resolves the conflict for the identifiers it changes.

## Cross-Tab and Same-Page Synchronization

After a successful save, the module dispatches a browser `CustomEvent` named `localStorageUpdate` on `window`. Its detail payload has this shape:

```typescript
type LocalStorageUpdateDetail = {
  key: string;
  newValue: string;
};
```

`newValue` is the JSON string written to storage. Consumers that subscribe to this event can filter by `detail.key`, parse `detail.newValue`, and refresh local UI state.

The event is explicitly dispatched by this module and is therefore useful for same-page listeners. It should not be confused with the browser's native `storage` event, which has different dispatch behavior and normally communicates changes to other documents. Applications that need robust multi-tab synchronization should define how this custom event and native storage notifications coexist.

## Browser and Server-Side Rendering Behavior

The module guards browser access with `typeof window === 'undefined'`:

- On the server, saves are no-ops.
- On the server, loads return the default state.
- On the client, storage access proceeds through the browser's `localStorage` object.

Because the key is caller-provided and no key is hard-coded, the module can support multiple independent walkthroughs in one origin. Each walkthrough should use a stable, suitably namespaced key.

## Error Handling and Degraded Behavior

Storage failures are intentionally non-fatal:

- Save failures produce a warning prefixed with `[onboarding-storage]` and do not throw to the caller.
- Load or JSON parsing failures produce a warning with the same prefix and return the default state.
- A save that fails before completion does not dispatch the custom update event.
- A load fallback does not automatically repair or overwrite malformed stored data.

This design favors keeping the onboarding UI usable when persistence is unavailable, private browsing restrictions apply, storage is full, or stored JSON has been corrupted.

## Operational Considerations

### Key Management

The caller controls the storage key. Use a stable key that is unique to the walkthrough and, where needed, scoped to the current product, tenant, or user. Do not place secrets or sensitive information in the state because browser local storage is not an encrypted store.

### Step Identifiers

Step identifiers are opaque strings to this module. Consumers should use stable identifiers rather than display labels, because changing a label should not unintentionally reset progress. The module does not trim, normalize, or otherwise transform identifiers.

### Ordering and Duplicates

Completed and skipped arrays preserve their existing order and append newly encountered identifiers. `Set` removes duplicates while retaining the first occurrence order. The module does not sort steps; presentation order belongs to the onboarding consumer.

### Freshness

Every mutating helper sets `lastUpdated` using `new Date().toISOString()`. Read-only queries do not modify the state or timestamp. The timestamp is informational and is not used by the module for conflict resolution.

## Example Usage

The following example demonstrates a complete walkthrough lifecycle. The storage key is intentionally application-specific and should be chosen by the consuming application.

```typescript
import {
  dismissOnboarding,
  isStepComplete,
  loadOnboardingState,
  markMultipleComplete,
  markStepSkipped,
  resetOnboardingState,
} from "@flamingo-stack/openframe-frontend-core";

const storageKey = "openframe:example:onboarding";

markMultipleComplete(storageKey, ["welcome", "connect-device"]);
markStepSkipped(storageKey, "invite-team");

if (isStepComplete(storageKey, "welcome")) {
  console.log("Welcome step is complete");
}

dismissOnboarding(storageKey);
const persisted = loadOnboardingState(storageKey);
console.log(persisted.dismissed);

resetOnboardingState(storageKey);
```

## Testing Guidance

Tests for this module should cover the following observable behavior:

- Server-side calls do not access browser globals.
- Missing keys return a default state.
- Valid JSON is returned as an `OnboardingState`.
- Malformed JSON falls back to the default state and logs a warning.
- Save writes one serialized value under the requested key.
- Successful saves dispatch `localStorageUpdate` with the key and serialized value.
- Completion deduplicates identifiers and removes them from skipped steps.
- Skipping deduplicates identifiers and removes them from completed steps.
- Dismiss preserves step arrays while setting `dismissed`.
- Reset clears progress and undismisses the walkthrough.
- Query helpers reflect the persisted arrays and dismissal flag.
- Storage exceptions are contained rather than propagated.

A test environment should provide a controllable `window`, `localStorage`, `CustomEvent`, and clock where timestamp assertions are required.

## Design Summary

Utils Onboarding Storage is intentionally a thin persistence utility rather than a full onboarding engine. Its central guarantees are a stable state shape, complete-state writes for mutations, mutually exclusive updates for touched steps, browser-safe fallbacks, and an explicit notification after successful writes. Walkthrough ordering, rendering, user identity, synchronization policy, and server persistence remain responsibilities of the consuming application.
