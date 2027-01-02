# Provider Button

The Provider Button module provides a reusable client-side sign-in button for supported identity providers. It standardizes provider branding, button labeling, loading behavior, event isolation, accessibility state, and error handling across authentication entry points.

The module is implemented in `openframe-frontend-core/src/components/features/provider-button.tsx` and exposes the `ProviderButtonProps` contract together with the `ProviderButton` component.

## Purpose and Scope

Provider Button is a presentation and interaction component. It does not perform authentication itself. Instead, the consuming feature supplies an `onClick` callback that starts the provider-specific sign-in flow.

The component is responsible for:

- Selecting a supported provider from a closed set of provider identifiers.
- Mapping the provider to its user-facing label and icon reference.
- Rendering the shared outline `Button` primitive.
- Preventing the sign-in click from reaching parent controls such as modal backdrops.
- Preventing duplicate activation while disabled or loading.
- Managing loading state internally when the parent does not manage it.
- Supporting externally managed loading state for flows controlled by a parent.
- Reporting rejected sign-in callbacks without leaving the button stuck in an internal loading state.
- Exposing busy and label information to assistive technologies.

Authentication, token exchange, redirect handling, and provider SDK integration remain outside this module and belong to the callback supplied by the consumer.

## Module Architecture

Provider Button sits between an authentication feature and the shared UI and icon-loading infrastructure. The feature owns the sign-in operation, while Provider Button owns the common interaction contract.

```mermaid
flowchart LR
    AuthFeature["Authentication Feature"] -->|"provider and onClick"| ProviderButton["Provider Button"]
    ProviderButton -->|"provider lookup"| ProviderConfig["Provider Configuration"]
    ProviderButton -->|"icon reference"| IconLoader["Icon Loader"]
    ProviderButton -->|"render props and state"| ButtonPrimitive["Shared Button Primitive"]
    ProviderButton -->|"await callback"| SignInFlow["Provider Sign-In Flow"]
    SignInFlow -->|"success or failure"| ProviderButton
```

### External Dependencies

The implementation imports the following runtime or type-level dependencies:

- React `createElement` creates the provider icon element after the icon reference is resolved.
- React `useState` tracks loading that is owned by the component.
- React `MouseEvent` provides the click-event type.
- `requireIcon` resolves the configured icon reference at render time.
- `IconRef` types each icon reference stored in the provider configuration.
- The shared `Button` component supplies the actual button rendering and common styling API.

These dependencies are used as integration points rather than reimplemented by Provider Button. In particular, the component does not contain provider SDK code or duplicate the shared button primitive.

## Public API

### `ProviderButtonProps`

`ProviderButtonProps` is the component input contract.

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `provider` | `'microsoft' \| 'google' \| 'slack' \| 'github' \| 'apple'` | Required | Selects the provider label and icon. |
| `onClick` | `() => Promise<void> \| void` | Required | Starts the provider sign-in flow. It may be synchronous or asynchronous. |
| `disabled` | `boolean` | `false` | Prevents activation when true. |
| `loading` | `boolean` | `false` | Enables externally managed loading behavior when true. |
| `size` | `'default' \| 'medium'` | `'default'` | Selects the shared button size. `medium` is intended for a 40px sign-in window button with a 14px label. |

The provider union is deliberately closed. Adding another provider requires updating the union and the provider configuration together so that every accepted provider has a display label and icon reference.

## Provider Configuration

The private `PROVIDER_CONFIG` record centralizes the visual and textual identity of each supported provider.

| Provider value | Accessible and visible label | Icon reference |
| --- | --- | --- |
| `microsoft` | Continue with Microsoft | `MicrosoftIcon` |
| `google` | Continue with Google | `GoogleLogoClassicIcon` |
| `slack` | Continue with Slack | `SlackIcon` |
| `github` | Continue with GitHub | `GithubClassicIcon` |
| `apple` | Continue with Apple | `AppleClassicIcon` |

