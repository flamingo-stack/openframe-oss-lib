# Utils Access Code Client

The Utils Access Code Client module provides server-safe, framework-independent helpers for validating and consuming registration access codes. It centralizes the HTTP request shape, response handling, and failure normalization for access-code cohort flows while keeping endpoint URLs supplied by the caller.

The module is part of the frontend core utility layer and exposes the `AccessCodeEndpoints` contract together with three asynchronous operations:

- `validateAccessCode` checks whether an email and access code are valid.
- `consumeAccessCode` marks a previously accepted code as used.
- `validateAndConsumeAccessCode` performs validation followed by consumption.

The implementation contains no React imports. This allows it to remain usable from the server-safe utility bundle and avoids pulling runtime context code into server-side rendering bundles.

## Module Scope

The module is implemented in `openframe-frontend-core/src/utils/access-code-client.ts` and defines the following public surface:

| Symbol | Kind | Responsibility |
| --- | --- | --- |
| `AccessCodeEndpoints` | TypeScript interface | Supplies the validation and consumption endpoint URLs. |
| `validateAccessCode` | Async function | Sends an access-code validation request and returns a normalized validation result. |
| `consumeAccessCode` | Async function | Sends a consumption request and returns a normalized consumption result. |
| `validateAndConsumeAccessCode` | Async function | Composes validation and consumption into one sequential operation. |

The utility does not discover endpoint routes, create a React context, or perform registration itself. Callers provide endpoint configuration and decide when registration has completed.

## Architecture Overview

The module sits between a registration or onboarding caller and the backend access-code endpoints. Domain response types are imported from the access-code cohort type definitions, while shared API error formatting is delegated to `apiErrorMessage`.

```mermaid
flowchart LR
    Caller["Registration or onboarding caller"] --> Client["Utils Access Code Client"]
    Config["AccessCodeEndpoints"] --> Client
    Client --> Validate["Validation endpoint"]
    Client --> Consume["Consumption endpoint"]
    Client --> CohortTypes["Access-code cohort response types"]
    Client --> ErrorHelper["Shared API error formatter"]
```

### Responsibilities And Boundaries

| Concern | Owned by this module | Not owned by this module |
| --- | --- | --- |
| Request method and JSON body | Yes | — |
| Endpoint URL selection | No, supplied through `AccessCodeEndpoints` | Runtime configuration or route discovery |
| HTTP response status handling | Yes | Backend endpoint implementation |
| Response shape typing | Uses shared access-code cohort types | Defining backend persistence models |
| Registration completion | No | Registration or identity workflow |
| React integration | No | `useAccessCodeIntegration` and runtime context |
| Access-code lifecycle policy | Only the validate-then-consume sequence | Cohort creation, expiration, and server-side authorization |

## Endpoint Configuration

`AccessCodeEndpoints` requires two absolute or application-relative URL strings:

| Property | Used by | Meaning |
| --- | --- | --- |
| `validateUrl` | `validateAccessCode` | Endpoint that verifies an email and access code. |
| `consumeUrl` | `consumeAccessCode` | Endpoint that consumes a code after successful registration. |

```typescript
import {
  consumeAccessCode,
  validateAccessCode,
  type AccessCodeEndpoints,
} from './access-code-client'

const endpoints: AccessCodeEndpoints = {
  validateUrl: '/api/access-codes/validate',
  consumeUrl: '/api/access-codes/consume',
}

const validation = await validateAccessCode(
  'user@example.com',
  'ABC123XY',
  endpoints,
)
```

The endpoint strings above illustrate the required configuration shape; the utility does not define or verify route names. Applications should provide the routes configured by their own API runtime.

## Request Contract

Both low-level operations use the same request structure:

- HTTP method: `POST`
- Header: `Content-Type: application/json`
- Body: JSON containing `email` and `code`

```text
{
  "email": "user@example.com",
  "code": "ABC123XY"
}
```

The client uses the browser or runtime-provided `fetch` implementation. It does not add authentication headers, retry failed requests, cache responses, or mutate the supplied endpoint configuration.

## Validation Flow

`validateAccessCode` sends the email and code to `endpoints.validateUrl`. A successful HTTP response is parsed as `AccessCodeValidationResponse`:

| Field | Type | Meaning |
| --- | --- | --- |
| `valid` | `boolean` | Whether the code can be accepted for the supplied email. |
| `message` | `string` | Optional human-readable result or failure message. |
| `cohort_name` | `string` | Optional cohort name associated with a valid code. |

```mermaid
sequenceDiagram
    participant Caller
    participant Client
    participant API as Validation endpoint
    Caller->>Client: validateAccessCode(email, code, endpoints)
    Client->>API: POST JSON { email, code }
    API-->>Client: HTTP response
    alt response is successful
        Client-->>Caller: AccessCodeValidationResponse
    else response is not successful or fetch fails
        Client-->>Caller: valid false and message
    end
```

For a non-2xx response, the client attempts to parse the response as JSON and passes the payload to `apiErrorMessage`. If the payload contains a usable API error, that message is returned; otherwise, the fallback message is `Validation request failed`.

Network failures, JSON parsing failures, and other thrown values are caught and converted into a result with `valid: false`. Callers therefore receive a validation result rather than an exception for ordinary request failures.

## Consumption Flow

`consumeAccessCode` sends the same input body to `endpoints.consumeUrl`. It is intended to run only after registration has successfully completed because consumption marks the code as used and prevents further use.

The returned `AccessCodeConsumptionResponse` contains:

| Field | Type | Meaning |
| --- | --- | --- |
| `success` | `boolean` | Whether the consumption operation completed successfully. |
| `consumed` | `boolean` | Whether the access code was actually marked as consumed. |
| `message` | `string` | Optional human-readable result or failure message. |
| `cohort_name` | `string` | Optional cohort name associated with the code. |

```mermaid
flowchart TD
    Registration["Registration succeeds"] --> Consume["consumeAccessCode"]
    Consume --> Request["POST email and code"]
    Request --> Response{{"HTTP request succeeds?"}}
    Response -->|"Yes"| Result["Return consumption response"]
    Response -->|"No"| Failure["Return success false, consumed false"]
```

For a non-2xx response, the shared error formatter uses the API payload when possible and otherwise falls back to `Consumption request failed`. Exceptions are normalized to `success: false`, `consumed: false`, and a message of either the thrown error text or `Consumption failed`.

## Combined Validation And Consumption

`validateAndConsumeAccessCode` composes the two operations in a strict sequence:

1. Validate the email and code.
2. Return immediately if validation is not successful.
3. Consume the code only when validation succeeds.
4. Merge the validation result with the consumption status.
5. Report a success message containing the cohort name when consumption succeeds.

```mermaid
flowchart TD
    Start["Receive email and code"] --> Validate["Validate access code"]
    Validate --> Valid{{"Validation valid?"}}
    Valid -->|"No"| ReturnValidation["Return validation result"]
    Valid -->|"Yes"| Consume["Consume access code"]
    Consume --> Consumed{{"Code consumed?"}}
    Consumed -->|"Yes"| Granted["Return valid and consumed true"]
    Consumed -->|"No"| ReturnConsumption["Return validation data and consumption message"]
```

The combined return type is `AccessCodeValidationResponse & { consumed?: boolean }`. This means a failed validation can be returned without a `consumed` property, while a successful validation receives the consumption outcome.

When consumption succeeds, the message is formatted as `Access granted for {cohort_name}`. When consumption fails, the client prefers the consumption message and falls back to the validation message.

## Error Handling Model

The client follows a result-oriented error model rather than exposing fetch exceptions to callers.

| Failure point | Normalized result |
| --- | --- |
| Validation returns a non-2xx status | `valid: false` with an API-derived or fallback message |
| Validation fetch or parsing throws | `valid: false` with the error message or `Validation failed` |
| Consumption returns a non-2xx status | `success: false`, `consumed: false`, with an API-derived or fallback message |
| Consumption fetch or parsing throws | `success: false`, `consumed: false`, with the error message or `Consumption failed` |
| Combined validation is invalid | Validation result is returned and consumption is not attempted |
| Combined consumption fails | Validation fields are preserved and `consumed` is false or omitted according to the returned result |

This design lets UI callers render an actionable message without wrapping every call in a `try`/`catch`. It does not distinguish network failures from all other validation failures in the response type, so applications that need telemetry should instrument calls at their boundary.

