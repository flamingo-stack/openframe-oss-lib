# Utils Access Code

The Utils Access Code module provides server-safe TypeScript utilities for validating and consuming registration access codes. It centralizes the HTTP request shape, response handling, API error extraction, and two-step access-code flow while keeping endpoint configuration outside the utility module.

The module is implemented in `openframe-frontend-core/src/utils/access-code-client.ts` and exports the `AccessCodeEndpoints` contract together with three asynchronous functions:

- `validateAccessCode`
- `consumeAccessCode`
- `validateAndConsumeAccessCode`

[View the source file](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/access-code-client.ts).

## Purpose and Scope

Utils Access Code is a small integration boundary between registration code and the access-code API. It is deliberately independent of React and does not decide where endpoint URLs come from. Callers provide the URLs through `AccessCodeEndpoints`, which makes the functions usable from browser code, server-safe bundles, tests, and the React integration layer without importing runtime context code.

The module is responsible for:

- Posting an email address and access code as JSON.
- Calling separate validation and consumption endpoints.
- Converting unsuccessful HTTP responses into user-facing result messages.
- Returning typed success and failure objects instead of propagating ordinary request errors.
- Composing validation and consumption into one registration operation when required.

The module is not responsible for:

- Constructing endpoint URLs.
- Rendering forms or displaying messages.
- Managing React state or context.
- Completing registration itself.
- Defining the access-code response schemas.

## Module Architecture

The module has three layers: endpoint configuration supplied by the caller, pure fetch-based utilities, and typed access-code responses defined by the access-code cohort types.

```mermaid
flowchart TD
    Caller["Registration Caller"] --> Endpoints["AccessCodeEndpoints"]
    Caller --> Utilities["Access Code Utilities"]
    Endpoints --> Utilities
    Utilities --> Validate["validateAccessCode"]
    Utilities --> Consume["consumeAccessCode"]
    Utilities --> Combined["validateAndConsumeAccessCode"]
    Validate --> ValidateApi["Validation API"]
    Consume --> ConsumeApi["Consumption API"]
    Combined --> Validate
    Combined --> Consume
    Validate --> ValidationResult["AccessCodeValidationResponse"]
    Consume --> ConsumptionResult["AccessCodeConsumptionResponse"]
    Combined --> CombinedResult["Combined Registration Result"]
```

### Server-Safe Design

`access-code-client.ts` contains no React imports and does not create a React context at module load time. This is important because the utilities are included in the server-safe `utils/index` bundle. React-specific endpoint binding belongs in `hooks/use-access-code-integration.ts`, where `useAccessCodeIntegration` obtains the configured access-code URLs from `EndpointsRuntimeContext`.

This separation prevents a server-side bundle from pulling in context initialization and protects SSR environments from attempting to execute React-only runtime code.

```mermaid
flowchart LR
    Runtime["EndpointsRuntimeContext"] --> Hook["useAccessCodeIntegration"]
    Hook --> Client["Server-Safe Access Code Client"]
    Direct["Direct Caller"] --> Client
    Client --> ServerBundle["utils/index Server Bundle"]
    Hook -.->|"React-only binding"| Runtime
```

## Public Contract

### AccessCodeEndpoints

`AccessCodeEndpoints` defines the two URLs required by the standalone utilities:

| Property | Type | Purpose |
| --- | --- | --- |
| `validateUrl` | `string` | Endpoint that validates an email and access code. |
| `consumeUrl` | `string` | Endpoint that marks a successfully used access code as consumed. |

The utilities do not hardcode route names. This allows each host application to supply its own API routing and keeps the client reusable across deployment environments.

### Request Shape

Both HTTP operations send the same JSON request body:

```json
{
  "email": "user@example.com",
  "code": "ABC123XY"
}
```

Each request uses `POST` and sets `Content-Type` to `application/json`.

### Response Types

The functions use the access-code cohort response types:

- `AccessCodeValidationResponse` represents whether a code is valid and may include a cohort name and message.
- `AccessCodeConsumptionResponse` represents whether the code was consumed and may include a success state and message.

