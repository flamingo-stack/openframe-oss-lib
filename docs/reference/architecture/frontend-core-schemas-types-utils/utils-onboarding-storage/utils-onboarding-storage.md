# Utils Onboarding Storage

The Utils Onboarding Storage module provides a small, browser-safe persistence layer for onboarding walkthrough state. It stores completed and skipped step identifiers in `localStorage`, records whether the walkthrough was dismissed, and emits a custom browser event after successful writes so interested UI code can synchronize state across tabs or application surfaces.

The module is implemented in [`onboarding-storage.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/onboarding-storage.ts) and is part of the `@flamingo-stack/openframe-frontend-core` package.

## Purpose and Scope

Utils Onboarding Storage centralizes the lifecycle of a client-side onboarding walkthrough:

- Define the persisted state shape through `OnboardingState`.
- Read state safely in browser and server-rendered environments.
- Persist state as one JSON value under a caller-provided storage key.
- Mark one or more steps complete while removing those steps from the skipped set.
- Mark a step skipped while removing it from the completed set.
- Dismiss, reset, and query walkthrough state.
- Broadcast successful writes through the `localStorageUpdate` custom event.

The module does not define onboarding content, step ordering, UI rendering, user identity, server persistence, expiration, or storage-key conventions. Those responsibilities remain with the consuming application.

## Architecture Overview

Utils Onboarding Storage is a functional adapter around the browser `localStorage` API. Callers provide a key and either a complete state object or a step-oriented operation. The adapter serializes state, handles browser availability, and publishes a synchronization event after a successful save.

```mermaid
flowchart LR
    Consumer["Onboarding UI or Feature"] --> Operations["State Operations"]
    Operations --> Loader["loadOnboardingState"]
    Operations --> Mutator["State Mutation"]
    Mutator --> Saver["saveOnboardingState"]
    Loader --> Storage["Browser localStorage"]
    Saver --> Storage
    Saver --> Event["localStorageUpdate Custom Event"]
    Event --> Listener["Interested Browser Contexts"]
```

### Runtime Boundaries

| Boundary | Behavior |
| --- | --- |
| Browser runtime | Reads and writes `localStorage`; successful saves dispatch `localStorageUpdate`. |
| Server-side rendering or non-browser runtime | Loads return the default state; saves return without writing. |
| Storage failure | The operation catches the exception, logs a warning, and falls back where applicable. |
| Caller | Supplies the storage key, renders the walkthrough, and decides when to call operations. |

## State Model

The public `OnboardingState` interface contains four fields:

| Field | Type | Meaning |
| --- | --- | --- |
| `completedSteps` | `string[]` | Identifiers for steps the user has completed. |
| `skippedSteps` | `string[]` | Identifiers for steps the user has skipped. |
| `dismissed` | `boolean` | Whether the user dismissed the walkthrough. |
| `lastUpdated` | `string` | ISO-formatted timestamp written by state-changing operations. |

The module-level default state starts with empty completed and skipped collections, `dismissed` set to `false`, and a timestamp generated when the module is initialized.

### State Relationships

The step mutation helpers maintain mutual exclusion for the step IDs they change:

- Completing a step adds it to `completedSteps` and removes it from `skippedSteps`.
- Skipping a step adds it to `skippedSteps` and removes it from `completedSteps`.
- Completing multiple steps removes every supplied ID from the skipped collection.
- The mutation helpers deduplicate IDs with `Set`.

Loaded JSON is cast to `OnboardingState` without runtime schema validation. Consumers should therefore treat storage contents as potentially stale or externally modified data.

## Public API

### `OnboardingState`

```typescript
interface OnboardingState {
  completedSteps: string[];
  skippedSteps: string[];
  dismissed: boolean;
  lastUpdated: string;
}
```

The interface is the contract for both the value passed to `saveOnboardingState` and the value returned by loading, mutation, reset, and query-supporting operations.

### `saveOnboardingState`

```typescript
saveOnboardingState(key: string, state: OnboardingState): void
```

Serializes `state` with `JSON.stringify` and writes it to `localStorage` under `key`. After the write succeeds, it dispatches a `CustomEvent` named `localStorageUpdate` on `window`:

```typescript
{
  detail: {
    key: string;
    newValue: string;
  }
}
```

`newValue` is the same JSON representation written to storage. In a non-browser runtime, the function returns immediately. Storage or serialization failures are caught and logged with the `[onboarding-storage]` prefix.

### `loadOnboardingState`

```typescript
loadOnboardingState(key: string): OnboardingState
```

Reads and parses the JSON value stored under `key`. It returns the default state when:

- The function runs without a `window` object.
- No value exists for the key.
- The stored value cannot be parsed.
- Reading storage throws an exception.

A successfully parsed value is returned as-is; loading does not update `lastUpdated` or normalize the arrays.

### `markMultipleComplete`

```typescript
markMultipleComplete(key: string, stepIds: string[]): OnboardingState
```

Loads the current state, adds all supplied IDs to `completedSteps`, removes them from `skippedSteps`, updates `lastUpdated`, saves the result, and returns the new state. Duplicate IDs in the input or existing completed collection are collapsed.

An empty `stepIds` array still produces a save and refreshes `lastUpdated`.

### `markStepComplete`

```typescript
markStepComplete(key: string, stepId: string): OnboardingState
```

Convenience wrapper around `markMultipleComplete(key, [stepId])`.

### `markStepSkipped`

```typescript
markStepSkipped(key: string, stepId: string): OnboardingState
```

Loads the current state, adds `stepId` to `skippedSteps`, removes it from `completedSteps`, updates `lastUpdated`, saves the result, and returns the new state. Existing skipped IDs are deduplicated.

### `dismissOnboarding`

```typescript
dismissOnboarding(key: string): OnboardingState
```

Loads the current state, sets `dismissed` to `true`, updates `lastUpdated`, saves the result, and returns the new state. It does not clear completed or skipped steps.

### `resetOnboardingState`

```typescript
resetOnboardingState(key: string): OnboardingState
```

Creates a new initial state with no completed steps, no skipped steps, `dismissed` set to `false`, and a fresh timestamp. It persists and returns that state. Resetting is the supported way to make a dismissed walkthrough available again.

### `isStepComplete`

```typescript
isStepComplete(key: string, stepId: string): boolean
```

Loads the state and returns whether `stepId` occurs in `completedSteps`.

### `isStepSkipped`

```typescript
isStepSkipped(key: string, stepId: string): boolean
```

Loads the state and returns whether `stepId` occurs in `skippedSteps`.

### `isOnboardingDismissed`

```typescript
isOnboardingDismissed(key: string): boolean
```

Loads the state and returns the value of `dismissed`.

## Write and Synchronization Flow

Every state-changing helper follows the same read, transform, write, and return sequence. The write is one `localStorage.setItem` call, and the browser event is emitted only after that call succeeds.

```mermaid
sequenceDiagram
    participant UI as Onboarding UI
    participant Helper as State Helper
    participant Store as localStorage
    participant Events as Browser Event System
    participant Other as Interested Listener
    UI->>Helper: Request state change with key
    Helper->>Store: Read existing JSON
    Store-->>Helper: Stored value or no value
    Helper->>Helper: Build new state and update timestamp
    Helper->>Store: Write one JSON value
    Store-->>Helper: Write succeeds
    Helper->>Events: Dispatch localStorageUpdate
    Events-->>Other: Deliver key and newValue
    Helper-->>UI: Return new state
```

The custom event is an in-window notification mechanism. Consumers that need cross-document synchronization should register listeners in each relevant browser context and use the event detail to identify the changed key. The storage helper itself does not register listeners or merge incoming events.

## State Transition Flow

The following process describes the decision path used by a typical step query or mutation.

```mermaid
flowchart TD
    Start["Caller supplies storage key"] --> Browser{{"Browser runtime available?"}}
    Browser -->|"No"| Default["Use default state"]
    Browser -->|"Yes"| Read["Read JSON from localStorage"]
    Read --> Present{{"Stored value present and valid?"}}
    Present -->|"No"| Default
    Present -->|"Yes"| Current["Use stored state"]
    Default --> Operation["Apply requested operation"]
    Current --> Operation
    Operation --> Query{{"Read-only query?"}}
    Query -->|"Yes"| Return["Return query result"]
    Query -->|"No"| Write["Serialize and write updated state"]
    Write --> Broadcast["Dispatch localStorageUpdate"]
    Broadcast --> ReturnState["Return updated state"]
```

## Usage Pattern

A consumer normally chooses a stable, feature-specific key and uses the returned state to update its local UI. The key should be scoped so unrelated walkthroughs do not overwrite one another.

```typescript
const storageKey = 'product-onboarding';

const afterCompletion = markStepComplete(storageKey, 'connect-device');

if (afterCompletion.dismissed === false && !isStepComplete(storageKey, 'invite-user')) {
  // Render the next onboarding step.
}

markStepSkipped(storageKey, 'configure-alerts');
dismissOnboarding(storageKey);
resetOnboardingState(storageKey);
```

For an application that needs to react to writes made by another part of the same browser context, the event detail can be inspected directly:

```typescript
window.addEventListener('localStorageUpdate', event => {
  const detail = (event as CustomEvent<{ key: string; newValue: string }>).detail;

  if (detail.key !== 'product-onboarding') return;

  const state = JSON.parse(detail.newValue) as OnboardingState;
  // Reconcile the local view with state.
});
```

## Error Handling and Environment Safety

Utils Onboarding Storage is deliberately non-throwing for its normal storage failure paths:

- `saveOnboardingState` catches JSON serialization and storage-write errors.
- `loadOnboardingState` catches storage-read and JSON-parse errors and returns the default state.
- Server-side calls do not access browser globals.
- A failed save does not prevent the mutation helper from returning the newly constructed in-memory state. Callers that require durable persistence should account for the warning and the possibility that the returned state was not stored.

The module logs warnings rather than exposing an error result. Applications that need telemetry should add it at the consumer boundary or wrap their calls.

## Consistency and Concurrency Considerations

The module uses a single serialized write for each save, which avoids partially written JSON values. However, the read-modify-write helpers are not a distributed transaction: two browser contexts can read the same prior value and then overwrite one another with different updates. Consumers with high-frequency multi-tab writes should coordinate at a higher level or reconcile incoming `localStorageUpdate` notifications.

Because `localStorage` is browser-local and synchronous:

- State is not shared with a server or another device.
- Storage quotas, privacy settings, or disabled storage can prevent persistence.
- The storage key is part of the application contract and should not contain sensitive data.
- A reset removes progress logically by replacing the stored state; it does not remove the storage key.

## Integration Responsibilities

| Responsibility | Owner |
| --- | --- |
| Choose a stable storage key | Consuming feature |
| Define step IDs and their order | Onboarding feature |
| Render completed, skipped, and dismissed states | Onboarding UI |
| Persist state locally | Utils Onboarding Storage |
| React to local updates | Consuming feature |
| Provide server synchronization or account-level persistence | Application or service layer |
| Validate or migrate older stored schemas | Consuming feature |

## Testing Considerations

Tests for consumers or the module should cover:

- Server-side execution where `window` is unavailable.
- Missing storage values returning the default state.
- Malformed JSON returning the default state.
- Completion removing a step from `skippedSteps`.
- Skipping removing a step from `completedSteps`.
- Multiple completion requests deduplicating step IDs.
- Dismissal preserving progress.
- Reset clearing progress and dismissal.
- Successful writes dispatching `localStorageUpdate` with the expected key and serialized value.
- Storage read and write failures producing a warning without crashing the caller.

## Packaging and Consumers

The module is distributed as part of the `@flamingo-stack/openframe-frontend-core` artifact published by OpenFrame OSS Library. The repository ecosystem identifies the OpenFrame OSS Frontend as a downstream consumer of that package. The storage utility therefore forms a browser-side support contract for frontend features, while remaining independent of backend onboarding repositories or service persistence.

## Source Reference

- [Utils Onboarding Storage source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/onboarding-storage.ts)
