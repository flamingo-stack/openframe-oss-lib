# Repository Oauth

The Repository Oauth module provides the MongoDB persistence boundary for OAuth tokens. It exposes a Spring Data repository for storing and retrieving `OAuthToken` documents by their access-token and refresh-token values.

This module contains one core component: `OAuthTokenRepository`. It is part of the synchronous MongoDB data layer and is intended to be consumed by application or service components that manage OAuth credentials.

## Purpose and Scope

Repository Oauth has a deliberately narrow responsibility:

- Define the persistence interface for OAuth token documents.
- Integrate the OAuth token model with Spring Data MongoDB.
- Provide lookup operations for access-token and refresh-token values.
- Return nullable query results through `Optional<OAuthToken>` rather than exposing `null` directly.

Token issuance, token validation policy, refresh workflows, authorization decisions, and HTTP endpoint behavior are outside this module. Those concerns belong to higher-level API, security, or service components.

## Module Location

The implementation is located at:

`openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/oauth/OAuthTokenRepository.java`

The repository belongs to the `com.openframe.data.repository.oauth` package and uses the OAuth token document type from `com.openframe.data.document.oauth.OAuthToken`.

## Architecture Overview

Repository Oauth sits between application services and MongoDB. Spring Data supplies the concrete implementation at runtime from the repository interface and its query-method signatures.

```mermaid
flowchart LR
    Service["OAuth-aware service"] --> Repository["OAuthTokenRepository"]
    Repository --> SpringData["Spring Data MongoDB"]
    SpringData --> MongoDB["MongoDB OAuth token collection"]
    TokenModel["OAuthToken document model"] --> Repository
```

The interface does not contain handwritten database code. Spring Data interprets the method names and creates the corresponding query operations.

## Core Component

### OAuthTokenRepository

`OAuthTokenRepository` is a Spring-managed repository interface with the following characteristics:

- Annotated with `@Repository`, making it eligible for component discovery and repository-layer exception translation.
- Extends `MongoRepository<OAuthToken, String>`.
- Uses `OAuthToken` as its persisted entity type.
- Uses `String` as the entity identifier type.
- Inherits standard CRUD, pagination, sorting, and existence operations from `MongoRepository`.
- Adds targeted lookup methods for access and refresh tokens.

The declared contract is:

```java
@Repository
public interface OAuthTokenRepository extends MongoRepository<OAuthToken, String> {
    Optional<OAuthToken> findByAccessToken(String accessToken);

    Optional<OAuthToken> findByRefreshToken(String refreshToken);
}
```

## Repository Operations

### Find by Access Token

`findByAccessToken(String accessToken)` returns the OAuth token document associated with an access-token value.

The method follows Spring Data's derived-query convention. The `AccessToken` property segment maps to the `accessToken` property on `OAuthToken`; no explicit query annotation is required.

Result behavior:

- A matching document produces `Optional<OAuthToken>` containing the document.
- No matching document produces `Optional.empty()`.
- The method does not define behavior for multiple matching documents. The data model should therefore enforce the intended uniqueness of access tokens where appropriate.

### Find by Refresh Token

`findByRefreshToken(String refreshToken)` returns the OAuth token document associated with a refresh-token value.

As with the access-token lookup, Spring Data derives the query from the method name and maps `RefreshToken` to the `refreshToken` property on `OAuthToken`.

Result behavior:

- A matching document produces `Optional<OAuthToken>` containing the document.
- No matching document produces `Optional.empty()`.
- Multiple matches are not part of the repository contract; refresh-token uniqueness should be handled by the persistence model or its indexes.

### Inherited MongoRepository Operations

Because the interface extends `MongoRepository<OAuthToken, String>`, callers also receive the standard Spring Data repository contract, including operations equivalent to:

- Save and update an OAuth token document.
- Retrieve a document by its identifier.
- Check whether a document exists.
- Delete a document or delete all documents.
- Retrieve all documents or retrieve a page of documents.
- Count persisted documents.

The inherited API should be used according to the lifecycle needs of the calling service. The module itself does not add custom lifecycle rules, expiration handling, or token rotation behavior.

## Query and Data Flow

The following flow describes a typical lookup initiated by an OAuth-aware service.

```mermaid
sequenceDiagram
    participant Service as OAuth-aware service
    participant Repository as OAuthTokenRepository
    participant SpringData as Spring Data MongoDB
    participant Database as MongoDB
    Service->>Repository: findByAccessToken(accessToken)
    Repository->>SpringData: Execute derived query
    SpringData->>Database: Match accessToken
    Database-->>SpringData: OAuthToken document or no result
    SpringData-->>Repository: Optional<OAuthToken>
    Repository-->>Service: Return lookup result
```

A refresh-token lookup follows the same path, with `refreshToken` replacing `accessToken`.

## Integration Boundaries

### OAuthToken Document

The repository is parameterized by `OAuthToken`, which is the persistence model it reads and writes. The document model determines the available properties, identifier representation, and MongoDB mapping details. This module relies on that model's `accessToken` and `refreshToken` properties for derived queries.

