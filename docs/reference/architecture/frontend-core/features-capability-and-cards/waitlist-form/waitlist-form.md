# Waitlist Form

The Waitlist Form is a platform-agnostic React component for collecting a prospective user's business email address and optional phone number. It provides the presentation, client-side interaction, bot-signal collection, consent handling, country selection, and form-rescue integration, while the host application supplies registration and API behavior through `onRegister`.

Source: [Waitlist Form implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/waitlist-form.tsx)

## Purpose And Scope

The Waitlist Form provides a reusable registration surface for beta-access or waitlist flows. Its responsibilities are deliberately split between the shared component and its host:

- The component owns field state, validation hints, consent gating, hydration-safe rendering, geo-based country selection, and submission orchestration.
- The host owns authentication context, persistence, registration APIs, server-side validation, and application-specific error handling.
- The component does not submit directly to a registration endpoint. It calls the injected `onRegister` callback.
- The component may call the configured geo-detection endpoint to choose an initial country code.

The primary public contract is `WaitlistFormProps`. It allows the same form to be embedded in different products without coupling the shared library to a particular routing, authentication, or API implementation.

## Architecture Overview

The component sits at the boundary between shared UI primitives and application-specific registration logic. Hooks provide cross-cutting behavior, utility functions normalize or classify input, and the host callback completes the registration.

```mermaid
flowchart TD
    HostApp["Host Application"] -->|"Props and onRegister"| WaitlistForm["Waitlist Form"]
    WaitlistForm -->|"UI composition"| FormControls["Input, Phone Input, Checkbox, Button"]
    WaitlistForm -->|"Client behavior"| SharedHooks["Hydration, Toast, Humanity, Form Rescue Hooks"]
    WaitlistForm -->|"Normalization and warnings"| SharedUtils["Phone and Email Utilities"]
    WaitlistForm -->|"Optional country lookup"| GeoEndpoint["Geo Detection Endpoint"]
    WaitlistForm -->|"Email, phone, signals, rescue"| Registration["Host Registration Handler"]
    Registration --> RegistrationApi["Application Registration API"]
```

### Component Dependencies

The implementation composes the following shared capabilities:

- `useIsHydrated` prevents browser-only behavior from changing the server-rendered markup unexpectedly.
- `useHumanitySignals` supplies an invisible honeypot field and timing or interaction signals for bot detection.
- `useToast` reports client-side validation failures through the shared notification system.
- `useFormRescue` tracks a partially completed form and returns rescue fields during submission.
- `formatPhoneE164` converts the entered phone number and selected country into the phone value passed to the host.
- `hasGenericEmailDomain` identifies personal or generic email domains and drives a warning state.
- `Input`, `PhoneInput`, `CheckboxBlock`, `HoneypotField`, `Button`, `PolicyLink`, and `UnifiedSkeleton` supply the visible and loading UI.
- `OpenframeLogoIcon` provides the submit button icon.

These dependencies are implementation details of the shared component. Consumers should configure behavior through props rather than reaching into the component's internal state.

## Public Contract

`WaitlistFormProps` contains four groups of options.

### Registration And State

| Prop | Type | Default | Purpose |
| --- | --- | --- | --- |
| `onRegister` | `(email, phone?, signals?, rescue?) => Promise<void>` | Required | Receives the normalized registration data and must reject or throw when registration fails. |
| `isSubmitting` | `boolean` | `false` | Disables controls and shows button loading state while registration is in flight. |
| `isSuccess` | `boolean` | `false` | Changes the submit button label to the success label. |
| `defaultEmail` | `string` | `''` | Seeds the email field and can be synchronized when authentication data arrives later. |
| `defaultPhone` | `string` | `''` | Seeds the phone field. |
| `rescue` | `FormRescueDefinition \| null` | `null` | Opts the form into partial-form tracking and completion. |

### Presentation And Labels

| Prop | Type | Default | Purpose |
| --- | --- | --- | --- |
| `id` | `string` | `'waitlist-form'` | Sets the form container ID for anchors or automation. |
| `className` | `string` | None | Adds consumer-provided container classes. |
| `submitLabel` | `string` | `'Get Beta Access'` | Label shown before success. |
| `successLabel` | `string` | `"You're in!"` | Label shown when `isSuccess` is true. |
| `smsCheckboxLabel` | `string` | SMS fallback text | Label for the SMS consent checkbox. |
| `genericEmailHint` | `string` | Work-email warning | Warning shown for a generic email domain. |
| `invalidPhoneHint` | `string` | Invalid phone warning | Warning shown when the phone control reports an invalid number. |
| `consentText` | `string` | SMS disclosure text | Description displayed below the SMS consent label. |

### Geo And Policy Configuration

| Prop | Type | Default | Purpose |
| --- | --- | --- | --- |
| `geoApiUrl` | `string \| null` | `'/api/geo'` | Endpoint used to discover an initial country. Set to `null` to disable geo detection. |
| `termsOfServiceUrl` | `string` | None | Destination for the Terms of Service policy link. |
| `privacyPolicyUrl` | `string` | None | Destination for the Privacy Policy link. |