## Server-Safety And React Integration

The source file is deliberately free of React imports. This is important because it is included in the server-safe `utils/index` bundle. Calling `createContext` at module scope would cause the runtime context implementation to enter that bundle and could make server-side rendering fail when the server bundle does not provide the expected React function.

React consumers can use the separate `useAccessCodeIntegration` wrapper described by the source module. That wrapper resolves access-code endpoint URLs from `EndpointsRuntimeContext`, while the standalone functions remain responsible for request execution and result normalization. Keeping these layers separate provides:

- framework-independent access-code operations;
- explicit endpoint injection for tests and non-React callers;
- automatic endpoint binding for React consumers; and
- a smaller, server-compatible utility bundle.

## Usage Patterns

### Validate Before Registration

Use the validation helper when the UI needs to decide whether registration can continue and may need the cohort name or message.

```typescript
const result = await validateAccessCode(email, code, endpoints)

if (!result.valid) {
  showError(result.message ?? 'The access code is not valid.')
} else {
  showCohort(result.cohort_name)
  continueRegistration()
}
```

### Consume After Registration

Use the consumption helper after the registration workflow has completed successfully. Do not consume a code merely because it validated if the user may still abandon registration.

```typescript
const result = await consumeAccessCode(email, code, endpoints)

if (result.consumed) {
  finishOnboarding()
} else {
  reportConsumptionIssue(result.message)
}
```

### Perform Both Operations As One Step

Use the combined helper when validation and consumption intentionally occur in one registration step.

```typescript
const result = await validateAndConsumeAccessCode(email, code, endpoints)

if (result.valid && result.consumed) {
  completeRegistration(result.cohort_name)
} else {
  showError(result.message ?? 'The access code could not be applied.')
}
```

## Operational Considerations

- Treat access codes as sensitive onboarding credentials and avoid logging the raw code.
- Pass the same email value to validation and consumption so the backend can enforce email-to-code association consistently.
- Prefer `consumeAccessCode` after registration success unless the product explicitly requires an atomic validate-and-consume interaction.
- Treat `valid: false` and `consumed: false` as application-level outcomes that require user-facing handling, not as unhandled exceptions.
- Provide endpoint URLs through configuration or the integration wrapper rather than hardcoding them in this utility.
- Keep the utility free of React and other client-only imports so it remains safe for server-side consumers.

## Dependency And Integration Summary

```mermaid
classDiagram
    class AccessCodeEndpoints {
        +string validateUrl
        +string consumeUrl
    }
    class AccessCodeValidationResponse {
        +boolean valid
        +string message
        +string cohort_name
    }
    class AccessCodeConsumptionResponse {
        +boolean success
        +boolean consumed
        +string message
        +string cohort_name
    }
    class AccessCodeClient {
        +validateAccessCode(email, code, endpoints)
        +consumeAccessCode(email, code, endpoints)
        +validateAndConsumeAccessCode(email, code, endpoints)
    }
    AccessCodeClient ..> AccessCodeEndpoints : receives
    AccessCodeClient ..> AccessCodeValidationResponse : returns
    AccessCodeClient ..> AccessCodeConsumptionResponse : returns
```

The module depends on two shared frontend-core concerns:

1. Access-code cohort response types provide the public result contracts.
2. `apiErrorMessage` converts structured API failures into readable messages while preserving a fallback for malformed or empty payloads.

No database, messaging, authentication, or persistence dependency is introduced by this utility. Those responsibilities belong to the API endpoints and the surrounding registration system.

## Testing Guidance

Tests for this module should inject deterministic endpoint URLs and mock `fetch`. The important scenarios are:

- successful validation with a cohort name;
- invalid validation returned with a message;
- validation endpoint returning a structured API error;
- validation network failure;
- successful consumption;
- failed consumption with `success: false` and `consumed: false`;
- combined flow stopping before consumption when validation fails;
- combined flow returning `consumed: true` after successful validation and consumption; and
- combined flow preserving the consumption failure message.

Because endpoint paths are supplied as data and no React context is created in this file, the core functions can be tested independently of a browser, React renderer, or runtime endpoint provider.
