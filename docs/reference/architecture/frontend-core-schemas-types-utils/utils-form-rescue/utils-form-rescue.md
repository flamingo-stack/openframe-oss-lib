# Utils Form Rescue

The Utils Form Rescue module defines the shared client-and-server contract for preserving partially completed public forms. It lets a host save enough information to follow up with a visitor who leaves before submitting, while preventing credentials, payment data, free-form values, and other sensitive fields from entering the draft or analytics stream.

The module is implemented in `openframe-frontend-core/src/utils/form-rescue.ts` and is published as part of the frontend core library. Its design is intentionally pure and server-safe: the browser form-rescue hook and the host draft endpoint can apply the same registration, validation, filtering, capping, and completion rules.

[View the source implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/form-rescue.ts)

## Purpose and Scope

Utils Form Rescue provides four related capabilities:

- **Form registration:** Defines a stable wire identifier and display label for each rescuable form.
- **Draft normalization:** Validates incoming draft saves and reconstructs a safe `FormDraftSaveRequest` from untrusted input.
- **Progress measurement:** Keeps allowlisted values, bounded filled-field names, the last field, and a normalized completion percentage.
- **Lifecycle and telemetry vocabulary:** Defines statuses, skip reasons, submit metadata, resume-token rules, and analytics event names.

It does not persist drafts, send notifications, generate resume tokens, or implement a browser hook. Those responsibilities belong to the host application. This module supplies the shared contract that those layers use.

## Architectural Role

The module sits between public forms, browser-side rescue behavior, and the host service that stores and resumes drafts. The same constants and functions can be imported by both sides so that a client cannot broaden the data contract accepted by the server.

```mermaid
flowchart LR
    Form["Public form"] --> Browser["Browser rescue hook"]
    Browser --> Filter["Shared filtering and progress rules"]
    Filter --> DraftEndpoint["Host draft endpoint"]
    DraftEndpoint --> Parser["parseFormDraftSaveRequest"]
    Parser --> Storage["Host draft storage"]
    Storage --> Resume["Resume response"]
    Browser --> Analytics["PostHog event adapter"]
    Analytics --> Metrics["Identifiers, names, and percentages only"]
```

### Boundary Responsibilities

| Boundary | Responsibility | Data Rule |
| --- | --- | --- |
| Form definition | Registers a stable form identity and team-facing label | IDs must match the lower snake-case pattern |
| Browser | Computes progress and sends debounced saves | Values are filtered before transmission |
| Host endpoint | Treats the request body as untrusted | Re-applies every validation and size rule |
| Draft storage | Stores the normalized request and lifecycle state | Only allowlisted values and bounded metadata are retained |
| Resume endpoint | Returns a safe draft to the browser | Returns `form_id` and allowlisted values only |
| Analytics | Reports rescue activity | Never receives field values |

## Form Registration

A form is represented by `FormRescueDefinition`:

- `id` is the stable wire identifier stored on drafts and sent in save requests.
- `label` is the human-readable name shown to the team.

`defineRescueForm` validates the ID against `^[a-z][a-z0-9_]{1,47}$`, freezes the returned object, and stores it in a module-level registry. Registration is idempotent when the same ID and label are evaluated more than once. Reusing an ID with a different label throws an error, preventing two forms from sharing an ambiguous draft vocabulary.

`getRescueForm` returns a registered definition or `null`. It also rejects non-string lookup values. `listRescueForms` returns all registered definitions in registration order and is intended for host-side listings or validation support.

The library registers these built-in forms through `RESCUE_FORMS`:

| Exported key | Wire ID | Team label |
| --- | --- | --- |
| `contact` | `contact` | Contact form |
| `caseStudyPitch` | `case_study_pitch` | Case study pitch |
| `dataRoomRequest` | `data_room_request` | Data room request |
| `trustCenterRequest` | `trust_center_request` | Trust Center document request |
| `meetingBooking` | `meeting_booking` | Meeting booking |
| `waitlist` | `waitlist` | Waitlist |

A host can add another form beside its implementation by calling `defineRescueForm`. No central registry change is required, provided that the new form ID is unique.

## Data Minimization Rules

### Allowlisted Values

Only the following fields may retain their string values:

- `email`
- `name`
- `firstName`
- `lastName`
- `company`
- `jobtitle`
- `companySize`
- `linkedin_url`

`sanitizeRescueValues` iterates over this fixed allowlist. It ignores non-string inputs, trims each value, caps it at `FORM_RESCUE_MAX_VALUE_CHARS` (`200` characters), and drops empty results.

This supports the different naming conventions used by contact and meeting-booking forms while intentionally excluding free text such as `message` and phone numbers. Those fields can still contribute to completion progress without exposing their contents.

### Excluded Names

`isExcludedRescueField` rejects names matching credential, payment, banking, identity, or token-related terms, including names containing or ending with variants of:

- password or passcode
- card, CVV, or CVC
- SSN or social security
- IBAN, bank, or routing
- token or secret
- OTP or PIN

The exclusion runs independently of the allowlist. This defense-in-depth rule means that adding a field to an allowlist cannot override the sensitive-field block.

### Filled-Only Progress

`filledRescueFields` records only the names of fields that contain a value. It supports strings, booleans, arrays, and nested objects through the internal `isFilled` predicate. Empty strings and empty-like values are ignored, and excluded names are never returned.

The result is bounded by `FORM_RESCUE_MAX_FIELDS` (`40`). This lets the host measure progress for fields whose values must never be stored, such as a message or phone number.

### Field Names and Paths

`sanitizeRescueFieldName` accepts only printable field names containing letters, digits, underscores, periods, or hyphens, with a maximum length of 64 characters. It rejects excluded names and returns `null` for all other inputs.

`source_path` is retained only when it begins with one slash and does not begin with two slashes. It is capped at 500 characters. This prevents absolute and scheme-relative URLs from being treated as same-site form origins.

### UTM Metadata

The parser accepts only these UTM keys:

- `source`
- `medium`
- `campaign`
- `content`
- `term`

Each value must be a non-empty string, is trimmed, and is capped at 200 characters. Unknown UTM keys are discarded.

## Draft Request Contract

`FormDraftProgress` describes the progress portion of a draft:

| Property | Type | Meaning |
| --- | --- | --- |
| `values` | `Record<string, string>` | Safe, allowlisted values only |
| `fields_filled` | `string[]` | Bounded names of fields containing something |
| `last_field` | `string \| null` | The most recently reached safe field name |
| `completion_pct` | `number` | Completion percentage normalized to 0 through 100 |

`FormDraftSaveRequest` extends that shape with:

| Property | Type | Meaning |
| --- | --- | --- |
| `attempt_id` | `string` | UUID idempotency key for one form attempt |
| `form_id` | `string` | ID of a registered rescue form |
| `source_path` | `string` | Same-site path where the attempt occurred |
| `utm` | Optional partial record | Approved attribution fields |
| `resume_token` | Optional string | Associates a returning visitor with an existing draft |

The browser is expected to save after the visitor stops typing for `FORM_RESCUE_DEBOUNCE_MS` (`1500` milliseconds). The debounce constant is a shared timing recommendation; persistence remains the host's responsibility.

## Server-Side Parsing

`parseFormDraftSaveRequest` is the primary trust boundary. It accepts an untrusted object and returns either a normalized request plus a list of dropped value keys, or `null`.

The function returns `null` when:

- `form_id` is not registered;
- `attempt_id` is not a valid UUID; or
- the required identity data cannot be validated.

For a valid request, parsing proceeds as follows:

1. Resolve `form_id` through the registry.
2. Validate `attempt_id` with `isFormAttemptId`.
3. Sanitize `values` through the shared allowlist filter.
4. Sanitize and cap `fields_filled`.
5. Sanitize `last_field`.
6. Normalize `completion_pct` through `rescueCompletionPct`.
7. Keep only same-site `source_path` values and cap their length.
8. Keep only approved and bounded UTM fields.
9. Keep `resume_token` only when it matches the resume-token format.
10. Return names of value keys removed by the allowlist as `dropped`, without exposing any removed value.

The `dropped` list supports safe diagnostic logging. It identifies which keys were rejected but never logs their contents.

