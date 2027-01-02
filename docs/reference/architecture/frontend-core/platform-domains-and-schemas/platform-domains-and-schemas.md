# Platform Domains And Schemas

## Purpose

The Platform Domains And Schemas module is the frontend contract layer for platform identity, deployment origins, cross-subdomain cookies, contact forms, and meeting booking. It is published as part of `@flamingo-stack/openframe-frontend-core` and is designed to be shared by browser components, edge middleware, server routes, and host applications.

The module has two complementary responsibilities:

- **Platform-domain resolution:** provide one registry and one set of pure helpers for turning platform keys, URLs, request headers, and deployment metadata into safe origins, hosts, reverse mappings, and cookie domains.
- **Wire-contract validation:** define the TypeScript and Zod contracts used across contact and meeting-booking boundaries, including dynamic HubSpot form fields, consent, booking slots, and sanitized response payloads.

The domain resolver is intentionally environment-aware only at clearly identified boundaries. The schemas are designed so the client can render and validate a form while the server independently rebuilds validation from trusted metadata.

## Architecture Overview

```mermaid
flowchart TD
    Registry["Platform Domain Registry"] --> URLHelpers["URL and Host Helpers"]
    Registry --> ReverseMap["Hostname to Platform Resolver"]
    URLHelpers --> Deployment["Deployment and Request Origins"]
    ReverseMap --> Cookies["Cookie Base Domain Matching"]
    Contact["Contact Schemas"] --> ContactForms["Contact Form Consumers"]
    MeetingTypes["Meeting Booking Wire Types"] --> Scheduler["Meeting Scheduler"]
    MeetingTypes --> BookingRoute["Host Booking Route"]
    FieldRegistry["Form Field Control Registry"] --> MeetingTypes
    FieldRegistry --> Scheduler
    Metadata["Host-Fetched Meeting Metadata"] --> BookingRoute
    Metadata --> Scheduler
    BookingRoute --> HubSpot["HubSpot Booking API"]
```

## Module Components

| Source area | Primary responsibility | Representative contracts and helpers |
| --- | --- | --- |
| `src/platform-domains.ts` | Canonical platform identity and origin handling | `PlatformDomainEntry`, `PLATFORM_DOMAINS`, URL resolution, host parsing, preview detection, cookie-domain matching |
| `src/schemas/contact-schema.ts` | Contact-form constants, validation, and response shape | `ContactApiResponse`, `ContactBaseSchema`, `ContactSchema`, LinkedIn URL validation |
| `src/schemas/meeting-booking-schema.ts` | Meeting-booking wire contracts and dynamic validation | Availability, scheduling links, consent, booking payloads, field-control registry, schema factories, booking context |

The module does not expose a child-module file hierarchy in the supplied component tree. The source files above are therefore documented together here rather than linked to unverified child documents.

## Platform Domain Registry

### Single Source of Truth

`PLATFORM_DOMAINS` is the authoritative registry. Each `PlatformDomainEntry` contains:

- `key`, which is a `PlatformName` or the forward-only `openframe-dashboard` key.
- `defaultUrl`, the load-bearing production URL.
- Optional `siteUrl`, used when pages live on a different host than the product URL.
- `envVar`, the `NEXT_PUBLIC_*_URL` override associated with the platform.
- Optional `aliasHostnames`, which preserve reverse resolution for legacy or secondary hosts.
- Optional `pseudo`, which excludes a forward-only entry from database-style reverse lookup and cookie-domain derivation.

The registry includes the Flamingo hubs, OpenMSP, OpenSec, Flamingo, TMCG, MLG, OpenFrame, and the OpenFrame dashboard pseudo-platform. The `flamingo` entry must precede `universal`: both use the Flamingo production host, and reverse resolution is first-wins.

Two compile-time checks protect the table:

1. Every row must satisfy `PlatformDomainEntry`.
2. Every member of `PlatformName` must have a corresponding registry row.

A module-load self-check additionally verifies the ordering and critical aliases without throwing. This is deliberately non-fatal because the module is imported broadly through shared UI utilities.

### URL Resolution Rules

`getPlatformProductionUrl` resolves an environment override first and falls back to the registry default. Unknown keys fall back to Flamingo. The result is always scheme-qualified through `ensureScheme`, so both full URLs and shared-environment bare hosts are safe for `URL` parsing, CSP construction, and cookie derivation.

