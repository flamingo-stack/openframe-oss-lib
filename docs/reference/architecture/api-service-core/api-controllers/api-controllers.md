# Api Controllers

The Api Controllers module is the HTTP boundary for the OpenFrame API service. It contains Spring MVC controllers under `com.openframe.api.controller` that translate REST requests into application-service calls, apply request validation and selected authorization rules, and map service results to HTTP responses.

The module is part of the `openframe-api-service-core` Maven artifact, published by OpenFrame OSS as version `7.3.41`. The controllers are intentionally thin: domain and persistence behavior is delegated to services such as `ApiKeyService`, `OrganizationCommandService`, `SSOConfigService`, and `UserService`.

## Responsibilities

The controllers expose five broad API areas:

- **Platform and session information**: health, current-user information, client configuration, and release version.
- **Tenant administration**: users, invitations, organizations, SSO providers, API keys, and agent secrets.
- **Agent and device operations**: agent-key access and rotation, device status updates, and force-install or force-update commands.
- **Knowledge Base media**: creation of direct-to-storage upload sessions and redirects to signed image URLs.
- **Operational controls**: audit annotations, validation, HTTP status selection, pagination defaults, and feature-gated storage behavior.

## Architecture Overview

The module follows a controller-service-response flow. Spring resolves the route and request body, method-level validation runs where `@Valid` is present, and the controller invokes an application service. Authentication data is supplied through `AuthPrincipal` when a controller needs the caller identity.

```mermaid
flowchart LR
    Client["API Client"] --> Web["Spring MVC Routing"]
    Web --> Controllers["Api Controllers"]
    Controllers --> Security["Authentication and Method Authorization"]
    Controllers --> Validation["Request Validation"]
    Controllers --> Services["Application Services"]
    Services --> Domain["Domain and Data Services"]
    Services --> Responses["DTOs and HTTP Responses"]
    Controllers --> Responses
    Controllers --> Audit["Audit Interceptors"]
```

The controllers do not define a single global authorization policy in this package. Some permissions are explicit, including `ADMIN` for agent-key access and `OWNER` for ownership transfer. Other access decisions are expected to come from the service layer, Spring Security configuration, or the surrounding application deployment.

## Controller Inventory

| Controller | Base path | Primary responsibility |
| --- | --- | --- |
| `HealthController` | `/health` | Liveness-style health response |
| `MeController` | `/me` | Current authenticated principal and super-user status |
| `ApiKeyController` | `/api-keys` | User API-key lifecycle |
| `AgentKeyController` | `/agent/keys/{type}` | Read and rotate tenant agent keys |
| `AgentLogKeyController` | `/agent/log-key` | Read the agent log key with audit recording |
| `AgentRegistrationSecretController` | `/agent/registration-secret` | List, read, and generate registration secrets |
| `DeviceController` | `/devices` | Update a device status by machine ID |
| `ForceAgentController` | `/force` | Trigger client and tool-agent operations |
| `InvitationController` | `/invitations` | Create, list, resend, and revoke invitations |
| `KnowledgeBaseImageController` | `/knowledge-base/images` | Direct storage upload and signed-image redirect |
| `OpenFrameClientConfigurationController` | `/openframe-client/configuration` | Read client configuration |
| `OrganizationController` | `/organizations` | Create, update, archive-status checks, and status changes |
| `ReleaseVersionController` | `/release-version` | Read the current release version |
| `SSOConfigController` | `/sso` | Discover, configure, toggle, and delete SSO providers |
| `UserController` | `/users` | List, read, update, delete, and transfer user ownership |

## Authentication and Authorization

Authentication-aware endpoints receive an `AuthPrincipal` through `@AuthenticationPrincipal`. The principal supplies the caller ID and, where needed, email, display name, roles, and tenant ID.

Explicit controller-level rules include:

- `AgentKeyController` requires the `ADMIN` authority for both reading and rotating agent keys.
- `UserController.transferOwnership` requires the `OWNER` authority.
- `ApiKeyController` scopes API-key reads and mutations to the authenticated principal ID before calling `ApiKeyService`.
- `MeController` handles a missing principal explicitly and returns HTTP `401` with a small error object.
- `KnowledgeBaseImageController.createUpload` requires a principal to associate the upload with the caller.

The source code does not annotate every controller method with a role requirement. Consumers should therefore treat authentication and authorization as a combination of controller annotations, global Spring Security configuration, and service-layer checks rather than assuming that an unannotated method is public.

## Endpoint Reference

### Health and Session Endpoints

#### `HealthController`

- `GET /health` returns `200 OK` with the plain-text body `OK`.
- The method logs that the health endpoint was called and has no service dependency.

#### `MeController`