### Spring Data MongoDB

Spring Data MongoDB provides the runtime repository implementation. It translates the interface and method names into MongoDB operations and manages the repository proxy through Spring configuration.

### MongoDB Infrastructure

The repository depends on the MongoDB infrastructure configured by the broader synchronous data module. Connection settings, database selection, conversion behavior, transaction configuration, and index management are not defined in `OAuthTokenRepository`.

### Calling Services

Higher-level services are responsible for deciding when to:

- Create or update a token document.
- Retrieve a token for authentication or refresh.
- Reject expired, revoked, or otherwise invalid tokens.
- Remove obsolete credentials.
- Handle database failures and translate them into application-level errors.

Repository Oauth only supplies the persistence contract needed by those services.

## Process Flows

### Access-Token Resolution

```mermaid
flowchart TD
    Request["OAuth-protected request"] --> Service["OAuth-aware service"]
    Service --> Lookup["findByAccessToken"]
    Lookup --> Match{{"Token document found?"}}
    Match -->|"Yes"| Validate["Apply expiration and authorization rules"]
    Match -->|"No"| Reject["Reject unresolved token"]
    Validate --> Decision{{"Token is valid?"}}
    Decision -->|"Yes"| Continue["Continue request processing"]
    Decision -->|"No"| Reject
```

The repository only performs the lookup represented by `findByAccessToken`. Validation and rejection decisions remain with the calling security or service layer.

### Refresh-Token Resolution

```mermaid
flowchart TD
    Refresh["Refresh request"] --> Service["OAuth-aware service"]
    Service --> Lookup["findByRefreshToken"]
    Lookup --> Match{{"Token document found?"}}
    Match -->|"Yes"| Check["Apply refresh and expiration rules"]
    Match -->|"No"| Invalid["Reject refresh request"]
    Check --> Rotate{{"Refresh is allowed?"}}
    Rotate -->|"Yes"| Save["Persist token changes"]
    Rotate -->|"No"| Invalid
    Save --> Response["Return refreshed credentials"]
```

This flow illustrates a possible consumer workflow, not behavior implemented by the repository itself.

## Persistence and Consistency Considerations

### Token Uniqueness

Access tokens and refresh tokens are lookup keys. If the application assumes that each value identifies at most one OAuth token document, the MongoDB schema should enforce that assumption with appropriate unique indexes. The repository interface does not create or declare those indexes.

### Optional Results

Consumers should explicitly handle the empty result case. An absent token is a normal lookup outcome and should not be treated as a repository implementation failure.

```java
Optional<OAuthToken> token = repository.findByAccessToken(accessToken);

OAuthToken resolvedToken = token.orElseThrow(() -> new IllegalArgumentException("Token not found"));
```

The exception type and error response in production code should be selected by the consuming service's contract rather than by the repository layer.

### Sensitive Data

OAuth tokens are credentials. Callers should avoid logging access-token and refresh-token values, and should apply the system's existing secret-handling, redaction, retention, and access-control policies. Repository Oauth does not perform masking or encryption in the shown interface.

### Expiration and Revocation

The repository does not automatically filter expired or revoked tokens. A successful lookup means only that a document matched the requested token value. Consumers must evaluate expiration, revocation, tenant scope, client identity, and any other applicable security attributes.

## Error Handling

Spring Data and the configured MongoDB driver may raise data-access exceptions for connection failures, timeouts, serialization problems, or write conflicts. The repository interface does not catch or translate these failures explicitly.

A calling service should distinguish between:

- An empty `Optional`, which indicates no matching document.
- A data-access exception, which indicates that the lookup could not be completed reliably.
- A matched document that fails application-level token validation.

## Testing Guidance

Tests for Repository Oauth should verify both the derived-query contract and the behavior expected by its consumers.

Recommended coverage includes:

- Finding a token by an exact access-token value.
- Returning an empty result for an unknown access-token value.
- Finding a token by an exact refresh-token value.
- Returning an empty result for an unknown refresh-token value.
- Verifying identifier-based inherited repository operations when those operations are used by a consumer.
- Verifying uniqueness and index assumptions through persistence integration tests.
- Confirming that token values are not emitted in logs or test diagnostics.

A repository integration test should use the same MongoDB mapping and configuration conventions as the synchronous data layer so that property names and conversions are exercised realistically.

## Operational Considerations

- Ensure the MongoDB connection and repository scanning configuration includes this package.
- Provision indexes appropriate for access-token and refresh-token lookups before relying on production-scale traffic.
- Monitor query latency and database availability because authentication and refresh paths may be request-critical.
- Treat token documents as sensitive data in backups, diagnostics, and administrative tooling.
- Coordinate schema changes with all services that consume the published data modules.

## Summary

Repository Oauth is a small but security-sensitive persistence boundary. Its single interface, `OAuthTokenRepository`, combines the standard `MongoRepository` contract with two derived queries: one for access tokens and one for refresh tokens. Spring Data MongoDB supplies the implementation, while higher-level security and application services remain responsible for token validity, lifecycle, authorization, error mapping, and secret protection.