The configuration stores icon names as `IconRef` values instead of eagerly importing every mark. The selected icon is resolved only for the provider being rendered, which keeps provider selection in one place and avoids repeating conditional rendering logic.

## Rendering Behavior

Provider Button renders the shared `Button` with these fixed behaviors:

- `type="button"` prevents accidental form submission when the component is placed inside a form.
- `variant="outline"` gives all providers a consistent sign-in presentation.
- `size` is passed through from the component API.
- `leftIcon` contains the resolved provider mark when idle and is `null` while loading.
- `className` makes the button full width, applies the hover background, and switches the cursor between pointer and wait states.
- `aria-label` contains the provider-specific continuation label.
- `disabled` is true when either the caller disables the button or the component is busy.
- `aria-busy` is present only while the sign-in flow is loading.
- The content is either the provider label or `Signing in...`.

The icon is intentionally hidden during loading. This prevents the idle provider mark from competing visually with the loading message and keeps the loading presentation consistent across providers.

## State Model

Provider Button combines two possible sources of loading state:

1. `loading`, supplied by the parent for externally managed operations.
2. `internalLoading`, maintained by the component when the parent does not supply loading management.

The effective state is:

```text
isLoading = loading OR internalLoading
```

When `loading` is true, the component does not update `internalLoading`. This avoids competing state owners and lets the parent determine when the operation has completed. When `loading` is false, the component sets `internalLoading` before awaiting the callback and clears it in `finally`, regardless of whether the callback succeeds or rejects.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> InternalLoading: "click and no external loading"
    Idle --> Blocked: "disabled or loading"
    InternalLoading --> Idle: "callback settles"
    InternalLoading --> InternalLoading: "additional click ignored"
    Blocked --> Idle: "disabled and loading both clear"
```

## Click and Sign-In Flow

The click handler is asynchronous so that synchronous and asynchronous callbacks share the same lifecycle.

```mermaid
sequenceDiagram
    participant User
    participant Button as Provider Button
    participant Consumer as Authentication Feature
    participant Provider as Provider Sign-In Service

    User->>Button: Click provider button
    Button->>Button: Stop propagation and prevent default
    alt Disabled or already loading
        Button-->>User: Ignore activation
    else Ready
        Button->>Button: Start internal loading when needed
        Button->>Consumer: Await onClick callback
        Consumer->>Provider: Start provider sign-in
        alt Sign-in succeeds
            Provider-->>Consumer: Resolve result
            Consumer-->>Button: Resolve callback
        else Sign-in fails
            Provider-->>Consumer: Reject or report failure
            Consumer-->>Button: Reject callback
            Button->>Button: Log provider sign-in error
        end
        Button->>Button: Clear internal loading when internally managed
        Button-->>User: Restore idle presentation
    end
```

### Event Isolation

The handler calls both `stopPropagation()` and `preventDefault()` before checking whether activation should proceed.

- `stopPropagation()` prevents a parent element from interpreting the click, which is important when the button appears inside a modal or a clickable container.
- `preventDefault()` prevents default browser behavior, including accidental form submission or other inherited activation behavior.
- The guards then return early when `disabled` or the effective loading state is true.

Because the guards are evaluated before `onClick`, a disabled or busy Provider Button never starts another sign-in operation.

## Error and Recovery Behavior

The callback is awaited inside a `try`, `catch`, and `finally` sequence.

- Success completes normally and returns the button to its idle presentation when internal loading is used.
- Failure is caught and logged as `<provider> sign-in error:` together with the thrown value.
- The error is not rethrown by Provider Button. Consumers that need user-visible error messaging should handle that concern in the supplied callback or in the surrounding authentication feature.
- The `finally` block clears internal loading even after a rejected callback, so a failed operation does not permanently disable the button.
- When external loading is active, Provider Button does not clear the parent's `loading` state. The parent remains responsible for recovery and retry timing.

## Accessibility and Interaction Contract

Provider Button exposes state and purpose through the shared button element:

- The provider-specific `aria-label` communicates the intended action even if the visible content is replaced with `Signing in...`.
- `aria-busy` communicates that the sign-in operation is in progress. It is omitted when idle rather than being set to a false value.
- The native disabled state blocks keyboard and pointer activation while disabled or loading.
- A real button type is used instead of relying on a default type, reducing unintended form behavior.
- The loading text gives a visible status transition, while removing the icon prevents a stale idle affordance.

The component does not provide a live region, focus restoration, or an error announcement. Those behaviors should be supplied by the owning authentication flow if required by the surrounding experience.

## Integration Pattern

A consumer supplies the provider and an operation that starts the relevant authentication flow. The callback can return immediately or return a promise.

```tsx
<ProviderButton
  provider="google"
  onClick={startGoogleSignIn}