- `GET /me` returns an authenticated user object containing `id`, `email`, `displayName`, `roles`, `tenantId`, and `isSuperUser`.
- If no principal is available, it returns `401` with `error=unauthorized` and an explanatory `error_description`.
- Super-user status is resolved through `SuperUserResolver`.

#### `OpenFrameClientConfigurationController`

- `GET /openframe-client/configuration` delegates to `OpenFrameClientConfigurationQueryService` and returns `ClientConfigurationResponse`.

#### `ReleaseVersionController`

- `GET /release-version` maps the service result to `ReleaseVersionResponse`.
- It returns `200 OK` when a version exists and `404 Not Found` when the query is empty.

### API-Key Management

`ApiKeyController` delegates all lifecycle operations to `ApiKeyService` and uses the authenticated principal ID as the ownership boundary.

| Method | Path | Result |
| --- | --- | --- |
| `GET` | `/api-keys` | Lists the caller's API keys |
| `POST` | `/api-keys` | Creates a key and returns `201 Created` |
| `GET` | `/api-keys/{keyId}` | Reads one caller-owned key |
| `PUT` | `/api-keys/{keyId}` | Updates a key after request validation |
| `DELETE` | `/api-keys/{keyId}` | Deletes a key and returns `204 No Content` |
| `POST` | `/api-keys/{keyId}/regenerate` | Rotates the secret and returns the new key payload |

Create, update, delete, and regenerate operations carry `@Audited` metadata. Audit records include the relevant key ID and selected request or result fields without moving lifecycle logic into the controller.

### Agent Credentials and Secrets

#### `AgentKeyController`

`AgentKeyController` maps `/agent/keys/{type}` where `{type}` is converted to `AgentKeyType` by Spring. Both operations require `ADMIN` authority:

- `GET /agent/keys/{type}` returns the current key.
- `POST /agent/keys/{type}/rotate` rotates the key and returns `201 Created`.

#### `AgentLogKeyController`

- `GET /agent/log-key` returns the current log key through `AgentLogKeyService`.
- The method is annotated with `@Audited(action = AGENT_LOG_KEY_VIEW)`.

#### `AgentRegistrationSecretController`

- `GET /agent/registration-secret/active` returns the active registration secret.
- `GET /agent/registration-secret` returns all registration secrets.
- `POST /agent/registration-secret/generate` creates a new secret and returns `201 Created`.

The registration-secret controller logs generation at info level; callers should avoid logging returned secret values.

### Device and Agent Operations

#### `DeviceController`

- `PATCH /devices/{machineId}` accepts `UpdateDeviceStatusRequest` and delegates to `DeviceService.updateStatusByMachineId`.
- A successful update returns `204 No Content`.
- The endpoint logs the machine ID and requested status as an internal API operation.

#### `ForceAgentController`

`ForceAgentController` is a command façade for agent and client actions. Each endpoint delegates to a specialized service and returns that service's response DTO.

| Method | Path | Delegation |
| --- | --- | --- |
| `POST` | `/force/tool-agent/install` | Install a tool agent on selected machines |
| `POST` | `/force/client/update` | Update a client |
| `POST` | `/force/tool-agent/update` | Update a tool agent |
| `POST` | `/force/client/uninstall` | Uninstall a client |
| `POST` | `/force/client/feature-flags` | Apply client feature flags |
| `POST` | `/force/client/update/all` | Update all clients |
| `POST` | `/force/tool-agent/install/all` | Install a tool agent broadly |
| `POST` | `/force/tool-agent/update/all` | Update a tool agent broadly |
| `POST` | `/force/tool-agent/reinstall` | Reinstall on selected machines |
| `POST` | `/force/tool-agent/reinstall/all` | Reinstall broadly |

The selected-machine reinstall method adapts `ForceToolReinstallationRequest` into the installation request expected by `ForceToolInstallationService`. This keeps the public command shape separate from the service's internal request shape.

### Invitations, Users, and Organizations

#### `InvitationController`

- `POST /invitations` creates an invitation and returns `201 Created`.
- `GET /invitations` lists invitations using `page=0` and `size=20` defaults.
- `DELETE /invitations/{id}` revokes an invitation and returns `204 No Content`.
- `POST /invitations/{id}/resend` renews and resends an invitation, returning `201 Created`.

Create requests are validated with `@Valid`; pagination values are passed directly to `InvitationService`.

#### `UserController`

- `GET /users` lists users with default pagination of page `0` and size `20`.
- `GET /users/{id}` reads one user.
- `PUT /users/{id}` validates and applies an update.
- `DELETE /users/{id}` deletes the caller's own account through `deleteOwnAccount` when IDs match; otherwise it calls `deleteUser`.
- `POST /users/{id}/transfer-ownership` transfers ownership using the authenticated principal and requires `OWNER` authority.

