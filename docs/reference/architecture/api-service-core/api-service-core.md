# Api Service Core

Api Service Core is the Spring-based application layer for the OpenFrame API. It is published as the `com.openframe.oss:openframe-api-service-core` Maven artifact at version `7.3.41`.

The module connects REST and GraphQL transport adapters with application services, authentication context, DTOs, data loaders, processors, and shared persistence or integration modules. It contains 163 components under:

`openframe-api-service-core/src/main/java/com/openframe/api`

## Purpose

Api Service Core provides the API-facing behavior for:

- REST controllers and request handling.
- Netflix DGS GraphQL queries, mutations, and field resolvers.
- Request and response DTOs for API contracts.
- Batched GraphQL data loading.
- Relay identifier and assignable-target resolution.
- Tenant and authenticated-principal access.
- Agent-key, user, package-search, SSO, and processor services.
- API configuration, custom GraphQL scalars, OAuth setup, and security integration.
- RMM operations such as scripts, software, operating-system updates, and device commands.

The module keeps transport concerns close to the API boundary while delegating persistence, domain rules, external integrations, and infrastructure concerns to specialized services and shared OpenFrame modules.

## Architecture Overview

```mermaid
flowchart LR
    Client["API Client"] --> Rest["REST Controllers"]
    Client --> GraphQL["GraphQL Datafetchers"]
    Rest --> DTO["API DTOs"]
    GraphQL --> DTO
    GraphQL --> Loaders["GraphQL Dataloaders"]
    Rest --> Services["Application Services"]
    GraphQL --> Services
    Loaders --> Services
    Services --> Support["API Support and Tenant Context"]
    Services --> Config["API Configuration"]
    Services --> Data["Repositories and Shared Data Modules"]
    Services --> External["External APIs and Agent Integrations"]
    Services --> Processors["Lifecycle Processors"]
    Processors --> Audit["Audit and Post-Operation Handling"]
```

## Request Flow

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Adapter as REST or GraphQL Adapter
    participant Context as Auth and Tenant Context
    participant Service as Application Service
    participant Data as Repository or Integration
    participant Processor as Lifecycle Processor

    Client->>Adapter: Submit API request
    Adapter->>Context: Resolve authenticated identity and tenant
    Adapter->>Service: Validate and delegate operation
    Service->>Data: Read or modify domain data
    Data-->>Service: Return domain result
    Service->>Processor: Run optional post-operation hook
    Processor-->>Service: Complete processing
    Service-->>Adapter: Return API result
    Adapter-->>Client: Serialize response
```

## Repository Structure

| Area | Location | Components | Responsibility |
| --- | --- | ---: | --- |
| Api Config | `com.openframe.api` configuration packages | 10 | Spring Boot, DGS, GraphQL scalar, OAuth, HTTP, and security configuration |
| Api Controllers | `com.openframe.api.controller` | 15 | REST endpoints and HTTP request handling |
| Api Datafetchers | `com.openframe.api.datafetcher` | 17 | GraphQL queries, mutations, field resolution, pagination, and service delegation |
| Api Datafetchers RMM | `com.openframe.api.datafetcher.rmm` | 17 | GraphQL access to RMM operations |
| Api Dataloaders | API data-loader packages | 18 | Batched related-object and aggregate loading |
| Api DTO | `com.openframe.api.dto` | 9 plus domain DTO areas | API request, response, filter, pagination, and integration models |
| Api Relay | Relay integration packages | 3 | Relay node loading and GraphQL target-type resolution |
| Api Service Core Services | API service packages | 2 | SSO configuration, domain validation, encryption, and lifecycle coordination |
| Api Service Agentkey | Agent-key service packages | 3 | Common provider boundary for registration and log keys |
| Api Service Packagesearch | Package-search service packages | 7 | Package-manager abstraction and normalized search results |
| Api Service Processor | Processor packages | 4 | Default post-operation lifecycle hooks |
| Api Service User | User service package | 1 | User lookup, mutation, deletion, ownership transfer, audit, and notification coordination |
| Api Support | `com.openframe.api.support` | 1 | Authenticated-principal validation and identity access |
| Api Tenant | Tenant provider packages | 1 | Reads gateway-provided tenant metadata from HTTP requests |

## Core Components Documentation

### Api Config

Api Config establishes the shared Spring application context. It provides application beans, MVC and GraphQL argument resolution, custom GraphQL scalars, OAuth client initialization, outbound HTTP access, and gateway-backed security configuration.

### Api Controllers

Api Controllers expose REST operations for platform information, tenant administration, agent and device actions, knowledge-base media, and operational controls. Controllers validate and translate requests before delegating to application services.

### Api Datafetchers

Api Datafetchers implement the primary GraphQL boundary for devices, assignments, knowledge-base content, audit logs, notifications, organizations, users, time tracking, tools, tags, and related resources. They handle Relay IDs, cursor arguments, validation, DataLoader access, and service delegation.

### Api Datafetchers RMM

Api Datafetchers RMM expose GraphQL operations for remote monitoring and management features, including device commands, scripts, schedules, software, operating-system updates, vulnerability inventory, and package operations.

### Api Dataloaders

Api Dataloaders batch related-object and aggregate lookups to avoid GraphQL N+1 queries. They preserve request-key ordering and route tenant-aware lookups through repositories or application services.

### Api DTO

Api DTO defines the typed API boundary. Its domain areas include assignments, audit, devices, force operations, invitations, knowledge base, notifications, OAuth, OIDC, organizations, package search, RMM operating-system updates, time tracking, tools, software updates, and users.

### Api Relay

Api Relay maps GraphQL Relay identifiers to domain objects and resolves assignable-target GraphQL types. It separates client-facing node identity from domain-specific identifiers and service lookups.

### Api Service Core Services

Api Service Core Services coordinate SSO configuration and related policies. Responsibilities include domain validation, secret encryption and decryption, default password-login configuration, persistence coordination, and post-change processing.

### Api Service Agentkey

Api Service Agentkey provides a common `AgentKeyProvider` boundary for reading and rotating registration keys and log keys. Provider implementations delegate key management to the corresponding domain services.

### Api Service Packagesearch

Api Service Packagesearch normalizes package discovery across Homebrew, Chocolatey, and winget. It selects package-manager clients, maps catalog results into API DTOs, handles package details and versions, and translates source failures into API-level exceptions.

### Api Service Processor

Api Service Processor supplies default lifecycle hooks for agent registration secrets, invitations, SSO configuration, and user operations. The defaults provide safe extension points that can be replaced by application-specific implementations.

### Api Service User

Api Service User centralizes tenant-aware user management. It supports lookup, pagination, updates, deletion, anonymization, ownership transfer, audit recording, SSO cleanup, and notification delivery.

### Api Support

Api Support provides null-safe access to authenticated GraphQL principals. It validates tenant and user identifiers and prevents machine principals from being treated as human users.

### Api Tenant

Api Tenant bridges gateway request metadata into application tenant resolution. `GatewayTenantDomainProvider` reads the `X-Tenant-Domain` header from the active servlet request and exposes it through the tenant-provider abstraction.

## Integration Boundaries

Api Service Core commonly collaborates with:

- `openframe-api-lib` for shared API contracts and domain-facing API types.
- Mongo, Redis, Pinot, Loki, Kafka, and NATS data modules for persistence and messaging.
- Authorization, security, gateway, audit, notification, and core foundation modules.
- External API and agent integrations used by RMM and package-management operations.

Because the module publishes shared API contracts and service components consumed by OpenFrame applications, changes to public DTOs, GraphQL behavior, controller contracts, or service interfaces should be treated as cross-module compatibility changes.