# Features Auth

## Overview

The Features Auth module is the reusable authentication experience in the OpenFrame frontend library. It provides controlled React components for account discovery, password authentication, organization creation, SSO provider selection, invitation acceptance, password reset, legal consent, and responsive auth-page composition.

The module is intentionally presentational. Host applications own authentication state, validation, API calls, navigation, tenant discovery, and loading decisions. The components receive values and callbacks through props, render a consistent OpenFrame design, and expose stable layout and interaction contracts.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. Its core component set contains 19 public prop and type contracts, including the `AuthSsoProvider` provider union and `LoginFormTenantMethods` tenant-discovery model.

## Responsibilities

Features Auth is responsible for:

- Rendering responsive authentication shells for standard, compact, and OpenFrame SSO flows.
- Rendering controlled login, organization creation, account completion, SSO join, password reset, and OpenFrame credential forms.
- Presenting generic and tenant-specific SSO providers with consistent labels, icons, disabled states, loading placeholders, and organization tags.
- Deferring validation feedback while a user types and surfacing it after blur or a pause through the shared deferred-error behavior.
- Providing reusable account fields, legal links, terms consent copy, dividers, and back-navigation actions.
- Preserving layout during asynchronous provider, tenant, identity, subtitle, and status resolution with skeleton states.
- Supporting keyboard submission while applying the same disabled and submit gates as the visible buttons.

Features Auth does not perform authentication itself. It does not call an identity provider, persist credentials, validate organization names, resolve tenants, create users, or decide which routes to navigate to.

## Architecture Overview

The module has four layers:

1. **Shells** compose the page-level layout and place forms, tabs, marketing content, branding, and powered-by attribution.
2. **Forms** collect controlled values and expose submit, cancellation, discovery, SSO, and navigation callbacks.
3. **Shared interaction primitives** centralize account fields, provider buttons, legal copy, consent labels, dividers, and back links.
4. **Host integrations** supply state, validation, identity-provider availability, tenant metadata, URLs, loading flags, and side effects.

```mermaid
flowchart LR
    Host["Host application"] --> State["Controlled auth state"]
    Host --> Callbacks["Validation and auth callbacks"]
    State --> Forms["Auth forms"]
    Callbacks --> Forms
    Forms --> Shared["Shared auth primitives"]
    Forms --> Shells["Responsive auth shells"]
    Shared --> Ui["OpenFrame UI primitives"]
    Shells --> Ui
    Forms --> Output["Consistent auth experience"]
    Shells --> Output
```

## Component Families

### Page Shells

- `AuthShellProps` describes the primary two-column auth layout. It places optional tabs and the main form in the left column, renders the benefits panel and powered-by attribution on narrow screens, and shows the benefits panel, wordmark, and attribution in the desktop marketing column.
- `CompactAuthShellProps` describes a top-aligned single-column layout for a card such as `LoginForm`. It includes the wordmark, optional tagline, card content, and bottom attribution without a marketing panel or tabs.
- `SsoAuthShellProps` describes the centered layout for OpenFrame's own SSO screens. It places the wordmark above a centered card and powered-by attribution below it.

The shells share the `of-auth-shell` root hook where appropriate. This lets a host apply safe-area or shell-level styling without coupling to internal form markup.

### Login And Discovery

`LoginFormProps` models the email-first login experience. The form renders an email field, optional primary continuation action, generic SSO providers, optional tenant-specific methods, a long-form notice, and optional legal links.

The login flow separates generic provider discovery from organization-specific methods:

- `ssoProviders` contains providers that can start without a typed organization identity.
- `tenantMethods` describes the organization resolved from the email address.
- `tenantMethods.openframe` enables the built-in OpenFrame credential method.
- `tenantMethods.providers` contains organization-configured providers.
- `ssoEnabledProviders` can leave the full provider list visible while enabling only providers that the host has confirmed.
- `ssoProvidersLoading` preserves provider-button space while discovery is pending.

The form treats Enter as the same action as the visible continuation button when one exists. If no button handler exists, Enter invokes `onEmailEnter`. Repeated keydown events are ignored, and disabled or submit-disabled states prevent the callback.