```mermaid
flowchart TD
    Start["Untrusted draft body"] --> Identity{"Registered form and UUID attempt?"}
    Identity -->|"No"| Reject["Return null"]
    Identity -->|"Yes"| Values["Sanitize allowlisted values"]
    Values --> Fields["Bound field names and last field"]
    Fields --> Progress["Clamp completion percentage"]
    Progress --> Path["Keep same-site source path"]
    Path --> Attribution["Keep approved UTM fields"]
    Attribution --> ResumeToken["Validate optional resume token"]
    ResumeToken --> Result["Return normalized request and dropped names"]
```

## Validation Helpers

### `isResumeToken`

Accepts only strings matching the base64url-like pattern `[A-Za-z0-9_-]{16,128}`. It is the common reader-side check for host-minted resume tokens.

### `isRescueEmail`

Checks that a value is a string no longer than 200 characters and matches the module's email pattern after trimming. The pattern requires a local part, an `@`, a domain, and a two-or-more-character alphabetic suffix.

### `isFormAttemptId`

Accepts only canonical UUID-shaped strings. The attempt ID is intended to provide idempotency so repeated saves for one attempt update one draft instead of creating multiple drafts.

### `rescueCompletionPct`

Returns `0` when the total count is not positive. Otherwise it calculates a rounded percentage and clamps the result to the inclusive range `0` through `100`.

## Lifecycle Vocabulary

`FORM_DRAFT_STATUSES` defines the draft state sequence:

- `started`: the form has begun collecting input;
- `rescuable`: the draft is eligible for follow-up;
- `rescued`: the team has acted on the draft, but the visitor may still submit;
- `submitted`: the form was completed and is final.

The important lifecycle distinction is that `submitted` is final, while `rescued` can transition to `submitted`.

`FORM_RESCUE_SKIP_REASONS` explains why a due draft was settled without alerting the team:

- `finished_elsewhere`: the visitor completed the matching form through another path;
- `already_rescued`: the draft was already handled;
- `internal_email`: the submission belongs to an internal address and should not trigger rescue outreach.

## Submit and Resume Integration

A completed form can carry two reserved body keys:

- `form_attempt_id`: identifies the draft attempt to close;
- `form_resume_token`: carries the token associated with the resumed attempt.

`FORM_RESCUE_SUBMIT_KEYS` contains both keys so forwarding hosts can remove rescue-only metadata before sending an upstream submission. Resume links use the `resume` query parameter, exported as `FORM_RESCUE_RESUME_PARAM`.

`FormDraftResumeResponse` deliberately returns only:

- `form_id`; and
- the sanitized allowlisted `values`.

Internal lifecycle fields, attribution, field names, and analytics details are not part of the resume response contract.

## Analytics Contract

`FORM_RESCUE_EVENTS` defines the event names emitted by the feature:

| Export | Event |
| --- | --- |
| `started` | `form_started` |
| `progress` | `form_progress` |
| `leadCaptured` | `form_lead_captured` |
| `abandoned` | `form_abandoned` |
| `submitted` | `form_submitted` |
| `rescued` | `form_rescued` |
| `resumed` | `form_resumed` |

`captureFormRescueEvent` is a defensive PostHog adapter. It does nothing during server-side execution, checks that `window.posthog.capture` exists, and catches analytics errors so telemetry can never break a form.

Callers should send only identifiers, field names, booleans, arrays of safe names, and numeric measurements. Field values must not be placed in event properties.

## End-to-End Process

```mermaid
sequenceDiagram
    participant Visitor
    participant Browser
    participant Host
    participant DraftStore
    participant Analytics
    Visitor->>Browser: Enter form data
    Browser->>Browser: Compute filled fields and completion
    Browser->>Analytics: Emit progress metadata
    Browser->>Host: Debounced draft save
    Host->>Host: Parse and reapply shared rules
    Host->>DraftStore: Upsert by attempt ID
    Visitor->>Browser: Leave or return with resume link
    Browser->>Host: Request resume token
    Host->>DraftStore: Read existing draft
    DraftStore-->>Host: Safe allowlisted values
    Host-->>Browser: Form ID and values only
    Visitor->>Browser: Submit completed form
    Browser->>Host: Submit with attempt metadata
    Host->>DraftStore: Mark matching draft submitted
    Browser->>Analytics: Emit submitted or resumed metadata
```