When either policy URL is omitted, the component passes `'#'` to the corresponding `PolicyLink`. Hosts should provide real policy URLs in production.

## State And Data Flow

The form maintains the email, phone, selected country, SMS consent, phone validity, and consent-error state locally. Registration state and success state remain controlled by the host.

```mermaid
flowchart LR
    EmailInput["Email Input"] --> EmailState["Email State"]
    PhoneInput["Phone Input"] --> PhoneState["Phone State"]
    PhoneInput --> CountryState["Country Code State"]
    ConsentInput["SMS Consent"] --> ConsentState["Consent State"]
    EmailState --> GenericCheck["Generic Domain Check"]
    PhoneState --> PhoneFormat["E.164 Formatting"]
    CountryState --> PhoneFormat
    EmailState --> RescueTrack["Form Rescue Tracking"]
    PhoneState --> RescueTrack
    Submit["Submit"] --> Validation["Required Email and Consent Checks"]
    Validation -->|"Valid"| Register["onRegister"]
    PhoneFormat --> Register
    GenericCheck --> Warning["Advisory Email Warning"]
    Register -->|"Resolved"| RescueComplete["Complete Rescue"]
    Register -->|"Rejected"| HostError["Host Error Handling"]
```

### Email Handling

The email field is initialized from `defaultEmail`. The component also detects a changed default email during rendering, which supports authentication data that becomes available after the first render without showing an intermediate empty field. An empty trimmed email stops submission and produces a destructive toast.

Generic-domain detection is advisory. When `hasGenericEmailDomain(email)` returns true, the input displays `genericEmailHint` with a warning presentation; it does not itself block submission.

### Phone Handling

The phone field is optional. `PhoneInput` controls country selection and reports validation status. When a number is present, the submit path calls `formatPhoneE164(phone, countryCode)` and passes the resulting value to `onRegister`. When the field is empty, the callback receives `undefined` for the phone argument.

A phone validation warning is rendered below the input when the phone control reports an invalid value. The submit handler does not contain a separate `isPhoneInvalid` rejection branch, so the host remains responsible for enforcing any server-side phone validity requirement.

### SMS Consent

SMS consent is required only when the phone field contains non-whitespace content. If a phone number is entered without consent, submission stops and the checkbox displays an error. Clearing the phone or checking the consent box clears that error state.

The disclosure text and policy links are rendered through `CheckboxBlock` and `PolicyLink`. The component does not independently verify the destination URLs.

## Hydration And Geo Detection

The component renders a skeleton until `useIsHydrated` reports that it is running on the client. The skeleton mirrors the main layout with placeholders for the email input, phone controls, disclosure area, and submit button. This prevents client-only behavior, including browser fetches and country detection, from being required during server rendering.

After hydration, the component performs a fetch against `geoApiUrl` unless the prop is `null`. It accepts a response containing a string `country`, checks that the value is present in the runtime country list returned by `getCountries()`, and then updates the country selector. Unsupported, malformed, or failed responses are ignored and the default `US` country remains selected.

```mermaid
stateDiagram-v2
    state "Server or Not Hydrated" as NotHydrated
    state "Interactive Form" as Interactive
    state "Geo Lookup" as GeoLookup
    state "Country Selected" as CountrySelected
    state "Submission In Flight" as Submitting
    state "Completed or Host Controlled Success" as Success

    [*] --> NotHydrated
    NotHydrated --> Interactive: "Hydration completes"
    Interactive --> GeoLookup: "Geo URL is configured"
    Interactive --> CountrySelected: "Geo URL is null"
    GeoLookup --> CountrySelected: "Supported country returned"
    GeoLookup --> CountrySelected: "Failure or unsupported country"
    CountrySelected --> Submitting: "Valid submit prerequisites"
    Submitting --> Success: "onRegister resolves"
    Submitting --> CountrySelected: "onRegister throws"
```

## Submission Process

The submission handler follows this order:

1. It returns immediately when `isSubmitting` is true, preventing duplicate requests while the host reports an active request.
2. It checks for an empty email after trimming whitespace and shows an error toast when required input is missing.
3. It requires SMS consent when the phone field is non-empty.
4. It formats the phone number to E.164 when a phone value exists.
5. It obtains humanity signals and form-rescue fields.
6. It invokes `onRegister(email, finalPhone, signals, rescueFields)`.
7. If the callback resolves, it marks the rescue record complete and resets the humanity signals.
8. If the callback throws, the component catches the error and leaves host-specific error handling in place. It does not show a second generic registration toast.

The Enter key is supported from the email and phone inputs. The key event is prevented from performing a browser default action, and submission is started asynchronously.

```mermaid
sequenceDiagram
    participant User
    participant Form as Waitlist Form
    participant Signals as Humanity Signals
    participant Rescue as Form Rescue
    participant Host as Host Registration Handler

    User->>Form: Enter email, phone, and consent
    User->>Form: Click submit or press Enter
    Form->>Form: Check submitting, email, and consent
    Form->>Signals: Collect honeypot and timing signals
    Form->>Rescue: Collect tracked rescue fields
    Form->>Host: Submit email, E.164 phone, signals, and rescue
    alt Registration succeeds
        Host-->>Form: Resolve
        Form->>Rescue: Mark rescue complete
        Form->>Signals: Reset signals
    else Registration fails
        Host-->>Form: Throw or reject
        Form->>Form: Preserve host-specific error handling
    end
```

## Form Rescue Behavior

Form rescue is opt-in. Without a `rescue` definition, the component does not persist a half-filled form. When enabled:

- `email` and `phone` are tracked as the configured field names.
- Tracking receives the current values as the user edits them.
- The phone value is treated as filled-state information during rescue reporting; the implementation comments explicitly indicate that the phone value does not leave the form early.
- Restored email data is applied only when the current email field is empty.
- On successful registration, `rescue.complete()` closes the tracked draft.
- On failure, completion is not called, allowing the rescue mechanism to retain the unfinished attempt according to its own policy.

The rescue fields returned at submit time are merged into the callback contract so the host can associate the completed registration with the rescued attempt.

## Rendering And Interaction Details

The interactive layout contains four main areas:

1. An invisible honeypot field used by bot-protection logic.
2. A business-email input with a generic-domain warning variant.
3. An optional phone input with country selector and an invalid-number warning.
4. An SMS consent block followed by a right-aligned submit button.

The email and phone controls are disabled while `isSubmitting` is true. The consent checkbox and button are also disabled during submission. The button shows a loading state from the same prop and displays either `submitLabel` or `successLabel` based on `isSuccess`.

The component accepts `className` for container customization and uses `id` for anchor links. Its visual styling is composed from shared design tokens and utility classes, so consumers should prefer these props over duplicating the component's layout.

## Integration Guidance

A host application should provide an `onRegister` function that performs the actual request and treats the callback arguments as untrusted client input. A typical integration should:

- Trim and validate the email on the server.
- Validate the normalized phone value when phone registration is supported.
- Verify humanity signals and the honeypot server-side.
- Apply rate limits and abuse protection independently of the client form.
- Process rescue fields only as correlation metadata, not as proof of user identity.
- Return or throw consistently so the host can update `isSubmitting` and any external error state.
- Pass real Terms of Service and Privacy Policy URLs rather than relying on the fallback `'#'` links.
- Set `geoApiUrl` to `null` when geographic detection is unavailable or not appropriate.

The component's callback supports older callers because both `signals` and `rescue` are optional. New integrations should forward both values so the available bot-protection and form-rescue controls remain effective.

## Failure And Edge Cases

- **Empty email:** Submission is rejected locally with an error toast.
- **Whitespace-only phone:** The phone is treated as absent, and SMS consent is not required.
- **Phone without SMS consent:** Submission is blocked until the checkbox is selected.
- **Generic email domain:** A warning is shown, but submission is not blocked by this component.
- **Invalid phone warning:** The warning is displayed from `PhoneInput`; the host should enforce any hard validity rule.
- **Geo endpoint failure:** The form silently keeps the default `US` country.
- **Unknown geo country:** The response is ignored unless it matches the runtime-supported country list.
- **Duplicate submission:** A submission is ignored while `isSubmitting` is true.
- **Registration failure:** The callback error is caught; the host remains responsible for user-facing registration errors.
- **Late default email:** A newly available non-empty `defaultEmail` is synchronized into the field.
- **Missing policy URLs:** Policy links fall back to `'#'`, which is suitable only as a defensive default.

## Testing Considerations

Tests for the Waitlist Form should verify behavior at the public contract boundary rather than relying on internal state names. Important scenarios include:

- Rendering the hydration skeleton before the client gate opens.
- Rendering the interactive controls after hydration.
- Showing the required-email toast and not calling `onRegister` for empty input.
- Requiring SMS consent only when a phone value is present.
- Passing `undefined` for an empty phone and a formatted value for a populated phone.
- Forwarding humanity signals and rescue fields to `onRegister`.
- Completing rescue and resetting signals only after successful registration.
- Preserving rescue state when registration fails.
- Updating the country from a supported geo response while ignoring malformed responses.
- Preventing duplicate registration while `isSubmitting` is true.
- Supporting submission through the Enter key.
- Synchronizing a late `defaultEmail` without overwriting it with an empty value.
- Showing warning text for generic email domains and invalid phone values without confusing warnings with hard submission failures.

## Design Boundaries

The Waitlist Form is intentionally not a complete registration workflow. It does not own user records, authentication, database persistence, server validation, policy content, or analytics. It is a shared client-side form shell whose stable integration point is `onRegister`.

That boundary keeps product-specific concerns out of the shared frontend library while still providing consistent waitlist UX, accessibility-oriented input behavior, abuse-signal collection, and optional recovery for partially completed forms.
