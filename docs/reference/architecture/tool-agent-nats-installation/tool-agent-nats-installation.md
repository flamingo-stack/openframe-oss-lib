# Tool Agent Nats Installation

The Tool Agent Nats Installation module supplies the registration-secret abstraction used when an integrated tool must enroll an OpenFrame tool agent. Its current implementation retrieves a Fleet MDM enrollment secret from the configured Fleet MDM integration and presents it through a small, tool-agnostic interface.

The module is published as `com.openframe.oss:openframe-tool-agent-nats-installation` at version `7.3.41`. Although the module participates in the tool-agent installation path, the two components documented here do not create a NATS connection or publish messages themselves. They resolve the secret that a higher-level installation or agent-registration workflow can consume.

## Purpose and Scope

The module has two responsibilities:

- Define the `ToolAgentRegistrationSecretRetriever` contract for obtaining a tool identifier and its registration secret.
- Implement that contract for Fleet MDM through `FleetMdmAgentRegistrationSecretRetriever`.

The implementation is enabled only when the `openframe.integration.tool.enabled` property is set to `true`. When enabled, it validates tenant configuration during Spring startup and performs the Fleet MDM lookup when `getSecret()` is called.

## Architecture Overview

The module is intentionally small and follows a ports-and-adapter shape. The interface is the port consumed by installation code, while the Fleet MDM retriever is the adapter that translates OpenFrame integration configuration into a Fleet MDM API call.

```mermaid
flowchart LR
    InstallationFlow["Tool Agent Installation Flow"] --> Retriever["ToolAgentRegistrationSecretRetriever"]
    Retriever --> FleetRetriever["FleetMdmAgentRegistrationSecretRetriever"]
    FleetRetriever --> IntegratedToolService["IntegratedToolService"]
    FleetRetriever --> ToolUrlService["ToolUrlService"]
    FleetRetriever --> FleetClient["FleetMdmClient"]
    FleetClient --> FleetMdm["Fleet MDM API"]
    FleetRetriever --> Secret["Enrollment Secret"]
    Secret --> InstallationFlow
```

### Component Responsibilities

| Component | Responsibility |
| --- | --- |
| `ToolAgentRegistrationSecretRetriever` | Defines the `getToolId()` and `getSecret()` operations required by a registration-secret provider. |
| `FleetMdmAgentRegistrationSecretRetriever` | Resolves the Fleet MDM integration, constructs a Fleet MDM client, retrieves the enrollment secret, and converts failures into the module's internal error type. |
| `IntegratedToolService` | Supplies the configured integrated tool identified by `fleetmdm-server`. |
| `ToolUrlService` | Supplies the API URL associated with the integrated tool. |
| `FleetMdmClient` | Performs the Fleet MDM API operation that returns the enrollment secret. |
| `FleetTenantHeader` | Validates the relationship between multi-tenancy configuration and the tenant identifier before use. |

`IntegratedToolService`, `ToolUrlService`, `FleetMdmClient`, and `FleetTenantHeader` are supplied by other OpenFrame library modules. This module depends on their contracts but does not duplicate their persistence, HTTP, or tenant-header behavior.

## Runtime Lifecycle

The retriever is a Spring component with constructor injection. Spring creates it only when the integration feature is enabled. After construction, the `@PostConstruct` method validates tenant settings. Secret retrieval remains lazy: the Fleet MDM integration and API are contacted only when the installation flow calls `getSecret()`.