## Security and Privacy Considerations

- Treat every browser save as untrusted, even when the browser already applied the same helper functions.
- Always invoke `parseFormDraftSaveRequest` at the host boundary rather than manually reconstructing the request.
- Never add free-text, phone, credential, payment, or token values to the allowlist without reviewing the privacy implications.
- Preserve the exclusion check when introducing new field names or alternate naming schemes.
- Store and return only the fields represented by the published contracts.
- Use the attempt ID for idempotent updates and the resume token for explicit draft association.
- Keep analytics value-free. The module's telemetry helper does not enforce property semantics, so callers must follow the event contract.
- Treat `dropped` as metadata only; never pair it with the rejected raw values in logs.

## Extension Guidelines

When adding a rescuable form:

1. Define it next to the form with `defineRescueForm`.
2. Use a stable lower snake-case ID that is meaningful on the wire.
3. Ensure the label is suitable for team-facing alerts.
4. Reuse the shared parser and sanitizers in the host endpoint.
5. Add tests for duplicate registration, conflicting labels, invalid IDs, and unknown IDs.
6. Test sensitive field names, long values, invalid paths, malformed UTM input, and invalid resume tokens.
7. Verify that completion and analytics behavior does not expose values that are intentionally filled-only.

When changing a shared rule, update both browser and host consumers together. The module's central purpose is to keep those two sides in lockstep.

## Exported API Summary

| Export | Role |
| --- | --- |
| `FormRescueDefinition` | Registered form identity and label |
| `defineRescueForm` | Register and freeze a form definition |
| `getRescueForm` | Resolve a form ID |
| `listRescueForms` | List registered definitions |
| `RESCUE_FORMS` | Built-in library form definitions |
| `FORM_RESCUE_VALUE_FIELDS` | Value allowlist |
| `isExcludedRescueField` | Sensitive-name exclusion check |
| `FORM_RESCUE_MAX_VALUE_CHARS` | Value and UTM length cap |
| `FORM_RESCUE_DEBOUNCE_MS` | Recommended save debounce |
| `FORM_RESCUE_MAX_FIELDS` | Filled-field count cap |
| `FORM_RESCUE_ATTEMPT_FIELD` | Submit attempt metadata key |
| `FORM_RESCUE_RESUME_FIELD` | Submit resume metadata key |
| `FORM_RESCUE_SUBMIT_KEYS` | Rescue keys removable before forwarding |
| `FORM_RESCUE_RESUME_PARAM` | Resume-link query parameter |
| `isResumeToken` | Resume-token validator |
| `FORM_DRAFT_STATUSES` | Draft lifecycle values |
| `FormDraftStatus` | Draft lifecycle type |
| `FORM_RESCUE_SKIP_REASONS` | Non-alert settlement reasons |
| `FormRescueSkipReason` | Skip-reason type |
| `isRescueEmail` | Rescue email validator |
| `isFormAttemptId` | UUID attempt validator |
| `sanitizeRescueValues` | Allowlist, trim, and cap values |
| `filledRescueFields` | Derive safe filled-field names |
| `rescueCompletionPct` | Clamp and round completion |
| `sanitizeRescueFieldName` | Validate stored field names |
| `FormDraftProgress` | Progress data contract |
| `FormDraftSaveRequest` | Browser-to-host save contract |
| `parseFormDraftSaveRequest` | Server-side normalization boundary |
| `FormDraftResumeResponse` | Safe resume response contract |
| `FORM_RESCUE_EVENTS` | Analytics event vocabulary |
| `captureFormRescueEvent` | Non-failing PostHog adapter |

## Operational Summary

Utils Form Rescue is a policy module rather than a persistence module. Its key invariant is that the client and host apply the same narrow data contract: registered forms, UUID attempts, bounded metadata, allowlisted identity values, filled-only progress for other fields, and no sensitive values. Hosts should build storage, alerting, submission closure, and resume flows around this contract without duplicating or weakening its validation logic.