The utility module imports these types from `types/access-code-cohorts`; it does not redefine their schemas.

## Validation Flow

`validateAccessCode(email, code, endpoints)` sends a validation request and returns an `AccessCodeValidationResponse`.

1. The caller supplies the email, code, and endpoint configuration.
2. The function posts the credentials to `endpoints.validateUrl`.
3. If the HTTP response is successful, the JSON body is returned as the validation response.
4. If the response is unsuccessful, the function attempts to parse the response body and passes it to `apiErrorMessage`.
5. Any thrown error is converted into `{ valid: false, message }`.

```mermaid
flowchart TD
    Start["Validation Requested"] --> Request["POST validateUrl"]
    Request --> HttpCheck{{"HTTP Response OK?"}}
    HttpCheck -->|"Yes"| ParseSuccess["Parse Validation JSON"]
    ParseSuccess --> ReturnSuccess["Return AccessCodeValidationResponse"]
    HttpCheck -->|"No"| ParseFailure["Parse Error JSON When Available"]
    ParseFailure --> Message["Build Error Message with apiErrorMessage"]
    Message --> ReturnFailure["Return valid false and message"]
    Request --> NetworkError["Network or Parsing Error"]
    NetworkError --> ReturnFailure
```

A failed validation request is represented as a normal result rather than a rejected promise. Consumers can therefore use the `valid` flag and message for registration feedback without requiring a separate error boundary for expected request failures.

## Consumption Flow

`consumeAccessCode(email, code, endpoints)` sends a consumption request to `endpoints.consumeUrl`. It should be called only after registration has completed successfully because consumption marks the access code as used and prevents further use.

Successful responses are returned unchanged. Request failures become a consistent failure response with:

- `success: false`
- `consumed: false`
- An error message derived from the API response or a fallback message

```mermaid
sequenceDiagram
    participant Registration as Registration Flow
    participant Client as Access Code Client
    participant API as Consumption API

    Registration->>Client: consumeAccessCode(email, code, endpoints)
    Client->>API: POST consumeUrl with JSON credentials
    API-->>Client: Consumption response
    Client-->>Registration: AccessCodeConsumptionResponse
```

## Combined Validation and Consumption

`validateAndConsumeAccessCode(email, code, endpoints)` is a convenience operation for flows that need to validate and immediately consume a code.

The function performs the operations sequentially:

1. Call `validateAccessCode`.
2. Return the validation result immediately when `valid` is false.
3. Call `consumeAccessCode` only when validation succeeds.
4. Merge the validation result with the consumption state.
5. Report an access-granted message when consumption succeeds; otherwise preserve the consumption error or validation message.

```mermaid
flowchart TD
    Begin["Combined Flow Started"] --> Validate["Validate Access Code"]
    Validate --> Valid{{"Validation Valid?"}}
    Valid -->|"No"| StopInvalid["Return Validation Failure"]
    Valid -->|"Yes"| Consume["Consume Access Code"]
    Consume --> Consumed{{"Consumption Succeeded?"}}
    Consumed -->|"Yes"| Granted["Return valid and consumed with Access Granted Message"]
    Consumed -->|"No"| FailedConsume["Return valid with Consumption Failure"]
```

### Atomicity Consideration

The combined function is sequential, not transactional. Validation can succeed while consumption fails because of a later network error, server error, or concurrent use. Callers should treat `valid` and `consumed` as separate pieces of state and should grant the final registration outcome only when both indicate success.

## Error Handling

The utilities use two error-handling paths:

### HTTP Errors

When `response.ok` is false, the function attempts `response.json()` and passes the parsed value to `apiErrorMessage`. If the body is not valid JSON, the body is treated as unavailable and the fallback message is used.

The validation fallback is `Validation request failed`; the consumption fallback is `Consumption request failed`.

### Network and Runtime Errors

