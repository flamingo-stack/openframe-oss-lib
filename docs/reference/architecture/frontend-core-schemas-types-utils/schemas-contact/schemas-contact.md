# Schemas Contact

The Schemas Contact module defines the shared validation contract for contact-style forms in the OpenFrame frontend core library. It centralizes dropdown values, LinkedIn URL validation, common contact fields, the public contact-form schema, and the response shape returned by the contact API.

The module is implemented in `openframe-frontend-core/src/schemas/contact-schema.ts`. It is a TypeScript module built on Zod and is intended to be reused by form components, API boundaries, administrative updates, and integrations that must validate contact information consistently.

## Purpose And Scope

Schemas Contact has four closely related responsibilities:

- Publish canonical option sets for company size, referral source, and default help categories.
- Validate LinkedIn URLs using hostname-aware URL parsing rather than substring matching.
- Define a reusable base schema for contact-style forms.
- Extend the base schema for the generic public contact form and expose its API response type.

The module validates data; it does not submit requests, render controls, persist contacts, or implement an API route. The source comments identify the public contact endpoint as `POST /api/contact`, but the endpoint implementation is outside the supplied module.

## Architecture Overview

The module has a small layered design. Constants provide the allowed values, the LinkedIn validator provides a reusable field rule, `ContactBaseSchema` defines shared fields, and `ContactSchema` adds fields specific to the generic contact form.

```mermaid
flowchart TD
    Options["Canonical Option Sets"] --> ContactSchema["Contact Schema"]
    LinkedIn["LinkedIn URL Schema"] --> Base["Contact Base Schema"]
    Base --> ContactSchema
    ContactSchema --> FormData["Contact Form Data Type"]
    ContactSchema --> Validation["Zod Validation"]
    Response["Contact API Response Interface"] --> ApiConsumer["API Consumers"]
```

## Public Components

### Option Constants

The module exports three readonly tuples. Because they use TypeScript `as const`, each item retains its literal type and can be used both as runtime data and as a compile-time allowed-value set.

#### `companySizeOptions`

The accepted company-size values are:

- `1-10`
- `11-50`
- `51-200`
- `201-500`
- `501-1000`
- `1001+`

The generic contact schema uses this tuple to validate the optional `companySize` field.

#### `referralSourceOptions`

The accepted referral sources are:

- `Google`
- `LinkedIn`
- `Twitter/X`
- `Reddit`
- `Friend / Colleague`
- `Other`

The generic contact schema uses this tuple to validate the optional `referralSource` field.

#### `defaultHelpCategoryOptions`

The default help categories are:

- `Open-Source Alternatives`
- `Vendor Cost Reduction`
- `MSP Best Practices`
- `Partnerships`
- `Press`
- `Other`

These values provide fallback choices when an embedding contact form does not supply platform-specific help-category options through its `helpCategoryOptions` prop. The supplied code does not itself render or consume that prop.

### `LinkedInUrlSchema`

`LinkedInUrlSchema` is the shared validator for the optional `linkedin_url` field. It accepts either an empty string or an optional value that satisfies both of the following checks:

1. The value is a syntactically valid URL.
2. Its hostname is exactly `linkedin.com` or ends with `.linkedin.com`.

The hostname check is case-insensitive. Parsing the URL and checking the hostname prevents a malicious value such as `https://evil.com/linkedin.com/x` from passing a substring-based check.

The validator emits one of two messages:

- `Please enter a valid LinkedIn URL` when URL syntax is invalid.
- `Please enter a valid LinkedIn profile URL` when the URL is syntactically valid but does not belong to LinkedIn.

The schema is optional and also explicitly accepts `''`. This supports form controls that represent an unfilled optional field as an empty string.

### `ContactBaseSchema`

`ContactBaseSchema` contains fields shared by contact-style forms. Its object behavior is significant: the source documentation states that fields not declared in the schema are silently stripped when consumers use `safeParse`. Consequently, every field that must survive validation must be explicitly included in this schema or in a schema extension.

| Field | Type | Required | Constraints |
| --- | --- | --- | --- |
| `name` | string | Yes | 2 to 255 characters |
| `email` | string | Yes | Valid email format, maximum 255 characters |
| `linkedin_url` | string or undefined | No | Empty or a LinkedIn URL |
| `helpCategory` | string | Yes | 1 to 255 characters |
| `message` | string | Yes | 10 to 5,000 characters |
| `rdt_cid` | string or undefined | No | Optional string with no additional constraint |

Validation messages are intentionally user-facing for the principal form fields:

- `name`: `Name must be at least 2 characters` or `Name is too long`.
- `email`: `Please enter a valid email address` for invalid email syntax.
- `helpCategory`: `Please select what we can help you with` or `Help category is too long`.
- `message`: `Message must be at least 10 characters` or `Message is too long (5,000 character limit)`.

### `ContactSchema`

`ContactSchema` extends `ContactBaseSchema` with the two optional dropdown fields used by the generic contact form:

- `companySize`: optional string. If present and non-empty, it must be one of `companySizeOptions`.
- `referralSource`: optional string. If present and non-empty, it must be one of `referralSourceOptions`.

Both fields use a conditional refinement, so an absent value or empty string is accepted while an arbitrary non-empty value is rejected. The corresponding messages are `Please select a valid company size` and `Please select a valid referral source`.

### `ContactFormData`

`ContactFormData` is inferred directly from `ContactSchema` with `z.infer`. This keeps the static TypeScript form-data type synchronized with runtime validation. Consumers should use this inferred type rather than manually duplicating the contact payload shape.

### `ContactApiResponse`

`ContactApiResponse` describes the response envelope associated with contact submission:

```typescript
interface ContactApiResponse {
  success: boolean;
  error?: string;
}
```

`success` is always present. `error` is optional, allowing successful responses to omit an error message and failed responses to provide one. The interface describes the response shape only; it does not perform response validation.

## Validation Flow

The validation path is intentionally compositional. Shared constraints are defined once and inherited by the public contact schema.

```mermaid
flowchart LR
    Input["Untrusted Form Input"] --> BaseCheck["Validate Shared Fields"]
    BaseCheck --> LinkedInCheck["Validate Optional LinkedIn URL"]
    LinkedInCheck --> DropdownCheck["Validate Company Size and Referral Source"]
    DropdownCheck --> Result["Zod Parse Result"]
    Result -->|"success"| Data["Contact Form Data"]
    Result -->|"failure"| Errors["Validation Issues"]
```

A typical consumer should pass the complete form object to `ContactSchema.safeParse`. A successful result contains data narrowed to `ContactFormData`; an unsuccessful result contains Zod issues suitable for mapping back to form fields. Because the module is a schema definition rather than a request handler, network behavior and error transport are the responsibility of the caller.

## Component Interaction

The following relationships describe how the exports work together:

```mermaid
classDiagram
    class OptionSets {
        +companySizeOptions
        +referralSourceOptions
        +defaultHelpCategoryOptions
    }
    class LinkedInUrlSchema {
        +optional URL validation
        +LinkedIn hostname validation
    }
    class ContactBaseSchema {
        +name
        +email
        +linkedin_url
        +helpCategory
        +message
        +rdt_cid
    }
    class ContactSchema {
        +companySize
        +referralSource
    }
    class ContactFormData {
        <<type>>
    }
    class ContactApiResponse {
        +success: boolean
        +error: string
    }
    OptionSets --> ContactSchema : allowed values
    LinkedInUrlSchema --> ContactBaseSchema : field validator
    ContactBaseSchema <|-- ContactSchema : extends
    ContactSchema --> ContactFormData : infers
```

`defaultHelpCategoryOptions` is part of the public option surface but is not directly attached to `ContactSchema`, because help categories may be supplied by the embedding platform. The schema enforces that `helpCategory` is a non-empty bounded string rather than restricting it to the default tuple.

## Request Processing Sequence

The source comments associate `ContactSchema` with the public contact submission boundary. The sequence below shows the module's role without implying an implementation for the endpoint.

```mermaid
sequenceDiagram
    participant Form as Contact Form
    participant Schema as Contact Schema
    participant Api as Contact API Boundary
    Form->>Schema: Submit field values for validation
    Schema->>Schema: Validate base fields and optional fields
    alt Validation succeeds
        Schema-->>Form: Return typed Contact Form Data
        Form->>Api: Send validated contact payload
        Api-->>Form: Return Contact API Response
    else Validation fails
        Schema-->>Form: Return field validation issues
        Form-->>Form: Display validation feedback
    end
```

## Security And Data Integrity Considerations

- Treat all form input as untrusted until `ContactSchema` accepts it.
- Preserve the hostname-based LinkedIn validation. Replacing it with a substring check would allow non-LinkedIn hosts whose path happens to contain `linkedin.com`.
- Keep the allowed option tuples and their refinements synchronized. Adding a UI option without updating the tuple causes valid-looking submissions to fail; updating the tuple without updating UI choices expands the accepted input surface.
- Do not assume schema validation authorizes a contact submission or sanitizes downstream integrations. Authentication, authorization, persistence, rate limiting, and integration-specific validation are outside this module.
- Remember that undeclared fields may be stripped when `safeParse` is used. Add required cross-form fields to the base schema or the appropriate extension rather than relying on passthrough behavior.

## Extension Guidance

When adding another contact-style form:

1. Start with `ContactBaseSchema` if the form uses the shared identity, contact, help, and message fields.
2. Extend the base schema for form-specific fields instead of copying its definitions.
3. Reuse `LinkedInUrlSchema` for every LinkedIn field so URL rules and messages do not drift.
4. Reuse the exported option tuples for controls whose values must match the generic contact form.
5. Use a separate schema when a form needs a different contract, rather than weakening the base constraints for one consumer.
6. Infer the corresponding TypeScript type from the final Zod schema.

## Source Reference

The implementation is available in [`contact-schema.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/schemas/contact-schema.ts) in the `openframe-frontend-core` package.