`LoginFormTenantMethods` makes the organization context visible to the user. Tenant-specific provider buttons can carry an organization tag, preventing a provider configured by an organization from being confused with the generic provider of the same type.

```mermaid
flowchart TD
    Login["Login form"] --> Email["Controlled email field"]
    Email --> Generic["Generic provider options"]
    Email --> Lookup["Host tenant discovery"]
    Lookup --> Tenant["Tenant sign-in methods"]
    Tenant --> BuiltIn["OpenFrame credential option"]
    Tenant --> Configured["Organization-configured providers"]
    Generic --> ProviderButtons["Provider buttons"]
    BuiltIn --> ProviderButtons
    Configured --> ProviderButtons
    ProviderButtons --> HostAuth["Host authentication callback"]
```

### Organization Creation And Account Completion

`CreateOrganizationFormProps` models the Sign Up tab and supports both organization-only and organization-plus-account flows. It renders:

- An optional editable or read-only email field.
- Organization name and domain fields, including an optional domain suffix.
- Optional live email and domain status messages.
- An optional domain content slot for suggestions or availability details.
- Optional personal details and credentials through the four account-field handlers.
- Terms and privacy consent.
- Back and primary submit actions.
- Optional SSO registration alternatives.
- A consumer-provided field slot between the account block and consent.

When all four account handlers are supplied, the form renders `AccountDetailsFields` in paired layout. When they are omitted, the form remains organization-only, which is suitable for SSO paths where the provider supplies the credential.

The email field can be omitted entirely, edited, or displayed read-only. A nullable read-only label supports an identity-loading state in which the label is represented by a skeleton until the host knows which provider asserted the address.

`CompleteAccountFormProps` is the reusable account-completion card for Sign Up and invitation acceptance. It combines optional SSO shortcuts, a labeled divider, shared name and password fields, an extension slot, and optional back and submit actions.

Both forms are controlled and do not validate or submit internally. They apply the same submit gate to button clicks and Enter-key submission.

### OpenFrame Credential Forms

`OpenFrameSsoLoginFormProps` represents login with OpenFrame's own email and password credentials. It includes a forgot-password action, deferred field errors, loading and disabled states, and a two-button action row.

`OpenFrameSsoSignUpFormProps` represents creation of OpenFrame credentials. It combines an email field with the shared account details block and offers a forgot-password action alongside the primary continuation action. The email can be made read-only after a previous verification step.

These forms are designed to be placed inside `SsoAuthShell`, but the shell and form remain independent so a host can compose them differently when needed.

### SSO Join And Invitation Acceptance

`SsoJoinFormProps` is the final consent gate before an SSO identity creates or joins an account. The identity row is read-only because the server-authoritative identity is displayed for confirmation rather than edited. It can show:

- Provider name or email fallback.
- Provider avatar or generated initials.
- Organization name.
- Optional role tags.
- Identity-loading skeletons.
- Terms and privacy consent.
- Back and create-account actions.

The create action remains disabled until terms are accepted. Identity loading disables the row and actions while preserving the card structure.

`NoAccountNoticeProps` is the terminal state for an authenticated identity that has no account on a surface where self-service account creation is not allowed. It presents an explanation and a single back-to-login action.

### Password Reset

`PasswordResetFormProps` collects a new password and confirmation, with cancel, reset, and optional back-to-login actions. On desktop, the host can place `BackToLoginLink` in the `AuthShell` footer. On tablet and mobile, the form can render the same action inside the card.

The form owns no reset-token or navigation logic. The host decides how `onSubmit`, `onCancel`, and `onBackToLogin` affect the authentication flow.

## Shared Primitives

### AccountDetailsFields

`AccountDetailsFieldsProps` centralizes first name, last name, password, and password confirmation fields. It prevents signup and account-completion screens from drifting in validation timing or field behavior.

The `layout` option supports:

- `stacked`, the default, with one field per row.
- `paired`, with names on one row and passwords on another. This pairing is unconditional so the approved narrow-screen layout is preserved instead of depending on a wider framework breakpoint.

Each field uses deferred errors, forwards the disabled state, and forwards the supplied keydown handler.

### SsoProviderButtons

`SsoProviderButtonsProps` renders a vertical set of full-width provider buttons. The supported providers are represented by `AuthSsoProvider`:

- `openframe`
- `google`
- `microsoft`
- `apple`

`PROVIDER_META` maps each provider to its display name and lazily resolved icon. Provider buttons support a shared action prefix, an optional organization tag, an enabled-provider allowlist, a disabled state, and a loading mode.

When providers are loading, the component renders outline-button skeletons. If no provider list is available, it reserves space for `SSO_PROVIDERS_SKELETON_COUNT`, which is three generic sign-in providers. This prevents the form from shifting when discovery completes.

### Legal And Consent Components

- `LabeledDividerProps` renders a centered label between two horizontal rules, commonly separating password or SSO alternatives.
- `LegalLinksProps` renders Terms of Service and Privacy Policy links, with an optional System Status link. It wraps rather than overflowing narrow cards.
- `TermsAgreementLabelProps` renders the shared consent sentence with configurable policy URLs and a configurable suffix.
- `BackToLoginLinkProps` renders the underlined compact action used to return from reset or terminal states.

These components accept URLs from the host. They do not invent destinations or perform navigation beyond delegating to the shared button and policy-link primitives.

### AuthBenefitsPanel

`AuthBenefitsPanelProps` is the presentational marketing panel used by `AuthShell`. It supports an overridable title, description, benefit list, trial duration, learn-more label, learn-more URL, and class name.

When no benefit list is supplied, it derives the default trial benefits from the optional `trialDays` value. When `trialDays` is absent, the panel does not state a trial length. The learn-more action opens the configured destination in a new tab.

## State And Interaction Contracts

### Controlled Values

Every field value is supplied by the consumer and every edit is reported through a callback. This makes the components compatible with React state, form libraries, server actions, and host-specific validation without embedding one state-management strategy.

### Validation Feedback

Forms pass field errors through `useDeferredError`. A field's error is not necessarily shown immediately on every keystroke. The shared behavior allows the host to update validation continuously while the UI waits for blur or a short pause before displaying the message.

Status messages are separate from validation errors. For example, email or domain availability can use a status variant such as `success`, `warning`, or `muted`; a validation error takes precedence over the informational status.

### Disabled And Loading States

The forms distinguish between:

- `disabled`, which disables the form from the host's perspective.
- `loading`, which disables fields while the primary operation is in progress and displays a loading submit button.
- `submitDisabled`, which disables only the primary submit while fields remain editable.
- Provider-specific disabled flags, which can gate SSO choices independently.
- Identity or provider loading, which preserves layout with skeleton content.

Consumers should pass the same business rule to the visible submit and rely on the component's Enter-key handling to apply the same gate. The forms intentionally do not infer validity from field values.

### Keyboard Submission

The account, organization, OpenFrame credential, and password reset forms submit on Enter when fields are active and the submit action is enabled. `LoginForm` uses Enter for the visible continuation action when present, or for the email lookup callback when no continuation button is rendered.

This behavior is callback-based. It does not trigger a native form submission and therefore does not bypass the host's validation or loading policy.

## Responsive Layout And Visual Behavior

The module uses the shared OpenFrame design tokens and UI primitives for borders, surfaces, spacing, typography, buttons, inputs, skeletons, badges, avatars, and icons.

- `AuthShell` becomes a two-column layout at the large breakpoint. Its form column remains scrollable independently of the marketing column.
- On narrow screens, the form, benefits panel, and powered-by attribution are stacked in that order.
- `CompactAuthShell` keeps its card top-aligned so content changes, such as tenant discovery, do not recenter the card unexpectedly.
- `SsoAuthShell` centers the card between the wordmark and powered-by attribution.
- Form cards use a consistent bordered card surface and shared spacing tokens.
- Long legal and status content wraps rather than forcing horizontal overflow.
- Reduced-motion users do not receive the login tenant transition animation.

```mermaid
flowchart TD
    Viewport["Viewport"] --> Narrow["Narrow or tablet"]
    Viewport --> Desktop["Desktop"]
    Narrow --> StandardStack["AuthShell: tabs, form, benefits, attribution"]
    Narrow --> CompactStack["CompactAuthShell: wordmark, tagline, card, attribution"]
    Narrow --> SsoStack["SsoAuthShell: wordmark, card, attribution"]
    Desktop --> StandardSplit["AuthShell: form column and marketing column"]
    Desktop --> StandardFooter["Optional footer pinned in form column"]
    StandardSplit --> Benefits["Benefits panel and wordmark"]
```