/>
```

For a parent-managed operation, the consumer can pass `loading` and update it from its own request lifecycle.

```tsx
<ProviderButton
  provider="microsoft"
  loading={isMicrosoftSignInPending}
  onClick={startMicrosoftSignIn}
  size="medium"
/>
```

The examples show the component contract only. Provider Button does not prescribe how `startGoogleSignIn` or `startMicrosoftSignIn` obtains credentials, handles redirects, or reports authentication errors.

## Invariants and Design Decisions

The following invariants are important when modifying the module:

1. Every value accepted by `provider` must have a corresponding `PROVIDER_CONFIG` entry.
2. The displayed label and `aria-label` must remain aligned because both use `config.displayName`.
3. Internal loading must only be changed when external `loading` is not controlling the operation.
4. Loading must disable the button to prevent duplicate sign-in requests.
5. The callback must remain awaited so internal loading covers the complete asynchronous operation.
6. Internal loading must be cleared in `finally` so both success and failure recover.
7. Event propagation and default behavior must remain blocked for modal and form embedding scenarios.
8. The button must remain `type="button"` unless its form-submission behavior is intentionally redesigned.
9. Icon resolution should continue to use the configured `IconRef` so provider branding remains centralized.

## Failure Modes and Troubleshooting

| Symptom | Likely cause | Diagnostic focus |
| --- | --- | --- |
| The button stays in `Signing in...` after a failure | The component was changed so internal loading is not cleared in `finally` | Check the `try`/`catch`/`finally` lifecycle. |
| The parent cannot restore the idle state | External `loading` remains true | Inspect the parent operation and its success and failure paths. |
| Clicking the button closes a modal | Event propagation was not stopped or a wrapper handles the click | Check the event handler and parent click behavior. |
| A form submits unexpectedly | The button type was changed or omitted | Keep the rendered button type as `button`. |
| A provider has no icon or label | The provider union and `PROVIDER_CONFIG` are out of sync | Add or update both definitions together. |
| Duplicate sign-in requests occur | The disabled guard or effective loading calculation was bypassed | Confirm that `disabled` receives `disabled || isLoading`. |
| The icon fails to render | The configured icon name is unavailable to the icon loader | Verify the `IconRef` name and icon registry. |

## Extension Guidelines

To add a provider:

1. Add the provider identifier to `ProviderButtonProps['provider']`.
2. Add a `displayName` and valid `IconRef` entry to `PROVIDER_CONFIG`.
3. Confirm that the icon loader recognizes the configured mark.
4. Connect the new provider to a consumer callback that owns its authentication flow.
5. Verify idle, loading, disabled, rejected, and retry behavior.
6. Verify that the provider label is usable as both visible text and accessible name.

To change visual behavior, prefer the shared `Button` API and existing class conventions. Provider Button should continue to own provider-specific configuration and sign-in lifecycle behavior without duplicating generic button implementation.

## Summary

Provider Button is a small but important boundary in the frontend authentication experience. It converts a provider identifier and callback into a consistent, accessible, full-width outline button. Its central design choice is the separation between externally managed loading and internal loading, which allows the same component to support simple sign-in entry points and more complex authentication flows while preventing duplicate activation and stale loading state.
