# Authentication Provider Presentation

## Overview

The Authentication Provider Presentation module exposes the `SSOConfigStatus` contract and the `AuthProvidersList` React component used to present configured single sign-on providers. It is part of the OpenFrame frontend component library, within the authentication-provider feature area.

The component is intentionally presentation-oriented: it receives provider configuration and an authentication callback from its consumer, renders provider buttons, and delegates the actual sign-in flow to the callback. It does not perform OAuth, manage tokens, or determine whether a provider is configured.

Source: [auth-providers-list.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/auth-providers-list.tsx)

## Module Position

Authentication Provider Presentation is a child of the approval-level-and-auth-providers feature grouping in the frontend component library. Its immediate implementation dependency is `ProviderButton`, which is imported from the sibling `provider-button` module in the same feature directory.

```mermaid
flowchart TD
    FeatureGroup["Approval Level And Auth Providers"] --> AuthPresentation["Authentication Provider Presentation"]
    AuthPresentation --> ProviderButton["Provider Button"]
    Consumer["Authentication Surface"] --> AuthPresentation
    AuthPresentation --> Callback["Consumer Authentication Callback"]
```

The module is published as part of the frontend package artifact `@flamingo-stack/openframe-frontend-core`. The repository ecosystem records the package at version `0.0.108`; consumers may resolve a different release or preview build according to their package configuration.

## Responsibilities

The module has four primary responsibilities:

1. Define the shape of an SSO provider status through `SSOConfigStatus`.
2. Hide the provider list when the supplied provider collection is empty.
3. Render enabled providers using the shared `ProviderButton` component.
4. Invoke the consumer-provided asynchronous callback when a provider is selected, while preventing callback failures from escaping the click handler.

The module does not:

- initiate an OAuth or OIDC request;
- validate `clientId` values;
- persist authentication state;
- choose the enabled provider list;
- display provider-specific configuration details; or
- expose an error state through component props.

## Public Contract

### SSOConfigStatus

`SSOConfigStatus` is an exported TypeScript interface describing one provider entry.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `provider` | `string` | Yes | Provider identifier passed to the click callback and used as the React key. |
| `enabled` | `boolean` | Yes | Determines whether the provider receives a rendered button. |
| `clientId` | `string` | No | Optional client identifier metadata. The current presentation component does not render or otherwise consume this field. |

The interface permits arbitrary provider strings, while the rendering call narrows the value to the provider names currently accepted by `ProviderButton`: `microsoft`, `google`, `slack`, `github`, and `apple`. Consumers should therefore supply identifiers supported by that downstream component.

### AuthProvidersList Props

`AuthProvidersListProps` is file-local rather than exported, but its effective API is defined by the component signature.

| Prop | Type | Default | Meaning |
| --- | --- | --- | --- |
| `enabledProviders` | `SSOConfigStatus[]` | None | Provider configuration entries to inspect and render. |
| `onProviderClick` | `(provider: string) => Promise<void>` | None | Consumer-owned asynchronous authentication action. |
| `loading` | `boolean` | `false` | Disables provider buttons and forwards the loading state to each button. |
| `showDivider` | `boolean` | `true` | Controls whether the divider above the provider buttons is rendered. |
| `dividerText` | `string` | `'or'` | Text displayed in the divider. |
| `orientation` | `'vertical' \| 'horizontal'` | `'vertical'` | Selects stacked buttons or a horizontal flex layout. |

## Rendering Behavior

The component follows a small set of deterministic rendering rules:

1. If `enabledProviders` is empty, the component returns `null` and creates no visible markup.
2. If the array is non-empty, the optional divider is rendered according to `showDivider`.
3. Entries are filtered by `provider.enabled` before buttons are created.
4. Each remaining entry produces one `ProviderButton` keyed by its provider identifier.
5. `loading` is passed as both `disabled` and `loading` to every rendered button.
6. The provider identifier is passed to `onProviderClick` only after the corresponding button is clicked.

A non-empty array containing only disabled entries still produces the component wrapper and, when enabled, the divider. The provider button area itself contains no buttons in that case.

```mermaid
flowchart TD
    Start["Receive Provider Configuration"] --> HasEntries{{"Any Entries?"}}
    HasEntries -->|"No"| NoOutput["Return Null"]
    HasEntries -->|"Yes"| DividerCheck{{"Show Divider?"}}
    DividerCheck -->|"Yes"| RenderDivider["Render Divider Text"]
    DividerCheck -->|"No"| FilterProviders["Filter Enabled Providers"]
    RenderDivider --> FilterProviders
    FilterProviders --> EnabledCheck{{"Provider Enabled?"}}
    EnabledCheck -->|"No"| NextProvider["Inspect Next Provider"]
    EnabledCheck -->|"Yes"| RenderButton["Render Provider Button"]
    RenderButton --> NextProvider
    NextProvider --> MoreProviders{{"More Providers?"}}
    MoreProviders -->|"Yes"| EnabledCheck
    MoreProviders -->|"No"| Complete["Finish Rendering"]
```

## Component Interaction

The module keeps authentication orchestration outside the presentation layer. A consumer supplies the provider statuses and a callback. On selection, the component wraps the callback in `handleProviderClick`, awaits it, and logs a provider-specific error if the callback rejects.