Errors thrown by `fetch`, response parsing, or other runtime operations are caught. If the caught value is an `Error`, its message is returned. Otherwise, the functions use their generic fallback messages:

- `Validation failed`
- `Consumption failed`

This behavior means the public functions normally resolve to typed failure objects rather than reject for ordinary request failures.

## Integration Guidance

### Direct Utility Usage

A non-React caller can provide endpoint configuration directly:

```typescript
import {
  validateAccessCode,
  consumeAccessCode,
} from './utils/access-code-client';

const endpoints = {
  validateUrl: '/api/access-codes/validate',
  consumeUrl: '/api/access-codes/consume',
};

const validation = await validateAccessCode(
  'user@example.com',
  'ABC123XY',
  endpoints,
);

if (validation.valid) {
  // Complete registration before consuming the code.
  const consumption = await consumeAccessCode(
    'user@example.com',
    'ABC123XY',
    endpoints,
  );

  if (consumption.consumed) {
    // Continue with the post-registration success path.
  }
}
```

The endpoint paths in this example are illustrative caller-provided values. The utility module itself does not define or validate route names.

### Registration-Oriented Usage

When validation and consumption are intentionally part of one operation, use the combined helper and require both result flags:

```typescript
import { validateAndConsumeAccessCode } from './utils/access-code-client';

const result = await validateAndConsumeAccessCode(
  'user@example.com',
  'ABC123XY',
  endpoints,
);

if (result.valid && result.consumed) {
  // Grant the final access-code-based registration outcome.
} else {
  // Display result.message when available.
}
```

For a flow where registration must complete before the code is consumed, call the two functions independently instead of using the combined helper.

## Component Responsibilities

| Component | Responsibility | Boundary |
| --- | --- | --- |
| `AccessCodeEndpoints` | Describes validation and consumption URLs. | Configuration is supplied by callers. |
| `validateAccessCode` | Validates email and code and normalizes failures. | Does not consume the code. |
| `consumeAccessCode` | Marks a code as used after successful registration. | Should not be called prematurely. |
| `validateAndConsumeAccessCode` | Composes validation followed by consumption. | Does not provide transaction rollback. |
| `apiErrorMessage` | Converts API failure payloads into messages. | Imported from the shared utility layer. |
| `AccessCodeValidationResponse` | Types validation results. | Defined by access-code cohort types. |
| `AccessCodeConsumptionResponse` | Types consumption results. | Defined by access-code cohort types. |
| `useAccessCodeIntegration` | Binds runtime endpoint configuration for React callers. | Lives outside this server-safe utility module. |

## Operational Invariants

- Validation and consumption always use `POST`.
- Both operations send the same email and code fields.
- Endpoint URLs are dependency-injected through `AccessCodeEndpoints`.
- React context is not imported into the standalone client.
- A failed validation prevents the combined helper from attempting consumption.
- Successful validation alone does not mean the code has been consumed.
- Final success in the combined flow requires both `valid` and `consumed` to be true.
- Consumption should occur only after successful registration when the registration flow requires that ordering.

## Testing Considerations

Tests for Utils Access Code should exercise the public behavior rather than implementation details:

- Confirm validation sends a `POST` request to `validateUrl` with the expected JSON body.
- Confirm consumption sends a `POST` request to `consumeUrl` with the expected JSON body.
- Confirm successful JSON responses are returned.
- Confirm non-OK responses use API-provided error information when available.
- Confirm invalid JSON error bodies fall back safely.
- Confirm network failures resolve to the documented failure shapes.
- Confirm combined validation stops before consumption when validation is invalid.
- Confirm combined validation exposes the consumption result and message.
- Confirm the module can be imported without React runtime initialization.

## Summary

Utils Access Code is the server-safe access-code HTTP boundary for the frontend library. Its dependency-injected endpoints keep routing configurable, its typed results make registration decisions explicit, and its separation from React context allows the same request utilities to work in browser and server-safe bundles. The most important integration rule is to distinguish validation from consumption: validation authorizes the code, while consumption permanently records its use.
