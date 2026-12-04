# Features Auth

## Overview

The Features Auth module is the reusable authentication UI layer in the OpenFrame frontend core library. It provides controlled React components for organization creation, email-first login, OpenFrame single sign-on, password recovery, invitation or domain-based account joining, and terminal account-state messaging.

The module is intentionally presentational. Host applications own form state, validation, asynchronous discovery, authentication requests, navigation, and error handling. The module owns the visual composition, interaction affordances, loading placeholders, responsive layout, keyboard-submit behavior, and consistent legal and provider presentation.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` npm artifact. The repository ecosystem records the current published artifact version as `0.0.108`; downstream preview consumers can pin a package preview URL independently of the source tree.

## Responsibilities

- Compose responsive authentication shells for full marketing, compact, and OpenFrame SSO experiences.
- Render controlled fields for email, organization, identity, password, and password confirmation.
- Present generic and organization-specific SSO methods for `openframe`, `google`, `microsoft`, and `apple`.
- Keep validation feedback consistent by deferring field errors until blur or the shared deferred-error behavior allows them to surface.
- Preserve layout while provider configuration, tenant discovery, or identity data is loading.
- Expose legal links and terms consent without embedding authentication or policy-fetching logic.
- Support keyboard submission while applying the same disabled and validation gates as visible buttons.

## Architecture Overview

The module has four layers:

1. **Shells** establish page geometry, responsive behavior, branding, and placement of children.
2. **Flow forms** compose fields and actions for a specific authentication journey.
3. **Shared controls** standardize account fields, SSO buttons, dividers, legal copy, and navigation links.
4. **Host-owned orchestration** supplies controlled values, callbacks, provider discovery, validation results, and navigation.

```mermaid
flowchart LR
    Host["Host application"] --> Shells["Auth shells"]
    Shells --> Forms["Flow forms"]
    Forms --> Shared["Shared auth controls"]
    Shared --> UI["Core UI primitives"]
    Forms --> Host
    Host --> Services["Auth, tenant discovery, and navigation services"]
```

## Authentication Flow Model

The components represent several related but distinct flows. `LoginForm` starts with email and can replace generic provider methods with tenant-specific methods after discovery. `CreateOrganizationForm` collects organization data and can optionally collect personal credentials on the same screen. `CompleteAccountForm` handles the common name-and-password completion step for sign-up and invitation flows. The OpenFrame-specific forms handle the provider's own credential screens, while `SsoJoinForm` is the consent gate before a server-side identity becomes an account.

```mermaid
flowchart TD
    Start["Authentication entry"] --> Login["LoginForm"]
    Login -->|"email resolves to organization"| Tenant["Tenant sign-in methods"]
    Login -->|"new organization"| CreateOrg["CreateOrganizationForm"]
    Login -->|"OpenFrame credentials"| OpenLogin["OpenFrameSsoLoginForm"]
    CreateOrg --> Complete["CompleteAccountForm"]
    Tenant --> Join["SsoJoinForm when account creation is required"]
    OpenLogin --> Forgot["PasswordResetForm"]
    CreateOrg --> Complete
    Join --> Done["Host-owned account creation"]
    Complete --> Done
    Forgot --> Done