## Typical Composition

A host application typically composes the module as follows:

1. Resolve the current route and authentication mode.
2. Maintain controlled field values and validation state.
3. Render a shell appropriate to the flow.
4. Render a form inside the shell.
5. Supply provider availability and loading flags.
6. Handle callbacks by calling the host's authentication, tenant-discovery, invitation, reset, or navigation logic.
7. Update the controlled props as the operation progresses or completes.

```mermaid
sequenceDiagram
    participant User
    participant Form as "Features Auth form"
    participant Host as "Host application"
    participant Identity as "Identity service"

    User->>Form: Enter email or credentials
    Form->>Host: Invoke controlled change callback
    Host->>Identity: Validate or discover identity
    Identity-->>Host: Return status, tenant, or provider methods
    Host-->>Form: Update values, errors, providers, and loading state
    User->>Form: Select a provider or submit
    Form->>Host: Invoke authentication callback
    Host->>Identity: Start authentication operation
    Identity-->>Host: Return success or failure
    Host-->>Form: Update loading, error, or next-flow state
```

## Public Contracts Summary

| Contract | Role |
| --- | --- |
| `AccountDetailsFieldsProps` | Shared name and password field block |
| `AuthBenefitsPanelProps` | Auth marketing and trial-benefits panel |
| `AuthShellProps` | Responsive standard auth page shell |
| `BackToLoginLinkProps` | Compact back-navigation action |
| `CompactAuthShellProps` | Single-column auth shell without marketing content |
| `CompleteAccountFormProps` | Account completion and invitation account form |
| `CreateOrganizationFormProps` | Organization signup and optional account creation form |
| `LabeledDividerProps` | Centered divider label |
| `LegalLinksProps` | Terms, privacy, and optional system-status links |
| `LoginFormProps` | Email-first login and tenant/provider discovery form |
| `LoginFormTenantMethods` | Tenant-specific login-method model |
| `NoAccountNoticeProps` | Terminal no-account state |
| `OpenFrameSsoLoginFormProps` | OpenFrame email-and-password login form |
| `OpenFrameSsoSignUpFormProps` | OpenFrame credential signup form |
| `PasswordResetFormProps` | Password reset form |
| `SsoAuthShellProps` | Centered OpenFrame SSO shell |
| `SsoJoinFormProps` | SSO identity confirmation and consent form |
| `SsoProviderButtonsProps` | Shared SSO provider button list |
| `TermsAgreementLabelProps` | Shared terms-consent label |

## Extension Guidelines

When integrating or extending Features Auth:

- Keep field values and side effects in the host application.
- Prefer existing shared primitives such as `AccountDetailsFields` and `SsoProviderButtons` instead of duplicating field or provider behavior.
- Pass explicit provider lists and loading flags so the form can reserve the correct layout.
- Use `submitDisabled` for incomplete or invalid forms when fields should remain editable.
- Use `disabled` or `loading` when the entire interaction must be locked.
- Provide real policy and status URLs from the host rather than relying on placeholder defaults.
- Keep identity rows read-only when identity data is server-authoritative.
- Preserve the callback gates for Enter-key submission so keyboard and pointer interactions behave consistently.
- Use the supplied slots, labels, and class-name props for deployment-specific additions instead of changing the shared component contract for one host.

## Module Boundaries

Features Auth is a frontend component module. It depends on shared frontend-core UI, layout, icon, loading, and utility primitives, including inputs, buttons, password inputs, policy links, checkboxes, skeletons, avatars, tags, status badges, typography, branding, and deferred-error handling.

It does not directly depend on backend service modules in this repository. Backend authentication, authorization, tenant discovery, organization creation, invitation acceptance, and password reset remain host responsibilities and are represented here only by controlled props and callbacks.

## Distribution

The module is included in the published `@flamingo-stack/openframe-frontend-core` npm package. The repository's ecosystem metadata records the package at version `0.0.108`; downstream consumers may pin a different preview or release version, so hosts should use the version policy of their application when integrating Features Auth.