`getPlatformCanonicalUrl` is environment-free. It uses `siteUrl` when present, otherwise `defaultUrl`, and removes trailing slashes. It is appropriate for persistent record addresses and links that should identify the production location of a record rather than the current preview deployment.

`getPlatformUrl` distinguishes two environments:

- `current`, the default, uses `NEXT_PUBLIC_DEV_URL` or localhost during development and the registry production URL in production builds.
- `production` always uses the registry production URL.

`getDeploymentUrl` answers a different question: where the currently running application can be reached. Its priority is browser origin, an explicit configured URL, an immutable Vercel preview URL, the production platform URL, and finally the development URL or local port.

```mermaid
flowchart TD
    Start["Resolve Running App Origin"] --> Browser{{"Browser origin available?"}}
    Browser -->|"Yes"| BrowserOrigin["Use window origin"]
    Browser -->|"No"| Configured{{"Configured URL present?"}}
    Configured -->|"Yes"| ConfiguredOrigin["Normalize configured URL"]
    Configured -->|"No"| Preview{{"Vercel preview URL present?"}}
    Preview -->|"Yes"| PreviewOrigin["Use immutable preview URL"]
    Preview -->|"No"| Production{{"Production build?"}}
    Production -->|"Yes"| ProductionOrigin["Use platform production URL"]
    Production -->|"No"| DevelopmentOrigin["Use development URL or localhost"]
```

### Host and Redirect Safety

The host primitives are intentionally centralized:

- `hostOf` parses a URL and returns its lower-case hostname without a port, or `null` for invalid input.
- `expandWwwApex` expands a two-label hostname into its apex and `www` forms.
- `toRegistrableBaseDomain` derives a dotted-cookie-compatible base from the final two labels.
- `getPlatformByHostname` reverse-maps a hostname using registry order and excludes pseudo-platforms.
- `platformOfUrl` returns the platform for an absolute, non-local URL and returns `null` for local or third-party URLs.

`resolveRedirectTarget` accepts relative same-origin paths and explicit HTTP(S) URLs. It rejects protocol-relative or backslash-based targets that resolve to another origin, preventing the shared redirect helper from becoming an open redirect.

`isLocalUrl` recognizes localhost, loopback addresses, `0.0.0.0`, and IPv6 loopback. It returns `false` for malformed values rather than throwing.

### Preview and Cookie Behavior

Preview detection has separate environment and host predicates:

- `isPreviewEnv` checks `VERCEL_ENV`.
- `isProductionEnv` checks whether a supplied environment record identifies a production Vercel deployment.
- `isPreviewHost` requires the dot-bounded `.vercel.app` suffix.

`getPlatformBaseDomains` derives unique base domains from every non-pseudo platform's resolved production host. It emits both dotted and bare forms, preserving cross-hub SSO behavior even when overrides are absent.

`getAllPlatformBaseDomains` is the one intentionally non-pure export. In a browser it preserves three cookie branches:

1. Localhost and private loopback hosts receive no `Domain` attribute.
2. Vercel previews receive `.vercel.app` and `vercel.app` in the compatibility result.
3. Production receives the registry-derived platform base domains.

`isNonCookieableHost` guards localhost, private IPv4 ranges, and Vercel preview hosts. `matchCookieDomain` performs whole-domain matching and always returns the dotted cookie-domain form. Together they prevent invalid public-suffix cookies and avoid leaking cookies to unrelated hosts.

## Contact Schemas

The contact schema file supplies reusable option sets and validation shared by public forms, administrative updates, and external CRM pushes.

### Shared Options and LinkedIn Validation

The exported option constants define the accepted values for company size, referral source, and default help categories. Consumers can use the same constants to build custom controls without duplicating allowed values.

`LinkedInUrlSchema` is the single LinkedIn URL validator. It requires a valid URL and verifies the parsed hostname is exactly `linkedin.com` or a subdomain of it. This rejects deceptive paths such as a URL on another host containing the text `linkedin.com`. Empty strings remain valid for optional form fields.

### ContactBaseSchema and ContactSchema

`ContactBaseSchema` validates the fields shared by contact-style forms:

| Field | Contract |
| --- | --- |
| `name` | Required string, 2 to 255 characters |
| `email` | Required email, 1 to 255 characters |
| `linkedin_url` | Optional LinkedIn URL or empty string |
| `helpCategory` | Required, 1 to 255 characters |
| `message` | Required, 10 to 5,000 characters |
| `rdt_cid` | Optional string |