```

## Shells and Branding

### Auth Shell

`AuthShell` is the primary responsive layout. On large screens it renders a form column and a marketing column side by side. The marketing column contains the OpenFrame wordmark, benefits content, and Flamingo attribution. On narrower screens, the form, benefits panel, and attribution are stacked. Tabs and an optional footer remain host-provided, allowing the same shell to support sign-up, login, reset, and invitation pages.

The root includes the stable `of-auth-shell` class. Hosts can use this hook for safe-area or shell-level adjustments without depending on generated utility classes.

### Compact Auth Shell

`CompactAuthShell` is a single-column layout for a compact login or recovery presentation. It places the OpenFrame wordmark and optional tagline above the supplied card, then pins the compact Flamingo attribution toward the bottom. It has no tabs or marketing benefits panel.

### SSO Auth Shell

`SsoAuthShell` centers a single supplied card between the OpenFrame wordmark and compact Flamingo attribution. It is intended for the OpenFrame identity-provider screens represented by `OpenFrameSsoLoginForm` and `OpenFrameSsoSignUpForm`.

### Branding and Benefits

`OpenFrameWordmark` and `PoweredByFlamingo` centralize product marks and responsive sizing. `AuthBenefitsPanel` is a presentational marketing panel with overridable title, description, benefits, trial length, learn-more label, and URL. If `trialDays` is supplied, its default benefit set can state the trial length; if it is absent, the panel does not invent one.

## Flow Forms

### Login Form

`LoginForm` implements an email-first sign-in surface.

- The email field is controlled by `email` and `onEmailChange`.
- `emailStatus` supports non-error discovery states such as warning, success, or muted information.
- `notice` provides a larger status row for messages that do not fit beneath the field.
- `onSubmitClick` optionally renders a primary button. Without it, `onEmailEnter` can handle Enter as an email lookup action.
- `tenantMethods` renders the resolved organization's OpenFrame and configured provider methods above the generic provider list.
- `ssoEnabledProviders` can selectively unlock generic buttons while the remainder stay visible but disabled.
- `ssoProvidersLoading` preserves the provider block's geometry with skeleton buttons.
- Terms and privacy links render only when both URLs are present.

Enter is ignored while the field is disabled or loading, repeated Enter events are ignored, and a visible submit action applies `submitDisabled` before invoking the callback.

### Create Organization Form

`CreateOrganizationForm` is the organization-registration surface. It always handles organization name, domain, and terms agreement. Email can be omitted for provider flows, rendered as an editable field, or rendered as a read-only asserted address. A domain suffix and a host-supplied domain slot support availability hints and deployment-specific guidance.

Personal account fields are rendered only when all four personal change handlers are supplied. This makes the organization-only and organization-plus-credentials variants a single component contract rather than two drifting implementations. Optional children are inserted between the account block and terms consent.

SSO registration alternatives appear below the primary action when providers are supplied. The host can disable only those alternatives with `ssoDisabled`, while the form's own loading and disabled states still take precedence.

### Complete Account Form

`CompleteAccountForm` is shared by the final sign-up and invitation completion steps. It offers SSO shortcuts above the account fields, then renders the reusable `AccountDetailsFields` block, optional host fields, and paired back and submit actions. The default primary action is `Start Free Trial`, but all prominent copy is configurable.

The form disables fields while either `disabled` or `loading` is active. Enter in any account field uses the same gates as the primary button, preventing an incomplete or disabled form from submitting through the keyboard.

### OpenFrame SSO Forms

`OpenFrameSsoLoginForm` collects email and password for OpenFrame's own identity provider. It provides a forgot-password action beside the primary submit action and uses deferred error display for both fields.

`OpenFrameSsoSignUpForm` adds first name, last name, password, and confirmation fields. Its email field can be locked when an earlier verification step established the address. The shared account field component keeps this flow consistent with organization creation and account completion.

### Password Reset Form

`PasswordResetForm` collects a new password and confirmation, with Cancel and Reset actions. It can render an in-card Back to Login link on narrow screens while allowing `AuthShell` to place the same navigation in its desktop footer. The host supplies the reset request and validation behavior.

### SSO Join Form

`SsoJoinForm` is a consent gate for an asserted identity joining an organization. It deliberately renders the identity as read-only because the server is authoritative for the asserted identity. The row shows the provider picture or initials, display name, organization, and any role tags.

When `identityLoading` or the surrounding loading scope is active, the identity values become type-appropriate skeletons and all actions are disabled. The Create Account action remains unavailable until terms are accepted. The host performs the actual account creation and navigation.

### No Account Notice

`NoAccountNotice` is a terminal state for an authenticated identity that has no account when the current surface must not offer self-service creation. It displays a single explanatory card and a Back to Login action.

## Shared Controls

### Account Details Fields

`AccountDetailsFields` is the shared first name, last name, password, and confirmation block. It accepts controlled values, independent field errors, disabled state, and a shared keyboard handler. The `stacked` layout gives each field its own row; `paired` uses two name fields followed by two password fields in two-column groups.

Every field uses the shared deferred-error hook. Consequently, the same validation message timing is used in organization creation, account completion, and OpenFrame sign-up.

### SSO Provider Buttons

`SsoProviderButtons` maps provider identifiers to display names and lazily loaded marks through `PROVIDER_META`. Supported identifiers are:

- `openframe` — OpenFrame
- `google` — Google
- `microsoft` — Microsoft
- `apple` — Apple

Buttons can be globally disabled, selectively enabled, tagged with the configuring organization, or rendered as loading skeletons. `SSO_PROVIDERS_SKELETON_COUNT` supplies three generic placeholders when a provider list is still being read but has not yet been populated.

### Legal and Navigation Controls

- `LabeledDivider` renders a centered label between two rules for transitions such as “or continue with”.
- `LegalLinks` renders Terms of Service and Privacy Policy links for cards without a consent checkbox.
- `TermsAgreementLabel` supplies shared consent copy and policy links, with a configurable suffix for flows whose final action differs from sign-up.
- `BackToLoginLink` provides a compact underlined navigation action.
- `AuthProvidersList` is a lower-level provider list that accepts provider configuration objects, filters disabled entries, supports vertical or horizontal orientation, and catches asynchronous provider callback failures so a rejected provider action does not escape the list handler.

## State and Interaction Contracts

All major forms use controlled props. A host should keep field values in its own state and pass changes back through the corresponding callbacks. The components do not call APIs, persist credentials, resolve tenants, or navigate.

The main state categories are:

| State | Component behavior | Host responsibility |
| --- | --- | --- |
| Editing | Field changes invoke callbacks | Store values and run validation |
| Deferred validation | Errors surface through shared blur or deferred behavior | Supply current error messages |
| Loading | Fields and actions become inert, with button or provider progress indicators | Start and complete the request |
| Discovery | Status, notice, tenant methods, and provider skeletons update the card without changing the field contract | Resolve the email and provider configuration |
| Consent required | Account creation remains disabled until the checkbox is checked | Record consent and submit it to the server |
| Terminal no-account | Only the return action is offered | Decide when this state is appropriate |

### Keyboard Submission

The account, organization, OpenFrame SSO, and password reset forms submit on Enter only when their fields are not disabled, loading is false, and the primary action is not disabled. `LoginForm` distinguishes between a visible submit button and an email lookup callback. This prevents keyboard behavior from bypassing the visible action's gate.

### Error Priority

For email and domain fields, explicit validation errors take precedence over informational status messages. For provider and identity loading, skeleton content preserves the space where the eventual controls will appear rather than shifting the card as asynchronous data arrives.

## Responsive Design

The module uses design tokens such as `--spacing-system-l`, `--spacing-system-xl`, `--color-accent-primary`, and `--color-text-primary` through the shared UI primitives and utility classes.

- The primary shell becomes a two-column layout at the large-screen breakpoint.
- Benefits and Flamingo attribution move below the form on smaller screens.
- Account names and passwords can be paired without relying on the tablet breakpoint; this keeps the approved paired layout available around the narrow mobile width targeted by the design.
- Form actions remain side by side where the flow requires comparable secondary and primary actions.
- Long consent copy wraps instead of being truncated.
- Provider tags use truncation inside the button so a long organization name does not displace the action label.

## Dependency Relationships

The module composes shared frontend-core capabilities rather than implementing its own primitive controls. Its most important relationships are shown below.

```mermaid
flowchart TD
    AuthShell["AuthShell"] --> AuthBenefits["AuthBenefitsPanel"]
    AuthShell --> Branding["Branding"]
    CompactShell["CompactAuthShell"] --> Branding
    SsoShell["SsoAuthShell"] --> Branding
    CreateOrg["CreateOrganizationForm"] --> AccountFields["AccountDetailsFields"]
    Complete["CompleteAccountForm"] --> AccountFields
    OpenSignup["OpenFrameSsoSignUpForm"] --> AccountFields
    Login["LoginForm"] --> Providers["SsoProviderButtons"]
    CreateOrg --> Providers
    Complete --> Providers
    Join["SsoJoinForm"] --> Terms["TermsAgreementLabel"]
    CreateOrg --> Terms
    Reset["PasswordResetForm"] --> BackLogin["BackToLoginLink"]
    Forms["Auth flow forms"] --> Inputs["Input and PasswordInput"]
    Forms --> Buttons["Button"]
    Forms --> Loading["Loading and skeleton primitives"]