```mermaid
sequenceDiagram
    participant Spring
    participant Retriever as "Fleet MDM Retriever"
    participant ToolService as "Integrated Tool Service"
    participant UrlService as "Tool URL Service"
    participant FleetClient as "Fleet MDM Client"
    participant FleetApi as "Fleet MDM API"
    participant Caller as "Installation Flow"

    Spring->>Retriever: Create component when integration is enabled
    Retriever->>Retriever: Validate tenant and multi-tenancy settings
    Caller->>Retriever: getToolId()
    Retriever-->>Caller: fleetmdm-server
    Caller->>Retriever: getSecret()
    Retriever->>ToolService: Find integrated tool by key
    ToolService-->>Retriever: IntegratedTool or missing result
    Retriever->>UrlService: Find API URL for tool
    UrlService-->>Retriever: ToolUrl or missing result
    Retriever->>FleetClient: Construct with URL, API key, tenant ID
    FleetClient->>FleetApi: Request enrollment secret
    FleetApi-->>FleetClient: Enrollment secret
    FleetClient-->>Retriever: Enrollment secret
    Retriever-->>Caller: Enrollment secret
```

## Configuration and Tenant Validation

The implementation reads the following configuration values:

| Property or environment variable | Default | Meaning |
| --- | --- | --- |
| `openframe.integration.tool.enabled` | No default in the component condition | Controls whether Spring registers the retriever. The component is active only for the value `true`. |
| `TENANT_ID` | Empty string | Tenant identifier passed to `FleetMdmClient` and checked by `FleetTenantHeader`. |
| `openframe.fleet.multi-tenancy.enabled` | `false` | Indicates whether Fleet MDM multi-tenancy behavior is enabled. |

`FleetTenantHeader.validate(fleetMultiTenancyEnabled, tenantId)` runs during initialization. Therefore, invalid tenant configuration can prevent the application from starting rather than failing later during a secret lookup. The exact validation rules belong to `FleetTenantHeader`.

The Fleet MDM implementation uses the fixed tool key `fleetmdm-server`. The integrated tool must provide both:

1. An integrated-tool record under that key.
2. An API `ToolUrl` containing a URL and port.

The API endpoint passed to the client is assembled as `ToolUrl.url + ":" + ToolUrl.port`. The API token is read from the integrated tool's API-key credentials.

## Secret Retrieval Flow

`getSecret()` performs the following steps:

1. Look up the integrated tool using the `fleetmdm-server` key.
2. Fail if no matching integrated tool exists.
3. Look up the tool's URL with type `API`.
4. Fail if no API URL exists.
5. Build the endpoint by appending the configured port to the URL.
6. Read the API key from the integrated tool credentials.
7. Construct `FleetMdmClient` with the endpoint, API token, and tenant ID.
8. Call `getEnrollSecret()` on the client.
9. Log successful retrieval and return the enrollment secret.

```mermaid
flowchart TD
    Start["getSecret called"] --> FindTool["Find fleetmdm-server integration"]
    FindTool --> ToolFound{{"Tool found?"}}
    ToolFound -->|"No"| Fail["Wrap failure as INTERNAL_ERROR"]
    ToolFound -->|"Yes"| FindUrl["Find API ToolUrl"]
    FindUrl --> UrlFound{{"API URL found?"}}
    UrlFound -->|"No"| Fail
    UrlFound -->|"Yes"| BuildClient["Build FleetMdmClient"]
    BuildClient --> RequestSecret["Request enrollment secret"]
    RequestSecret --> RequestSucceeded{{"Request succeeded?"}}
    RequestSucceeded -->|"No"| Fail
    RequestSucceeded -->|"Yes"| ReturnSecret["Log and return secret"]
```

## Error Handling

All exceptions raised during `getSecret()` are caught and wrapped in `InternalException` with `ErrorCode.INTERNAL_ERROR` and the message `Failed to retrieve Fleet MDM enroll secret`. The original exception is retained as the cause.

This includes failures such as:

- No integrated tool with the `fleetmdm-server` key.
- No API URL for the integrated tool.
- Missing or unusable credentials.
- Fleet MDM client construction failures.
- Fleet MDM API or network failures.
- Failures while parsing the enrollment-secret response.

The component logs a success message after the client returns the enrollment secret. It does not log the secret value. The implementation does not retry the Fleet MDM call; retry behavior, if required, must be supplied by the caller or by the underlying client and infrastructure.

## Public Contract

### `ToolAgentRegistrationSecretRetriever`

This interface is the module's extension point:

- `String getToolId()` returns the stable identifier of the tool represented by the implementation.
- `String getSecret()` returns the registration secret required by the tool-agent installation flow.

An additional tool-specific retriever can implement this interface without changing the caller's dependency on the abstraction. The current module contains one implementation for Fleet MDM.

### `FleetMdmAgentRegistrationSecretRetriever`

The Fleet MDM implementation exposes the tool identifier `fleetmdm-server`. Its secret operation is backed by the configured integrated-tool record and Fleet MDM API credentials rather than by a hard-coded enrollment secret.

The source files are:

- [`ToolAgentRegistrationSecretRetriever.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-tool-agent-nats-installation/src/main/java/com/openframe/data/service/secretretriver/ToolAgentRegistrationSecretRetriever.java)
- [`FleetMdmAgentRegistrationSecretRetriever.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-tool-agent-nats-installation/src/main/java/com/openframe/data/service/secretretriver/FleetMdmAgentRegistrationSecretRetriever.java)

## Dependency Boundaries

The module sits between OpenFrame's integrated-tool configuration and the Fleet MDM SDK:

```mermaid
flowchart TD
    Config["Integrated Tool Configuration"] --> ToolService["IntegratedToolService"]
    Config --> UrlService["ToolUrlService"]
    ToolService --> Retriever["Fleet MDM Secret Retriever"]
    UrlService --> Retriever
    Retriever --> Sdk["FleetMdmClient from Fleet MDM SDK"]
    Sdk --> ExternalApi["Fleet MDM API"]
    Retriever --> ErrorModel["OpenFrame InternalException and ErrorCode"]
```

The retriever owns orchestration and error translation. It does not own tool configuration storage, URL resolution persistence, HTTP transport implementation, tenant-policy validation, or agent installation sequencing.

## Operational Considerations

- **Enablement:** Verify `openframe.integration.tool.enabled=true` before expecting the component to be available.
- **Tenant setup:** Configure `TENANT_ID` consistently with `openframe.fleet.multi-tenancy.enabled`; validation occurs during application initialization.
- **Integrated tool setup:** Ensure the `fleetmdm-server` tool exists, has an API URL, and has API-key credentials.
- **Endpoint format:** Confirm that the stored URL and port produce a valid endpoint when concatenated with a colon.
- **Credential handling:** Treat the integrated-tool API key and returned enrollment secret as sensitive values. The component returns the secret to its caller and does not include it in the success log.
- **Failure diagnosis:** An `InternalException` with `ErrorCode.INTERNAL_ERROR` indicates that the lookup, client call, or response processing failed. The wrapped cause is needed to identify the underlying problem.

## Testing Guidance

Tests for this module should focus on the contract and the adapter boundary:

- Verify that `getToolId()` returns `fleetmdm-server`.
- Verify that a valid integrated tool, API URL, API key, and tenant ID result in a call to Fleet MDM and return its enrollment secret.
- Verify that a missing integrated tool becomes an `InternalException` with `ErrorCode.INTERNAL_ERROR`.
- Verify that a missing API URL becomes the same internal error shape.
- Verify that exceptions from the Fleet MDM client are wrapped while retaining the original cause.
- Verify that tenant validation runs during component initialization for both single-tenant and multi-tenant configurations.
- Verify that the component is not registered when `openframe.integration.tool.enabled` is not `true`.

These tests should mock `IntegratedToolService`, `ToolUrlService`, and the Fleet MDM client boundary so they do not require a live Fleet MDM service or real credentials.

## Summary

Tool Agent Nats Installation is a focused integration module that makes Fleet MDM enrollment-secret retrieval available through a stable OpenFrame interface. Spring feature gating controls whether the adapter is present, startup validation protects tenant configuration, and lazy retrieval resolves the integrated tool and calls Fleet MDM only when needed. Errors are normalized into the OpenFrame internal-error model so the surrounding installation workflow can handle failures consistently.