`ContactSchema` extends the base with optional `companySize` and `referralSource` values. When supplied, both values must come from their exported option sets. Zod's object parsing strips fields not declared by the schema, which is an intentional boundary behavior: form-specific fields must be explicitly added to the relevant extension schema.

`ContactFormData` is inferred from `ContactSchema`, while `ContactApiResponse` describes the result of a contact API call with a required `success` flag and an optional error message.

## Meeting Booking Contracts

The meeting-booking schema file is a server-safe subpath intended for both the client scheduler and a host's server-side booking route. It owns the cross-boundary wire types and validation factory. The server must rebuild the schema from the link's freshly fetched metadata rather than trust a client-shaped schema instance.

### Availability and Directory Payloads

`MeetingAvailability` is the sanitized availability response. It contains the meeting identifier, month pagination state, durations in milliseconds, slot timestamps keyed by duration, dynamic form fields, optional display-only hosts, and legal consent text. Slots are absolute epoch milliseconds, so timezone rendering remains a client concern and the availability payload has no timezone field.

`SchedulingLink` and `SchedulingLinksPayload` represent the directory projection. The payload groups links by purpose and includes a fetch timestamp. A link contains its public escape-hatch URL, in-app slug, title, description, personal or team kind, display durations in minutes, display-only hosts, and the earliest current-month availability. Organizer emails, busy-time data, and other internal metadata are intentionally absent.

`BookingConfirmation` is the whitelist-copied booking result exposed to the browser: meeting ID, title, start time, and duration.

### Dynamic Field Resolution

HubSpot supplies an open-ended vocabulary of field types. The module maps that vocabulary into a closed set of drawable controls using `resolveFormFieldControl`:

1. Recognize an explicit HubSpot field type.
2. Fall back to the HubSpot data type.
3. Use a select control when options exist, otherwise a text control.
4. Treat display-only calculation or HTML fields as `display`.
5. Treat file uploads as `unanswerable`.

The control registry `FORM_FIELD_TYPES` is the single source for supported controls, their wire kind, option behavior, validators, and placeholders. Supported controls are text, textarea, number, phone, date, select, radio, multiselect, and checkbox. `SUPPORTED_FORM_FIELD_TYPES` and `SupportedFormFieldType` derive from that registry, reducing the chance that a type is added to one layer but omitted from another.

`normalizeFormField` resolves raw metadata into a drawable control and removes options from controls that do not use them. `normalizeFormFields` preserves declared order while dropping display-only and unanswerable fields. `blocksNativeBooking` returns true only for a required unanswerable question; optional unanswerable questions do not block native booking.

The field validators enforce the wire formats used by HubSpot:

- Numbers are decimal literals rather than exponent or padded forms.
- Phone values use a permissive shape check with digit-count limits.
- Dates must be real ISO calendar dates in `YYYY-MM-DD` form.
- Multiselect values use HubSpot's semicolon separator.
- Checkbox values are the one boolean wire kind.

### Built-In Identity Fields

`BUILT_IN_BOOKING_FIELDS` declares first name, last name, and email as required text controls. Their labels, browser hints, placeholders, and field-specific error messages are derived from the same registry used by the form. `BuiltInBookingFieldName` is inferred from the declaration array, and `identityValidator` builds the corresponding wire validators.

### Strict and Deferred Booking Schemas

`makeBookingSchema` constructs the strict wire schema. It requires positive integer `startTimeMs` and `durationMs`, a valid IANA timezone, the identity trio, meeting ID, optional locale, dynamic form fields, and legal-consent responses.

`makeDeferredBookingSchema` uses the same builder but permits nullish slot, duration, and timezone values. This supports a details-first flow that collects answers before the visitor selects a slot. The parent flow must attach authoritative slot values before posting.

The shared builder has several important boundary properties:

- Required dynamic fields make the `formFields` object itself required.
- Required communication consents are enforced with an object-level refinement, even when the response array is omitted.
- `locale` is checked with `Intl.getCanonicalLocales`.
- `timezone` is checked by both a shape prefilter and `Intl.DateTimeFormat`, with `UTC` explicitly supported.
- Unknown keys are stripped so humanity-signal fields can be inspected by the host bot gate before validation without reaching HubSpot.

`MeetingBookingPayload` is inferred from the strict schema. `BookingFormValues` is inferred from the deferred schema so form libraries can represent the pre-slot state without widening the strict server payload.

### Error Codes and Recovery