```

## Integration Guidance

1. Choose a shell based on the page composition: use `AuthShell` for the full sign-up or login experience, `CompactAuthShell` for a focused card, and `SsoAuthShell` for OpenFrame identity-provider screens.
2. Keep authentication state and API calls in the host. Pass current values, errors, loading flags, and callbacks into the selected form.
3. Supply provider arrays only after deciding which methods should be visible. Use `ssoProvidersLoading` when the list is not yet known so the card does not collapse.
4. Use `tenantMethods` after email discovery when the organization has its own sign-in configuration. Keep generic providers separate so their meaning remains clear to the user.
5. Pass real policy URLs in production. The form contracts allow optional URLs for flows where policy links are not applicable, but default placeholder URLs should be replaced by the host.
6. Treat `onSubmit`, provider callbacks, and navigation callbacks as asynchronous orchestration boundaries owned by the host, even though the component may show loading based on the supplied flag.

## Accessibility and UX Considerations

The module delegates field labeling, disabled semantics, button semantics, and status presentation to shared UI primitives. It adds meaningful grouping for sign-in methods, a `status` role for long login notices, and inert skeleton regions while asynchronous data is loading. Read-only identity data in `SsoJoinForm` prevents editing a value that the server will not honor, while still giving the user an opportunity to abandon the flow.

Hosts should provide useful error strings, ensure policy URLs are reachable, and retain focus and navigation behavior appropriate to their router when callbacks complete.

## Public Component Inventory

| Component | Primary use |
| --- | --- |
| `AuthShell` | Full responsive auth layout with optional benefits and footer |
| `CompactAuthShell` | Compact single-column auth layout |
| `SsoAuthShell` | Centered OpenFrame SSO layout |
| `AuthBenefitsPanel` | Overridable marketing and trial-benefits panel |
| `OpenFrameWordmark` | OpenFrame logo and wordmark |
| `PoweredByFlamingo` | Flamingo attribution mark |
| `LoginForm` | Email-first login and tenant provider discovery |
| `CreateOrganizationForm` | Organization creation and optional account fields |
| `CompleteAccountForm` | Shared account completion and invitation form |
| `OpenFrameSsoLoginForm` | OpenFrame email and password login |
| `OpenFrameSsoSignUpForm` | OpenFrame credential creation |
| `PasswordResetForm` | New-password and confirmation flow |
| `SsoJoinForm` | Identity review and terms-gated account joining |
| `NoAccountNotice` | No-account terminal state |
| `AccountDetailsFields` | Shared identity and password fields |
| `SsoProviderButtons` | Provider buttons, tags, and loading states |
| `AuthProvidersList` | Configuration-driven provider list |
| `LabeledDivider` | Labeled horizontal separator |
| `LegalLinks` | Terms and privacy footer links |
| `TermsAgreementLabel` | Shared terms-consent label |
| `BackToLoginLink` | Compact return-to-login action |
