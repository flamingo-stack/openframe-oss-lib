# Schemas Meeting Booking

The Schemas Meeting Booking module defines the shared TypeScript wire contracts, form-control vocabulary, validation rules, and booking-context helpers for the meeting scheduler. It is part of the `openframe-frontend-core` library and is implemented in [`openframe-frontend-core/src/schemas/meeting-booking-schema.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/schemas/meeting-booking-schema.ts).

The module is intentionally usable from both browser and server code. The client scheduler uses it to render and validate booking forms, while a host booking route rebuilds the relevant schema from its own fetched meeting metadata before forwarding a request upstream. This makes the module the contract boundary rather than merely a collection of frontend types.

## Responsibilities

The module provides five closely related capabilities:

- **Wire contracts:** Availability, scheduling-directory, host, consent, form-field, and booking-confirmation payloads.
- **Control resolution:** A resilient mapping from HubSpot field metadata to the finite set of controls the native form can render.
- **Schema construction:** Strict and deferred Zod schemas generated per scheduling link.
- **Booking policy helpers:** Email-domain checks, timezone and locale validation, and native-booking fallback decisions.
- **Page context:** A bounded, optional context object that can accompany a booking without becoming a HubSpot form answer.

## Architecture Overview

The module separates upstream metadata from the controls and validators used by the widget. HubSpot's field vocabulary remains open-ended; the renderer's control vocabulary is deliberately closed and derived from `FORM_FIELD_TYPES`.

```mermaid
flowchart LR
    HubSpot["HubSpot meeting metadata"] --> Wire["Meeting wire contracts"]
    Wire --> Resolver["Field control resolver"]
    Resolver --> Normalizer["Normalized form fields"]
    Normalizer --> Registry["FORM_FIELD_TYPES registry"]
    Registry --> ClientSchema["Client validation schema"]
    Registry --> ServerSchema["Server schema rebuild"]
    ClientSchema --> Booking["Booking request"]
    ServerSchema --> Booking
    Booking --> Confirmation["Booking confirmation"]
```

The source file is server-safe and is exposed through its own schema subpath. The design avoids placing the module in a broad barrel because Zod is an optional peer dependency for this vertical, and both browser and server consumers need the same definitions without a client-only banner.

## Public Contract Model

### Availability

`MeetingAvailability` is the sanitized response for a month of bookable times. Its principal fields are:

| Field | Meaning |
| --- | --- |
| `meetingId` | Identifier of the meeting link. |
| `monthOffset` | Month window requested by the scheduler. |
| `hasMore` | Whether another availability window can be requested. |
| `durationsMs` | Offered meeting durations in HubSpot's native milliseconds unit. |
| `slotsByDurationMs` | Epoch-millisecond start times keyed by duration. |
| `formFields` | Questions declared by the link. |
| `legalConsent` | Verbatim consent configuration, or `null` when disabled. |
| `hosts` | Optional display-only host projections. |

Availability deliberately contains no timezone field. Slot starts are absolute epoch-millisecond instants, availability retrieval is UTC-pinned, and timezone conversion is a client presentation concern.

Slots must be whitelist-copied from the upstream `linkAvailability` result. They must not be derived from busy-time data. Host projections also remain display-only and do not expose organizer email addresses or busy-time information.

### Scheduling Directory

`SchedulingLink` describes one directory row. It contains the public booking URL as an escape hatch, an in-application slug, audience purpose, title, description, link kind, display durations in minutes, host projections, and the earliest current-month slot.

`SchedulingLinksPayload` groups links by purpose and records the fetch timestamp. The directory projection is intentionally narrower than upstream organizer metadata.

### Booking Confirmation

`BookingConfirmation` is the sanitized result returned after a successful booking:

- `meetingId`
- `title`
- `startTimeMs`
- `durationMs`

It is the third HubSpot-derived payload exposed to a browser and follows the same whitelist-copy policy as availability and directory responses.

## Form Field Pipeline

A declared `MeetingFormField` preserves the upstream question's name, label, `type`, optional `dataType`, required flag, option values, and optional value-to-label map. `type` and `dataType` are intentionally strings rather than closed unions so a new upstream field type does not make the entire form unusable.

The resolution pipeline is ordered and total:

1. Lower-case the upstream `fieldType`.
2. Treat `checkbox` specially: options produce `multiselect`, while no options produce `checkbox`.
3. Map calculation fields to `display`.
4. Use an explicit field-type mapping when available.
5. Fall back to the HubSpot data type.
6. Fall back to `select` when options exist, otherwise `text`.
7. Degrade an option control without usable options to `text`.

`display` fields are read-only and are not submitted. `unanswerable` fields, such as file uploads, cannot be drawn by the native form. Only a required `unanswerable` field blocks native booking; an optional one is omitted.

```mermaid
flowchart TD
    Raw["Raw MeetingFormField"] --> Special["Special checkbox and calculation rules"]
    Special --> Explicit["Explicit fieldType mapping"]
    Explicit --> DataType["HubSpot dataType fallback"]
    DataType --> Generic["Generic select or text fallback"]
    Generic --> Resolution{{"Drawable control?"}}
    Resolution -->|"Yes"| Normalize["normalizeFormField"]
    Resolution -->|"Display"| OmitDisplay["Omit from native form"]
    Resolution -->|"Unanswerable"| Required{{"Required?"}}
    Required -->|"No"| OmitOptional["Omit optional question"]
    Required -->|"Yes"| HubSpotPage["Use HubSpot booking page"]
    Normalize --> Schema["makeBookingSchema"]
```

The resulting `SupportedMeetingFormField` replaces the upstream type with a supported control type and records the original value in `hubspotType`. `normalizeFormFields` preserves declared order, which keeps the rendered form aligned with the link metadata.

### Supported Controls

`FORM_FIELD_TYPES` is the single registry for native controls. Its keys derive `SupportedFormFieldType` and `SUPPORTED_FORM_FIELD_TYPES`; the same key union can constrain the widget's control table. Adding a control without adding its renderer therefore becomes a compile-time integration problem.

| Control | Wire kind | Validation behavior |
| --- | --- | --- |
| `text` | String | Maximum 1,000 characters. |
| `textarea` | String | Maximum 5,000 characters. |
| `number` | String | Canonical decimal literal, maximum 32 characters. |
| `phone` | String | Phone-shaped punctuation with 5–20 digits. |
| `date` | String | Real `YYYY-MM-DD` date. |
| `select` | String | Must match one declared option. |
| `radio` | String | Must match one declared option. |
| `multiselect` | String | Semicolon-separated values, each declared as an option. |
| `checkbox` | Boolean | Required checkboxes must be `true`; optional ones may be absent. |

All string answers are sent as strings because that is the booking endpoint's wire format. Multiselect values use `;`, and dates use ISO calendar dates. `splitMultiValue` centralizes the multiselect representation.

## Built-In Identity Fields

The booking endpoint expects `firstName`, `lastName`, and `email` at the top level. These fields are not included in a link's declared `formFields`, so `BUILT_IN_BOOKING_FIELDS` models them as first-class declarations and supplies browser hints, placeholders, and required messages.

`identityValidator` derives its rules from that array:

- Names are required and capped at 255 characters.
- Email is required, must satisfy Zod's email validator, and is capped at 255 characters.
- The field-specific required message is emitted before a length error where applicable.

The array is also the source of `BuiltInBookingFieldName`; the union is not restated manually.

## Dynamic Booking Schemas

### Strict Schema

`makeBookingSchema` builds the wire contract for a link's declared fields and consent settings. It requires:

- A non-empty `meetingId`.
- A positive integer `startTimeMs`.
- A positive integer `durationMs`.
- The three identity fields.
- A valid IANA timezone.
- An optional valid BCP-47 locale.
- Required form answers when the link declares them.
- Required legal consents when the link declares required communication checkboxes.

The server must rebuild this schema from the link's own metadata. It must not trust a client-shaped schema or rely only on client-side validation.

### Deferred Schema

`makeDeferredBookingSchema` uses the same fields and rules but allows `startTimeMs`, `durationMs`, and `timezone` to be `null` or absent. This supports a details-first flow in which visitors answer questions before selecting a slot. The parent flow reattaches authoritative slot and timezone values at submission time.

The two public factories share `buildBookingSchema`. Passing the slot validators into that private builder preserves distinct inferred payload types instead of widening strict fields for every consumer.

```mermaid
sequenceDiagram
    participant Visitor
    participant Widget
    participant Host
    participant Upstream as "Meeting provider"
    Visitor->>Widget: Choose link and enter details
    Widget->>Host: Request availability
    Host->>Upstream: Fetch metadata and slots
    Upstream-->>Host: Link metadata and availability
    Host-->>Widget: Sanitized MeetingAvailability
    Widget->>Widget: Resolve fields and build schema
    Visitor->>Widget: Select slot and submit
    Widget->>Host: Booking payload plus optional context
    Host->>Host: Read bot signals and rebuild schema
    Host->>Host: Validate slot, answers, consent, timezone, and locale
    Host->>Upstream: Submit authoritative booking request
    Upstream-->>Host: Booking result
    Host-->>Widget: BookingConfirmation or typed error
```

### Consent Enforcement

`MeetingLegalConsent` is rendered verbatim. The module does not edit, summarize, or reinterpret GDPR-facing copy. Communication consents are keyed by `communicationTypeId`.

The schema derives required consent IDs from the metadata and applies an object-level `superRefine`. This is important because a refinement on an optional response array would otherwise be skipped when the array is omitted. Every required consent must have a matching response with `consented: true`.

### Unknown Keys And Bot Signals

The booking schema is deliberately not strict. Zod's default unknown-key stripping allows host-specific humanity-signal fields to travel beside the form body so the host's bot gate can inspect them first. After parsing, undeclared fields are removed and cannot reach the upstream booking endpoint.

## Timezone, Locale, And Email Policy

`isValidIanaTimezone` first applies a shape check and then asks `Intl.DateTimeFormat` to resolve the zone. This preserves `UTC`, which is a valid zone but is not guaranteed to appear in `Intl.supportedValuesOf('timeZone')`. Unknown zones are rejected rather than coerced.

`isValidBcp47Locale` delegates canonical-locale validation to `Intl.getCanonicalLocales` and rejects malformed values.

`DeniedEmailDomains` is host-owned policy. `emailDomainDenied` extracts and lowercases the domain, then compares it as a whole domain against the configured list. A subdomain does not match its parent domain. `withDeniedEmailDomains` adds the host's message to the email field so the error appears beside the input; it is a UX check, not a replacement for server-side policy enforcement.

## Booking Error Vocabulary

The runtime `MEETING_BOOKING_ERROR_CODES` array is the source of truth for `MeetingBookingErrorCode`. Keeping the array and type coupled ensures the booking hook can validate server responses at runtime.

| Code | Intended recovery behavior |
| --- | --- |
| `SLOT_TAKEN` | Refetch availability and let the visitor choose again. |
| `VALIDATION` | Show field or payload validation feedback. |
| `INVALID_EMAIL` | Ask the visitor to correct the attendee address. |
| `LINK_GONE` | Explain that the scheduling link was deleted upstream. |
| `TEMPORARILY_UNAVAILABLE` | Offer a retry. |
| `MEETING_UNAVAILABLE` | Explain that the daily or provider limit is exhausted; do not treat it as a timer-based retry. |

When adding an error, update the runtime array first. Extending only the TypeScript type would cause deployed runtime validation to coerce the new value to `TEMPORARILY_UNAVAILABLE`.

## Booking Context

`BookingContext` carries visitor-provided page context beside the meeting form. It contains a heading and ordered item lines, for example a list of topics the visitor wants to discuss. It is not a declared HubSpot question and is not sent to the booking provider as an answer.

`BookingContextSlot` describes reserved display space before context exists. It allows the host page to reserve a predictable number of lines and avoid layout shifts during loading or selection.

The context flow is:

1. `hasBookingContext` checks for a non-empty label and at least one non-empty item.
2. `bookingContextFields` returns `{ bookingContext: context }` only when the context is meaningful.
3. The host can call `readBookingContext` to validate and recover the context from a request body.
4. Invalid or absent context becomes `null`.

The server-side bounds are:

- Label: 120 characters maximum.
- Items: 1 to 20 entries.
- Each item: 1 to 400 characters.

```mermaid
flowchart LR
    Page["Host page context"] --> Has["hasBookingContext"]
    Has -->|"Valid"| Add["bookingContextFields"]
    Has -->|"Empty"| None["No context field"]
    Add --> Body["Booking request body"]
    Body --> Read["readBookingContext"]
    Read -->|"Valid"| Note["Host records visitor context"]
    Read -->|"Invalid or absent"| Null["Null context"]
```

## Data And Security Boundaries

The module enforces a narrow browser-facing boundary:

- Availability exposes absolute slots and sanitized form metadata, not organizer data.
- Directory rows expose display projections, not organizer emails or busy-time data.
- Confirmation exposes only the meeting identity, title, start, and duration.
- Legal consent text is copied verbatim so the host cannot accidentally alter compliance language in the widget.
- The server rebuilds schemas using trusted link metadata and strips unknown fields before upstream submission.
- Booking context is validated independently and is recorded by the host rather than submitted as a provider answer.

These rules mean that the TypeScript interfaces describe more than shapes: they document which upstream data is permitted to cross the host-to-browser boundary.

## Operational Flow And Extension Guidelines

When extending the module:

1. Add or update the wire contract only when the corresponding host projection is available and sanitized.
2. For a new native control, add one registry entry to `FORM_FIELD_TYPES`, ensure the widget has a renderer for the derived key, and add validation tests for required and optional values.
3. For a new upstream HubSpot field spelling, prefer an entry in `FIELD_TYPE_CONTROLS` when it improves rendering. Unknown values already fall back safely.
4. Preserve idempotence: a normalized control should resolve to itself when passed through the resolver again.
5. Keep strict and deferred schemas aligned by changing the shared builder rather than duplicating rules.
6. Add runtime error codes to `MEETING_BOOKING_ERROR_CODES`, not only to the derived type.
7. Keep host-owned checks, such as denied email domains, as additional refinements rather than embedding host policy in the shared base schema.
8. Do not expose organizer-derived data through availability, directory, or confirmation types.

## Source And Package Context

The module is published as part of the frontend core package, `@flamingo-stack/openframe-frontend-core`. Consumers should import the meeting-booking schema subpath directly when they need the contracts or validators, especially from server-side booking routes. The source implementation is maintained in the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib).