`MEETING_BOOKING_ERROR_CODES` is the runtime allowlist and therefore the source of truth for `MeetingBookingErrorCode`. The codes communicate distinct recovery paths:

| Code | Intended behavior |
| --- | --- |
| `SLOT_TAKEN` | Refetch availability and recover |
| `VALIDATION` | Show field or payload validation errors |
| `INVALID_EMAIL` | Ask the visitor to correct the email address |
| `LINK_GONE` | Treat the upstream scheduling link as deleted |
| `TEMPORARILY_UNAVAILABLE` | Offer a retry |
| `MEETING_UNAVAILABLE` | Explain that the meeting's availability ceiling has been exhausted |

Keeping the runtime array and derived type together prevents a type-only rollout from being silently coerced to a generic error in deployed widgets.

### Consent and Booking Context

`MeetingLegalConsent` carries HubSpot's consent copy verbatim, including processing text, communication checkboxes, privacy text, and legitimate-interest state. The widget must not summarize or rewrite this GDPR-facing content.

`BookingContext` is a host-page summary shown beside the form and recorded by the host separately from the HubSpot booking itself. `hasBookingContext`, `bookingContextFields`, and `readBookingContext` provide the complete lifecycle. The accepted context is bounded by `BOOKING_CONTEXT_LIMITS`, and malformed or absent context returns `null` rather than reaching the booking payload.

`DeniedEmailDomains` allows a host to provide a domain denylist and message. `emailDomainDenied` matches the whole lower-case domain, not a substring. `withDeniedEmailDomains` attaches the host-owned rule to the email field of a deferred booking schema.

## Data Flow

```mermaid
sequenceDiagram
    participant Visitor
    participant Scheduler as "Meeting Scheduler"
    participant Host as "Host API"
    participant HubSpot

    Visitor->>Scheduler: Open scheduling link
    Scheduler->>Host: Request sanitized availability
    Host->>HubSpot: Fetch link metadata and availability
    HubSpot-->>Host: Raw scheduling data
    Host-->>Scheduler: Whitelisted availability and form fields
    Scheduler->>Scheduler: Resolve controls and build schema
    Visitor->>Scheduler: Enter identity, answers, consent, and timezone
    Scheduler->>Host: Submit booking payload
    Host->>Host: Re-fetch metadata and rebuild strict schema
    Host->>HubSpot: Submit validated booking
    HubSpot-->>Host: Booking result
    Host-->>Scheduler: Whitelisted confirmation or typed error
```

## Security and Reliability Invariants

- Platform keys are compile-time anchored to `PlatformName`, and unknown runtime keys use a deterministic Flamingo fallback.
- Environment overrides are read only through the literal-key `ENV_OVERRIDES` object and normalized before URL use.
- Reverse mapping is first-wins and ordering-sensitive; `flamingo` must remain before `universal`.
- Pseudo-platforms never enter reverse lookup or cookie base-domain derivation.
- Redirect targets cannot silently change origin when supplied as relative paths.
- Local and preview hosts avoid production-style cookie domains.
- LinkedIn validation checks the parsed hostname rather than a vulnerable substring.
- Meeting payloads are validated independently on the server from host-fetched metadata.
- HubSpot metadata and responses are whitelist-projected before being exposed to browser code.
- Required consent and required dynamic questions cannot be bypassed by omitting their parent objects.
- Runtime error-code and control registries are the sources from which public TypeScript unions are derived.

## Integration Guidance

Consumers should import only the specific contracts they need. Platform-domain helpers are safe for edge, client, and server contexts except `getAllPlatformBaseDomains`, which intentionally reads browser and environment state. Meeting-booking schemas should be imported through their dedicated subpath so the optional Zod dependency remains isolated from broad client barrels.

For contact forms, use the exported option constants and extend `ContactBaseSchema` for form-specific fields rather than creating parallel LinkedIn, company-size, or referral-source rules. For meeting booking, use the wire types and schema factories, resolve raw fields through the supplied registry, and treat the host server as the final authority for metadata, consent, slot, and attendee validation.

## Published Package Context

The module is part of the published npm artifact `@flamingo-stack/openframe-frontend-core`, version `0.0.108` in the repository ecosystem snapshot. The package is consumed by OpenFrame OSS Frontend through its package preview dependency edge. Because these contracts are public, changes to platform keys, wire fields, runtime error codes, or validation semantics should be treated as cross-repository API changes.