```mermaid
sequenceDiagram
    participant Consumer as Authentication Surface
    participant List as AuthProvidersList
    participant Button as ProviderButton
    participant Auth as Authentication Callback

    Consumer->>List: Pass provider statuses and callback
    List->>List: Filter entries where enabled is true
    List->>Button: Render provider button
    Consumer->>Button: Select provider
    Button->>List: Invoke click handler
    List->>Auth: Await onProviderClick(provider)
    alt callback succeeds
        Auth-->>List: Resolve
        List-->>Consumer: Authentication flow continues in consumer
    else callback fails
        Auth-->>List: Reject with error
        List->>List: Log provider-specific error
    end
```

The component catches errors only at the presentation boundary. Because the rejection is logged and not rethrown, a consumer cannot use the component's click promise to observe callback failure through this handler. Error display, retry behavior, and navigation must therefore be implemented by the consumer or by the authentication flow invoked by the callback.

## Layout And Styling

The component uses utility classes and the OpenFrame design tokens already present in the frontend library:

- The outer container uses vertical spacing between the divider and provider area.
- The divider uses a horizontal border and centers the configured text over the line.
- Vertical orientation uses stacked spacing between buttons.
- Horizontal orientation uses a flex row with a small gap.
- Divider text uses secondary text styling and the card background token.

The component does not accept a custom class name or render prop. Consumers customize behavior through props and rely on the shared `ProviderButton` implementation for provider-specific button presentation.

## Loading And Interaction States

When `loading` is `true`, every rendered provider button receives both `disabled={true}` and `loading={true}`. This provides a uniform busy state across all providers and prevents additional provider selections while the consumer's asynchronous operation is in progress.

The component does not manage `loading` internally. A consumer must update the prop around its authentication operation, commonly by storing the state in a parent component. Since the component forwards the same loading state to all buttons, it models a list-wide operation rather than a provider-specific operation.

## Data Flow

```mermaid
flowchart LR
    Configuration["SSO Configuration"] --> Statuses["SSOConfigStatus Array"]
    Statuses --> List["AuthProvidersList"]
    List --> Filter["Enabled Provider Filter"]
    Filter --> Buttons["Provider Buttons"]
    User["User Selection"] --> Buttons
    Buttons --> Handler["Provider Click Handler"]
    Handler --> ConsumerLogic["Consumer Authentication Logic"]
    ConsumerLogic --> Loading["Parent Loading State"]
    Loading --> List
```

The optional `clientId` travels only as part of the input data structure. In the current component it is not forwarded to `ProviderButton` or the callback. Any client identifier lookup or provider-specific configuration must occur outside this module.

## Provider Identifier Considerations

The input interface uses `provider: string` to keep the configuration contract broad. Before rendering, the component asserts that the value belongs to the narrower provider union expected by `ProviderButton`.

This creates an integration responsibility for callers and configuration producers:

- use one of the supported identifiers when passing an enabled provider;
- keep identifier casing consistent;
- avoid treating the optional `clientId` as a substitute for the provider identifier; and
- extend the downstream button contract together with this component if a new provider is introduced.

The current implementation does not validate unsupported provider strings at runtime. An unsupported enabled value reaches `ProviderButton` after the type assertion, so provider additions should be made deliberately across the presentation and button layers.

## Extension And Maintenance Guidance

### Adding A Provider

A new provider requires coordinated changes in the provider-button contract and any configuration source that produces `SSOConfigStatus`. The list component itself already accepts string identifiers, but its type assertion documents the currently supported set and should be updated to prevent the implementation from drifting from the button layer.

### Adding Provider-Specific Metadata

Additional metadata can be added to `SSOConfigStatus`, but it should only be considered part of this module's behavior once it is explicitly consumed. For example, adding a field does not automatically make it available to `ProviderButton` or `onProviderClick`.

### Adding Error Presentation

The current implementation logs callback errors with the provider name. User-facing errors require a new callback, error state, or consumer-managed notification path. Logging behavior alone is not a visible authentication error experience.

### Changing Loading Granularity

The current API represents one list-wide loading state. Supporting independent loading indicators would require a provider-specific state model and corresponding changes to the props and button invocation logic.

## Testing Focus

Tests for this module should verify observable behavior rather than implementation details:

- an empty provider array renders nothing;
- disabled entries do not render buttons;
- enabled entries render one button per provider;
- the default divider and default vertical layout are applied;
- `showDivider={false}` removes the divider;
- custom divider text is displayed;
- horizontal orientation changes the provider container layout;
- loading disables buttons and forwards the loading state;
- clicking a button invokes the callback with the exact provider identifier; and
- a rejected callback is caught and logged without breaking the component render.

Tests should also cover the boundary between the broad `string` provider field and the provider identifiers accepted by `ProviderButton`, especially when configuration is assembled dynamically.

## Operational Summary

Authentication Provider Presentation is a thin, reusable UI boundary for SSO provider selection. It converts provider status data into a responsive list of shared provider buttons, while leaving authentication execution, state ownership, configuration retrieval, and user-facing error handling to its consumer. Its small API makes it suitable for reuse across authentication surfaces, provided callers honor the supported provider identifiers and manage the asynchronous lifecycle externally.
