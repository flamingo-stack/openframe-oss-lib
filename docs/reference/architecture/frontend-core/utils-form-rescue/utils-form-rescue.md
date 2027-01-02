# Utils Form Rescue

The Utils Form Rescue module defines the shared contract for preserving partially completed public forms. It provides form registration, payload sanitization, progress calculation, lifecycle vocabulary, resume-token validation, and privacy-safe analytics helpers.

The module is intentionally pure and server-safe. Browser code and a host draft endpoint can import the same rules, so the data accepted by the client is filtered again before storage. The implementation is in [`form-rescue.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/form-rescue.ts).

## Purpose and Scope

Utils Form Rescue supports a two-sided rescue flow:

- A browser identifies a registered form and periodically sends bounded progress.
- A host validates the attempt, form identity, field names, values, path, attribution data, and optional resume token.
- The host can return only allowlisted values when a visitor resumes a draft.
- Analytics receives event names, identifiers, field names, and percentages, but never form values.
- A successful submission carries reserved rescue keys so the matching draft can be closed.

The module does not provide persistence, scheduling, alert delivery, or a browser hook implementation. Those responsibilities belong to the host and to consumers such as the browser form-rescue integration.

## Architecture Overview

```mermaid
flowchart LR
    Form["Public Form"] --> Registry["Form Registry"]
    Form --> Browser["Browser Draft Client"]
    Browser --> Filter["Shared Sanitization Rules"]
    Filter --> DraftEndpoint["Host Draft Endpoint"]
    DraftEndpoint --> ServerFilter["Server Revalidation"]
    ServerFilter --> Storage["Draft Storage"]
    Browser --> Analytics["Privacy Safe Analytics"]
    Storage --> Resume["Resume Response"]
    Resume --> Form
    Form --> Submit["Submission Body"]
    Submit --> Close["Draft Closure"]
```

The shared sanitization rules are the module's central architectural boundary. The browser may reduce a payload for efficiency, but the host must treat every request as untrusted and run the same filtering logic before storing it.

## Form Registration

A rescuable form is represented by `FormRescueDefinition`:

- `id` is the stable wire identifier stored on drafts.
- `label` is the human-readable name shown to the team.

`defineRescueForm` validates an identifier with the following shape:

- starts with a lowercase letter;
- continues with lowercase letters, digits, or underscores;
- is between 2 and 48 characters long.

Definitions are kept in a module-local registry. Registration is idempotent when both the identifier and label match an existing definition. Reusing an identifier with a different label throws an error, preventing two forms from sharing an ambiguous draft vocabulary. Returned definitions are frozen before registration.

The library registers these forms through `RESCUE_FORMS`:

| Property | Wire ID | Label |
| --- | --- | --- |
| `contact` | `contact` | Contact form |
| `caseStudyPitch` | `case_study_pitch` | Case study pitch |
| `dataRoomRequest` | `data_room_request` | Data room request |
| `trustCenterRequest` | `trust_center_request` | Trust Center document request |
| `meetingBooking` | `meeting_booking` | Meeting booking |
| `waitlist` | `waitlist` | Waitlist |

Hosts can define additional forms beside the forms that use them. `getRescueForm` resolves a wire identifier or returns `null`, while `listRescueForms` returns all registered definitions for host-side discovery or listing.

## Data Protection Model

The module applies a field-value allowlist rather than preserving arbitrary submitted data. Values are retained only for these fields:

- `email`
- `name`
- `firstName`
- `lastName`
- `company`
- `jobtitle`
- `companySize`
- `linkedin_url`

Every retained value must be a string, is trimmed, and is capped at 200 characters. Empty values are omitted. Other fields are represented only by their filled state or field name. Free text such as `message` and phone numbers therefore do not enter the stored value map.

The exclusion rule always wins over the allowlist. A field name matching a credential, payment, identity, or secret pattern is rejected even if it is otherwise allowlisted. The excluded patterns cover password and passcode variants, card details, CVV and CVC, social security numbers, IBAN and bank details, routing data, tokens, secrets, one-time passwords, and PINs.

```mermaid
flowchart TD
    Input["Untrusted Field Data"] --> Allowlist{{"Allowlisted Value Field?"}}
    Allowlist -->|"No"| FilledOnly["Keep Filled State Only"]
    Allowlist -->|"Yes"| Excluded{{"Excluded Name?"}}
    Excluded -->|"Yes"| Reject["Drop Value"]
    Excluded -->|"No"| StringCheck{{"String Value?"}}
    StringCheck -->|"No"| Reject
    StringCheck -->|"Yes"| Normalize["Trim And Cap At 200 Characters"]
    Normalize --> EmptyCheck{{"Empty After Trim?"}}
    EmptyCheck -->|"Yes"| Reject
    EmptyCheck -->|"No"| Keep["Store Sanitized Value"]
```

## Progress Model

`FormDraftProgress` is the common progress shape used by saves and resume-related processing:

| Property | Meaning |
| --- | --- |
| `values` | Sanitized values for the allowlisted value fields. |
| `fields_filled` | Up to 40 sanitized names of fields that contain something. |
| `last_field` | The most recently visited field name, or `null`. |
| `completion_pct` | A bounded integer percentage from 0 through 100. |

`filledRescueFields` determines whether a value is filled using type-aware rules. Nullish values and blank strings are empty; `true`, non-empty arrays, objects containing a filled value, and other non-null primitive values are considered filled. Excluded field names are omitted, and the result is capped at `FORM_RESCUE_MAX_FIELDS`, which is 40.

`rescueCompletionPct` returns zero when the total is not positive. Otherwise it computes a rounded ratio and clamps the result to the inclusive range 0 through 100. This protects analytics and storage from invalid percentages supplied by a caller.

## Draft Save Contract

`FormDraftSaveRequest` extends `FormDraftProgress` with the identity and context required for a draft save:

| Property | Validation or behavior |
| --- | --- |
| `attempt_id` | Must be a UUID-shaped value. It is the idempotency key for one form attempt. |
| `form_id` | Must resolve through the registration registry. |
| `source_path` | Only a same-site path is retained, and it is capped at 500 characters. Absolute and scheme-relative URLs are discarded. |
| `utm` | Only `source`, `medium`, `campaign`, `content`, and `term` are accepted. Each non-empty value is trimmed and capped at 200 characters. |
| `resume_token` | Optional and accepted only when it matches the resume-token format. |

`parseFormDraftSaveRequest` is the server-side boundary for this contract. It returns `null` when the form identifier is unknown or the attempt identifier is invalid. Otherwise it returns a normalized request and a `dropped` list containing removed value keys. The list contains field names only and never exposes a rejected value.

The parser also normalizes field names with `sanitizeRescueFieldName`. A retained name must be printable, 1 to 64 characters, and contain only letters, digits, underscores, periods, or hyphens. Excluded names are rejected. This rule applies to both `fields_filled` and `last_field`.

## Save And Resume Flow

```mermaid
sequenceDiagram
    participant Visitor
    participant Browser
    participant Host
    participant Store
    participant Team

    Visitor->>Browser: Enter form fields
    Browser->>Browser: Filter values and calculate progress
    Browser->>Host: Save attempt and progress
    Host->>Host: Validate form, UUID, fields, path, UTM, and token
    Host->>Store: Upsert one draft by attempt identity
    Host-->>Browser: Save result
    Visitor-->>Browser: Leave before submission
    Host->>Store: Set draft lifecycle state
    Host->>Team: Alert only when rescue policy allows
    Visitor->>Browser: Return through resume link
    Browser->>Host: Request resume token
    Host->>Store: Resolve draft
    Store-->>Host: Allowlisted values only
    Host-->>Browser: Form ID and safe values
    Visitor->>Browser: Submit completed form
    Browser->>Host: Include attempt and resume keys
    Host->>Store: Mark matching draft submitted
```

The `resume_token` is a bounded base64url-like string containing 16 to 128 characters from letters, digits, underscore, and hyphen. `isResumeToken` is the common shape check for every reader. `FormDraftResumeResponse` returns only `form_id` and the sanitized `values` map; it does not expose internal draft state, attribution, field history, or team-facing metadata.

## Lifecycle And Settlement Vocabulary

`FORM_DRAFT_STATUSES` defines the lifecycle states:

1. `started` — the form has been loaded or an attempt has begun.
2. `rescuable` — the draft is eligible for the host's rescue policy.
3. `rescued` — the team has been alerted or the draft has otherwise entered rescue handling; it can still become `submitted`.
4. `submitted` — final successful completion.

`FORM_RESCUE_SKIP_REASONS` explains why a due draft was settled without alerting the team:

- `finished_elsewhere` — the visitor completed the form through another path.
- `already_rescued` — rescue handling already occurred.
- `internal_email` — the address is treated as internal and does not require a team alert.

The module supplies vocabulary and validation, but the host owns persistence transitions, due-time policy, alerting, and idempotent settlement.

## Submission Integration

A host may include two reserved fields in a form submission:

- `form_attempt_id` identifies the draft attempt to close.
- `form_resume_token` associates a resumed submission with its existing draft.

`FORM_RESCUE_SUBMIT_KEYS` contains both names so a forwarding layer can strip or handle them consistently before passing the business payload upstream. The resume-link query parameter is standardized as `resume` through `FORM_RESCUE_RESUME_PARAM`.

## Analytics Boundary

`FORM_RESCUE_EVENTS` standardizes the event names `form_started`, `form_progress`, `form_lead_captured`, `form_abandoned`, `form_submitted`, `form_rescued`, and `form_resumed`.

`captureFormRescueEvent` is deliberately defensive:

- It is a no-op outside a browser environment.
- It looks for `window.posthog.capture` without requiring PostHog to be installed.
- It catches analytics errors so telemetry cannot break a form.
- Its intended properties are identifiers, field names, and numbers rather than form values.

The privacy boundary is therefore separate from draft storage: even an analytics event emitted during a value-bearing form interaction should not carry the value-bearing map.

## Public API Inventory

### Registration

- `FormRescueDefinition`
- `defineRescueForm`
- `getRescueForm`
- `listRescueForms`
- `RESCUE_FORMS`

### Filtering And Validation

- `FORM_RESCUE_VALUE_FIELDS`
- `isExcludedRescueField`
- `sanitizeRescueValues`
- `sanitizeRescueFieldName`
- `isResumeToken`
- `isRescueEmail`
- `isFormAttemptId`
- `parseFormDraftSaveRequest`

### Limits And Wire Names

- `FORM_RESCUE_MAX_VALUE_CHARS` — 200
- `FORM_RESCUE_DEBOUNCE_MS` — 1500 milliseconds
- `FORM_RESCUE_MAX_FIELDS` — 40
- `FORM_RESCUE_ATTEMPT_FIELD`
- `FORM_RESCUE_RESUME_FIELD`
- `FORM_RESCUE_SUBMIT_KEYS`
- `FORM_RESCUE_RESUME_PARAM`

### Progress, Lifecycle, And Analytics

- `FormDraftProgress`
- `FormDraftSaveRequest`
- `FormDraftResumeResponse`
- `FormDraftStatus`
- `FormRescueSkipReason`
- `FORM_DRAFT_STATUSES`
- `FORM_RESCUE_SKIP_REASONS`
- `rescueCompletionPct`
- `filledRescueFields`
- `FORM_RESCUE_EVENTS`
- `captureFormRescueEvent`

## Operational Guidance

### For Browser Consumers

1. Register the form once beside its implementation.
2. Generate one UUID-shaped `attempt_id` per form attempt.
3. Debounce progress saves using the shared 1,500 millisecond guidance.
4. Send only sanitized values and filled-field metadata.
5. Preserve a valid resume token when returning a visitor to an existing draft.
6. Include the reserved submission keys when a completed form should close its draft.

### For Host Consumers

1. Resolve `form_id` with `getRescueForm`; reject unknown forms.
2. Run `parseFormDraftSaveRequest` on every request, even if the browser already filtered it.
3. Upsert by `attempt_id` and use a valid `resume_token` to attach a returning visitor to the existing draft.
4. Store only the returned normalized request.
5. Use `dropped` for safe diagnostics without logging removed values.
6. Return only `FormDraftResumeResponse` data from a resume endpoint.
7. Apply lifecycle and alert policy outside this utility while preserving the shared status and skip-reason vocabulary.

## Security And Privacy Considerations

- Treat client progress as untrusted input.
- Do not expand the value allowlist to include free text, phone numbers, credentials, payment details, or secrets without a deliberate contract review.
- Keep the exclusion check in front of any future allowlist expansion.
- Do not log raw request bodies or rejected values.
- Treat `resume_token` as a sensitive capability: transport it over HTTPS, avoid placing it in logs, and enforce host-side authorization and expiration policy.
- Keep same-site path handling distinct from arbitrary redirect URLs.
- Do not use analytics as a draft storage channel; event properties must remain value-free.

## Extension Pattern

To add a new rescuable form, define it next to the form and register it with `defineRescueForm`. Use a new stable snake-case identifier and a team-facing label. No central switch statement or host change is required for registration, but the host must expose the resulting definition through the same endpoint and apply its own persistence and alert policy.

To change a shared field, limit, or wire key, treat the change as a client and server contract change. Because both sides import this module, a rename or altered rule affects draft creation, validation, resume responses, analytics assumptions, and submission closure together.

## Source Reference

- [`openframe-frontend-core/src/utils/form-rescue.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/form-rescue.ts)