#### `OrganizationController`

- `POST /organizations` creates an organization and maps the domain result through `OrganizationMapper`.
- `PUT /organizations/{id}` updates an existing organization after an explicit existence check.
- `GET /organizations/{id}/can-archive` checks whether the organization has no active linked devices.
- `PATCH /organizations/{id}/status` changes the organization status and returns `204 No Content`.

`requireOrganization` converts an empty lookup into `NotFoundException` with `ORGANIZATION_NOT_FOUND`, ensuring an unknown ID becomes a `404` rather than leaking the lower-level service's argument error. The controller comments identify read operations as belonging to the external API, so this controller focuses on internal mutations and archive-related checks.

### SSO Configuration

`SSOConfigController` exposes provider discovery and administrator configuration under `/sso`:

| Method | Path | Result |
| --- | --- | --- |
| `GET` | `/sso/providers` | Enabled provider status list |
| `GET` | `/sso/providers/available` | Providers with available strategy implementations |
| `GET` | `/sso/{provider}` | Provider configuration |
| `POST` | `/sso/{provider}` | Creates or upserts configuration, `201 Created` |
| `PUT` | `/sso/{provider}` | Updates or upserts configuration |
| `PATCH` | `/sso/{provider}/toggle?enabled={boolean}` | Enables or disables a provider, `204 No Content` |
| `DELETE` | `/sso/{provider}` | Deletes configuration, `204 No Content` |

Configuration changes are wrapped by `AuditedMethodRunner`. The controller selects different audit actions for the built-in OpenFrame login provider versus external SSO providers, records secret viewing only when a returned secret exists, and limits new-configuration audit details to selected settings.

### Knowledge Base Images

`KnowledgeBaseImageController` is enabled only when `storage.s3.disabled=false`. It supports direct client-to-object-storage transfer:

1. `POST /knowledge-base/images` validates file metadata and asks `KnowledgeBaseImageService` for an upload session.
2. The response includes a permanent API image path, a signed upload URL, and a content-length-range header value.
3. The client uploads bytes directly to storage using the signed URL.
4. `GET /knowledge-base/images/{id}` generates a fresh signed download URL and responds with `302 Found`.
5. The redirect is privately cacheable for one minute less than the signed URL lifetime, preventing cached redirects from outliving the signature.

The permanent image path remains stable while the storage URL is short-lived. This avoids embedding expiring storage URLs in Markdown content.

## Request Validation and HTTP Semantics

The controllers use standard Spring MVC conventions:

- `@Valid @RequestBody` validates JSON request DTOs before service invocation.
- `@PathVariable` converts route values into IDs or enums such as `AgentKeyType`.
- `@RequestParam` supplies pagination and toggle values, with documented defaults where applicable.
- `201 Created` is used for creation, rotation, generation, resend, and upload-session operations.
- `204 No Content` is used for deletions, status changes, and other command operations without a response body.
- Query methods generally return `200 OK`, while optional release-version data returns `404 Not Found` when absent.

Exception translation is not implemented in each controller. Validation failures, service exceptions, and domain errors are expected to be handled by the API service's shared exception and Spring configuration.

## Data Flow for a Protected Mutation

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant MVC as "Spring MVC"
    participant Controller as "Api Controller"
    participant Principal as "Auth Principal"
    participant Service as "Application Service"
    participant Audit as "Audit Interceptor"

    Client->>MVC: Request with credentials and JSON body
    MVC->>Principal: Resolve authenticated principal
    MVC->>Controller: Bind route and validate request
    Controller->>Service: Invoke command with caller identity
    Service-->>Controller: Domain result or exception
    Controller-->>MVC: DTO and HTTP status
    MVC-->>Client: HTTP response
    Controller->>Audit: Record annotated security-sensitive action
```

## Extension Guidance

When adding a controller to this module:

1. Keep routing, binding, validation, and response-status decisions in the controller.
2. Put business rules, persistence, and external integrations in an application service.
3. Pass the authenticated principal ID to services whenever ownership or tenant scope matters.
4. Add `@Audited` or `AuditedMethodRunner` integration for credential, key, identity, or configuration changes.
5. Use explicit `@ResponseStatus` values for command endpoints whose response semantics differ from the Spring default.
6. Preserve stable resource paths when returning redirects or URLs that may be embedded by clients.
7. Add an explicit existence check when a domain lookup would otherwise surface the wrong HTTP error.

## Source Location

The implementation is in the `openframe-api-service-core` module under `src/main/java/com/openframe/api/controller`. The repository source is available in [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib).