# Oauth Repository

The Oauth Repository module provides the MongoDB persistence boundary for OAuth token records in OpenFrame. It is a small Spring Data repository whose contract is defined by `OAuthTokenRepository`: standard CRUD operations are inherited from `MongoRepository`, while access-token and refresh-token lookups are exposed as derived query methods.

The module is located in `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/oauth/OAuthTokenRepository.java` and contains one core component: `OAuthTokenRepository`.

## Purpose And Scope

The Oauth Repository module is responsible for:

- Representing the persistence contract for `OAuthToken` documents.
- Connecting the OAuth token document type to Spring Data MongoDB.
- Providing lookup operations by access token and refresh token.
- Returning an `Optional<OAuthToken>` for each token lookup, so a missing record is represented explicitly.
- Inheriting standard create, read, update, and delete operations from `MongoRepository`.

The module does not contain token issuance, token refresh policy, authorization decisions, HTTP endpoints, or token validation logic. Those concerns belong to the services that consume this repository and to the security and API layers around it.

## Architectural Position

Oauth Repository belongs to the synchronous MongoDB data-access area. Its dependency direction is intentionally narrow: the repository depends on the `OAuthToken` document model and Spring Data MongoDB, while application services depend on the repository interface.

```mermaid
flowchart LR
    Service["OAuth-Aware Service"] --> Repository["OAuthTokenRepository"]
    Repository --> SpringData["Spring Data MongoRepository"]
    Repository --> Document["OAuthToken Document"]
    SpringData --> MongoDB["MongoDB Collection"]
```

The interface is a persistence port from the perspective of application code. Spring Data supplies the runtime implementation, so the module does not require a handwritten repository implementation for its declared operations.

## Core Component

### OAuthTokenRepository

`OAuthTokenRepository` is a Spring-managed repository interface in the `com.openframe.data.repository.oauth` package.

Its declaration has three important characteristics:

1. `@Repository` marks the interface as a persistence component for component scanning and exception translation.
2. `MongoRepository<OAuthToken, String>` supplies the standard repository contract and identifies `String` as the entity identifier type.
3. The two finder methods use Spring Data method-name derivation to query token fields.

```java
@Repository
public interface OAuthTokenRepository extends MongoRepository<OAuthToken, String> {
    Optional<OAuthToken> findByAccessToken(String accessToken);

    Optional<OAuthToken> findByRefreshToken(String refreshToken);
}
```

### Repository Contract

| Operation | Return type | Query intent |
|---|---|---|
| Inherited CRUD operations | Spring Data repository types | Create, retrieve, update, and delete `OAuthToken` records by identifier or entity |
| `findByAccessToken` | `Optional<OAuthToken>` | Find a token record whose `accessToken` property matches the supplied value |
| `findByRefreshToken` | `Optional<OAuthToken>` | Find a token record whose `refreshToken` property matches the supplied value |

The method names require the `OAuthToken` document to expose properties named `accessToken` and `refreshToken`. The repository does not declare sorting, pagination, projections, aggregation, or custom update operations.

## Query And Data Flow

A caller supplies a token value to one of the derived query methods. Spring Data interprets the method name, creates the corresponding MongoDB query, maps the matching document to `OAuthToken`, and returns either a populated or empty `Optional`.

```mermaid
sequenceDiagram
    participant Caller as "OAuth-Aware Service"
    participant Repo as "OAuthTokenRepository"
    participant Spring as "Spring Data MongoDB"
    participant Store as "MongoDB"
    Caller->>Repo: findByAccessToken(accessToken)
    Repo->>Spring: Execute derived query
    Spring->>Store: Match accessToken field
    Store-->>Spring: OAuthToken document or no match
    Spring-->>Repo: Optional<OAuthToken>
    Repo-->>Caller: Present or empty result
```

The refresh-token path follows the same sequence, substituting `findByRefreshToken` and the `refreshToken` property.

## Runtime Behavior

### Application Startup

During application startup, Spring scans the package containing the repository. The `@Repository` annotation identifies the interface as a data-access component, while Spring Data creates a proxy implementation based on the extended `MongoRepository` contract and the declared finder methods.

### Query Derivation

Spring Data derives the finder queries from the method names:

- `findByAccessToken` maps to an equality match on the `accessToken` property.
- `findByRefreshToken` maps to an equality match on the `refreshToken` property.

No query annotation or custom implementation is present in the module. Query behavior therefore follows the configured Spring Data MongoDB mapping and repository conventions.

### Missing Records

Both finder methods return `Optional<OAuthToken>`. A caller must handle the empty case instead of assuming that a token exists. This keeps absence distinct from a database error and allows the consuming service to choose the appropriate response, such as rejecting an invalid or expired credential.

### Persistence Errors

Database connectivity, mapping, and persistence failures are handled through the normal Spring Data and Spring repository exception model. The repository itself does not catch, translate, retry, or suppress those failures beyond the behavior supplied by the framework.

## Component Interaction

The following view separates the repository contract from the framework-provided implementation and the database entity mapping.

```mermaid
flowchart TD
    Input["Token Value"] --> Method{{"Access or refresh lookup?"}}
    Method -->|"Access token"| Access["findByAccessToken"]
    Method -->|"Refresh token"| Refresh["findByRefreshToken"]
    Access --> Proxy["Spring Data Repository Proxy"]
    Refresh --> Proxy
    Proxy --> Mapping["OAuthToken Mapping"]
    Mapping --> Database["MongoDB Document Store"]
    Database --> Result["Optional<OAuthToken>"]
```

The repository does not decide whether the returned token is valid for a request. It only retrieves the matching record. Token lifecycle checks, expiration handling, tenant or principal checks, and authorization decisions must be applied by the calling service according to the surrounding security design.

## Inherited Repository Capabilities

Because the interface extends `MongoRepository<OAuthToken, String>`, consumers receive the standard Spring Data repository operations in addition to the two specialized finders. The exact inherited API is supplied by the framework version used by the application, but its role is to support entity persistence and retrieval using a `String` identifier.

This inheritance also means that the module remains compatible with normal Spring Data repository injection patterns. A service can depend on `OAuthTokenRepository` rather than on a concrete implementation, which keeps persistence details out of service code.

## Data And Consistency Considerations

The available component defines lookup methods but does not declare indexes, uniqueness constraints, encryption, retention policies, or transaction boundaries. Those behaviors may be configured by the `OAuthToken` mapping, MongoDB configuration, deployment configuration, or calling services, but they are not established by this repository interface alone.

For reliable token lookup in production, maintainers should verify the following outside this module:

- The `OAuthToken` document maps both lookup properties to the intended persisted fields.
- Access-token and refresh-token values have the required uniqueness and indexing guarantees.
- Sensitive token values are protected according to the platform's security requirements.
- Callers handle empty results and persistence failures consistently.
- Lifecycle operations such as revocation and expiration are enforced by the consuming security flow.

## Usage Pattern

A service should inject the repository interface and explicitly handle the `Optional` result. The repository should remain focused on persistence rather than becoming the location for authentication policy.

```java
@Service
public class OAuthTokenLookupService {
    private final OAuthTokenRepository tokenRepository;

    public OAuthTokenLookupService(OAuthTokenRepository tokenRepository) {
        this.tokenRepository = tokenRepository;
    }

    public Optional<OAuthToken> findByAccessToken(String accessToken) {
        return tokenRepository.findByAccessToken(accessToken);
    }
}
```

The example illustrates dependency injection and result propagation only. It does not imply that a production service should return a token without applying expiration, revocation, identity, or authorization checks.

## Process Flow

```mermaid
flowchart TD
    Request["Incoming OAuth-Protected Request"] --> Extract["Extract Presented Token"]
    Extract --> Lookup["Call Oauth Repository Finder"]
    Lookup --> Found{{"Matching OAuthToken exists?"}}
    Found -->|"No"| Reject["Reject or Challenge Request"]
    Found -->|"Yes"| Validate["Apply Service-Level Token Checks"]
    Validate --> Valid{{"Token accepted?"}}
    Valid -->|"No"| Reject
    Valid -->|"Yes"| Continue["Continue Request Processing"]
```

The first three repository-specific steps are the lookup boundary. The validation and request decision steps are deliberately outside the repository because they require application and security context that the persistence interface does not own.

## Testing And Maintenance Guidance

Tests for consumers of this module should cover at least:

- A matching access token returns a populated `Optional`.
- A non-matching access token returns `Optional.empty()`.
- A matching refresh token returns a populated `Optional`.
- A non-matching refresh token returns `Optional.empty()`.
- Consumer code handles repository failures without treating them as ordinary missing-token results.

When changing this interface, maintainers should consider the persisted property names, Spring Data method derivation rules, MongoDB indexes, and every service that injects the repository. Changes to the `OAuthToken` document or finder signatures can affect both runtime query behavior and security-sensitive authentication flows.

## Summary

Oauth Repository is the MongoDB repository boundary for OAuth token records. Its single interface, `OAuthTokenRepository`, combines framework-provided CRUD support with two derived equality lookups: one by access token and one by refresh token. The module intentionally stops at persistence, leaving token validation, lifecycle policy, and authorization decisions to higher layers.
