# Api Service Core

## Purpose

Api Service Core is the application-facing API module in the OpenFrame OSS Library. It provides the shared Spring-based REST and GraphQL boundary for tenant administration, devices, agents, installers, users, organizations, invitations, knowledge bases, SSO, notifications, auditing, and RMM capabilities.

The module contains 228 indexed components under:

`openframe-api-service-core/src/main/java/com/openframe/api`

It is published as:

`com.openframe.oss:openframe-api-service-core:7.3.41`

Api Service Core coordinates transport handling, authentication and authorization, DTO mapping, GraphQL data loading, application services, audit processing, and integrations with data and infrastructure modules. It does not generally own persistence or low-level transport infrastructure; those responsibilities are delegated to surrounding OpenFrame modules.

## Architecture Overview

Api Service Core is organized around a layered API boundary:

```mermaid
flowchart TD
    Client["OpenFrame Client"] --> Rest["REST Controllers"]
    Client --> Graphql["GraphQL Schema and DGS Fetchers"]
    Rest --> Security["API Security and Authentication"]
    Graphql --> Security
    Security --> Dto["API DTOs and Relay Types"]
    Rest --> Services["API Services and Processors"]
    Graphql --> Services
    Dto --> Services
    Graphql --> Loaders["GraphQL DataLoaders"]
    Loaders --> Services
    Services --> Data["Mongo, Redis, Pinot, NATS, and Other Data Modules"]
    Services --> Audit["Audit and Notification Components"]
    Services --> External["External Providers and Package Sources"]
    Config["Api Config"] --> Rest
    Config --> Graphql
    Config --> Security
    Config --> Services
```

The module's request flow separates transport concerns from business coordination:

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Boundary as REST or GraphQL Boundary
    participant Security as API Security
    participant Service as API Service
    participant Data as Data and Integration Modules
    participant Audit as Audit Processing

    Client->>Boundary: Submit authenticated request
    Boundary->>Security: Resolve principal and permissions
    Security-->>Boundary: Approve request or reject access
    Boundary->>Service: Validate and map request data
    Service->>Data: Read or update domain data
    Data-->>Service: Return domain result
    Service->>Audit: Record relevant operation
    Service-->>Boundary: Return DTO or connection result
    Boundary-->>Client: Serialize REST or GraphQL response
```

## Core Responsibilities

- Expose authenticated REST controllers for API operations.
- Expose GraphQL queries, mutations, nested fields, and Relay node resolution.
- Resolve caller identity, tenant scope, permissions, and resource ownership.
- Provide request and response DTOs for API domains.
- Batch related GraphQL lookups through request-scoped DataLoaders.
- Coordinate user, SSO, installer, package-search, access, and agent-key services.
- Provide default extension processors for lifecycle events.
- Integrate API operations with persistence, audit, notification, and external-provider modules.
- Support optional capabilities such as Windows MDM, RMM operating-system updates, package search, and feature-flag-controlled APIs.

## Module Structure

The primary source root is:

`openframe-api-service-core/src/main/java/com/openframe/api`

| Component Area | Responsibility |
| --- | --- |
| `api-config` | Configures Spring, GraphQL scalars, authentication resolvers, OAuth initialization, HTTP access, and gateway security. |
| `api-controllers` | Provides the REST HTTP boundary for administration, devices, agents, installers, users, organizations, SSO, and related operations. |
| `api-datafetchers` | Implements the main GraphQL query, mutation, and nested-field boundary. |
| `api-datafetchers-mdm` | Exposes Windows MDM GraphQL operations when the MDM feature is enabled. |
| `api-datafetchers-rmm` | Exposes RMM commands, software, scripts, vulnerabilities, and operating-system update operations. |
| `api-dataloaders` | Batches GraphQL relationship lookups and prevents N+1 service or repository calls. |
| `api-dto-*` | Defines transport models for access, devices, invitations, installers, users, organizations, RMM, notifications, SSO, and other API domains. |
| `api-relay` | Resolves Relay node identifiers and polymorphic GraphQL assignment targets. |
| `api-security` | Applies permissions, tenant scope, node authorization, and ownership rules. |
| `api-service-*` | Coordinates application workflows for access, agent keys, installers, package search, users, and lifecycle processing. |
| `api-support` | Provides null-safe helpers for resolving and validating the current authenticated principal. |
| `api-tenant` | Adapts gateway-provided tenant headers to the tenant-domain service layer. |

## Core Components Documentation

The following references point to the corresponding source areas in the repository:

- [Api Service Core source root](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api)
- [Api Config](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/config)
- [Api Controllers](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/controller)
- [Api Datafetchers](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher)
- [Api Datafetchers RMM](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/rmm)
- [Api Dataloaders](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader)
- [Api DTOs](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/dto)
- [Api Relay](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/relay)
- [Api Security](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/security)
- [Api Services](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/service)
- [Api Support](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/support)
- [Api Tenant](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/tenant)

## Related Modules

Api Service Core relies on surrounding OpenFrame libraries for shared concerns such as access models, security, auditing, domain documents, persistence, notifications, event publishing, and cryptographic utilities. The module is consumed by OpenFrame services that need the common REST and GraphQL API implementation, including the OpenFrame OSS Tenant service.

For repository-level source and artifact information, see the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib).