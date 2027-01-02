# Api Controllers

## Purpose

The Api Controllers module is the HTTP boundary for the OpenFrame API service. It exposes authenticated REST operations for tenant administration, devices, agents, installers, users, organizations, API keys, invitations, knowledge-base images, SSO, and client metadata. It also exposes a small set of deliberately public or access-exempt endpoints for health checks, the current user contract, release metadata, client configuration, and tokenized installer downloads.

The controllers are intentionally thin. They validate request payloads, apply endpoint- and method-level access rules, enforce tenant or customer scope where required, delegate business work to application services, and translate domain results into HTTP responses. Business rules, persistence, external storage, installer generation, and command processing remain in services supplied by the surrounding `api-service-core` module and its supporting modules.

Source package: `com.openframe.api.controller` in [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/controller).

## Architectural Position

Api Controllers sits above the service layer and below Spring Web and Spring Security. Requests enter through Spring MVC, pass through authentication and authorization annotations or method-security expressions, and are then delegated to focused services. Responses are returned as JSON, binary installer content, redirects to signed object-storage URLs, or status-only responses.

```mermaid
flowchart TD
    Client["OpenFrame Client or API Consumer"] --> Web["Spring MVC Request Mapping"]
    Web --> Security["Authentication and Method Security"]
    Security --> Controllers["Api Controllers"]
    Controllers --> Scope["Tenant and Customer Scope Checks"]
    Controllers --> Services["Application Services"]
    Services --> Data["Data and External Integrations"]
    Services --> Events["Commands, Auditing, and Device Events"]
    Services --> Responses["DTOs and HTTP Responses"]
    Responses --> Client
```

### Controller Responsibilities

- **Routing:** Maps HTTP verbs and paths to controller methods.
- **Input handling:** Binds path variables, query parameters, authenticated principals, and validated request bodies.
- **Authorization:** Uses `@RequiresPermission`, `@PreAuthorize`, `@PublicOperation`, and `@AccessExempt` to express endpoint policy.
- **Scope enforcement:** Uses customer-scope guards and caller-scope checks before operations that can cross organization boundaries.
- **Response shaping:** Returns DTOs, status codes, file downloads, or redirects without exposing service implementation details.
- **Audit integration:** Marks sensitive operations with `@Audited` or delegates audit-aware mutations to an audit service.
- **Conditional exposure:** Enables installer and storage-backed image endpoints only when their required configuration is present.

## Request and Security Flow

```mermaid
sequenceDiagram
    participant Client
    participant Spring as "Spring MVC and Security"
    participant Controller as "Api Controller"
    participant Guard as "Permission or Scope Guard"
    participant Service as "Application Service"
    participant Store as "Data or External Store"

    Client->>Spring: HTTP request
    Spring->>Spring: Authenticate principal and bind request
    Spring->>Controller: Invoke mapped method
    Controller->>Guard: Check permission, ownership, or customer scope
    Guard-->>Controller: Allow or reject
    Controller->>Service: Delegate validated operation
    Service->>Store: Read, mutate, or dispatch work
    Store-->>Service: Domain result
    Service-->>Controller: DTO or service result
    Controller-->>Client: HTTP response
```

Authorization is layered. A class-level permission establishes the default policy for a controller, while method-level annotations narrow or override access for individual operations. API-key and user operations additionally use Spring Security expressions such as `apiKeyAccess`, `userAccess`, and `grantRules` so that a caller cannot use a broad endpoint permission to access another principal's data or grant authority beyond their own role.

## Controller Inventory

| Controller | Base path or endpoint | Main responsibility | Access model |
| --- | --- | --- | --- |
| `AgentKeyController` | `/agent/keys/{type}` | Read or rotate tenant agent keys | Settings manage |
| `AgentLogKeyController` | `/agent/log-key` | Read the tenant agent log key | Settings manage, audited read |
| `AgentRegistrationSecretController` | `/agent/registration-secret` | Read active or historical registration secrets and generate a new secret | Devices manage for active secret; settings manage for history and generation |
| `ApiKeyController` | `/api-keys` | List, create, inspect, update, delete, and regenerate caller-owned API keys | API-key view plus ownership and grant rules |
| `DeviceController` | `/devices/{machineId}` | Update device status | Devices manage |
| `ForceAgentController` | `/force/...` | Dispatch installation, update, uninstall, feature-flag, and reinstall commands | Devices manage |
| `HealthController` | `/health` | Return a process health response | Public |
| `InstallCodeController` | `/installer` | Create installer links, revoke installer files, and count active files | Devices manage, customer scope required |
| `InstallerDownloadController` | `/installer/download` | Download an installer for an authenticated organization | Devices manage, customer scope required |
| `InstallerFileResponses` | Internal response helper | Build no-store binary attachment responses | Package-private utility |
| `InstallerLinkController` | `/installer/file/{token}` | Inspect or download a token-authorized installer without login | Public token credential, IP rate limited |
| `InvitationController` | `/invitations` | Create, list, revoke, and resend invitations | Users and roles permissions plus grant rules |
| `KnowledgeBaseImageController` | `/knowledge-base/images` | Create signed uploads and redirect image reads to signed storage URLs | Knowledge-base view/manage; storage configuration required |
| `MeController` | `/me` | Return the authenticated user's profile and effective access description | Access-exempt own-profile endpoint |
| `OpenFrameClientConfigurationController` | `/openframe-client/configuration` | Return client configuration read by every page | Access-exempt |
| `OrganizationController` | `/organizations` | Create, update, archive, and validate organizations | Customer manage, with customer view for archive checks |
| `ReleaseVersionController` | `/release-version` | Return the current release metadata | Access-exempt |
| `SSOConfigController` | `/sso` | Inspect and manage tenant SSO providers and domain verification | Settings permissions and all-customer scope for mutations |
| `UserController` | `/users` | List, read, update, delete users, and transfer ownership | Users and roles permissions plus user and grant rules |

## Agent Credentials and Keys

### AgentKeyController

`AgentKeyController` maps `/agent/keys/{type}` to the tenant's registration or log key service. `GET` returns the current key and `POST /rotate` replaces it, returning `201 Created`. Both methods require `Settings Manage` because the values are tenant secrets. The `{type}` path variable is converted to `AgentKeyType` by Spring's enum binding.

### AgentLogKeyController

`GET /agent/log-key` returns the current log key through `AgentLogKeyService`. The endpoint requires `Settings Manage` and is annotated with `@Audited` using `AGENT_LOG_KEY_VIEW`, making clear-text secret access traceable.

### AgentRegistrationSecretController

The registration-secret API separates the operational read from administrative management:

- `GET /agent/registration-secret/active` returns the active secret and requires `Devices Manage`.
- `GET /agent/registration-secret` returns the complete secret history and requires `Settings Manage`.
- `POST /agent/registration-secret/generate` creates a new secret and returns `201 Created`; it requires `Settings Manage`.

This separation allows device installation workflows to read the active value without granting access to secret history or rotation.

## API-Key Management

`ApiKeyController` is scoped to the authenticated principal. `GET /api-keys` lists only that user's keys, and all item operations require `@apiKeyAccess.canUse(...)`. This prevents a caller with the general API-key permission from reading or mutating another user's key.

Supported operations are:

- `GET /api-keys` lists caller-owned keys.
- `POST /api-keys` creates a key after request validation and grant-rule evaluation. The requested role and customer scope must be within the caller's authority.
- `GET /api-keys/{keyId}` returns one usable key.
- `PUT /api-keys/{keyId}` updates metadata and lifecycle fields.
- `DELETE /api-keys/{keyId}` revokes a key and returns `204 No Content`.
- `POST /api-keys/{keyId}/regenerate` rotates the secret, optionally applying a new expiration.

Create, update, delete, and rotation operations are audited with action-specific details such as role, expiration, name, description, enabled state, and key identifiers. Request objects are validated with Jakarta Validation before delegation.

## Device and Agent Commands

### DeviceController

`PATCH /devices/{machineId}` accepts `UpdateDeviceStatusRequest`, requires `Devices Manage`, and returns `204 No Content` after `DeviceService` updates the machine status. The endpoint is described as an internal API and logs the requested transition.

### ForceAgentController

`ForceAgentController` dispatches commands to devices through dedicated services. All operations require `Devices Manage` and use `POST` because they initiate work rather than merely update stored metadata.

| Endpoint | Operation |
| --- | --- |
| `/force/tool-agent/install` | Install a tool agent on selected machines |
| `/force/client/update` | Update the OpenFrame client on selected machines |
| `/force/tool-agent/update` | Update a tool agent on selected machines |
| `/force/client/uninstall` | Uninstall the client |
| `/force/client/feature-flags` | Apply client feature flags |
| `/force/client/update/all` | Update the client across the applicable fleet |
| `/force/tool-agent/install/all` | Install a tool agent across applicable machines |
| `/force/tool-agent/update/all` | Update a tool agent across applicable machines |
| `/force/tool-agent/reinstall` | Reinstall a tool agent on selected machines |
| `/force/tool-agent/reinstall/all` | Reinstall a tool agent across applicable machines |

The reinstall methods adapt their request into the installation service's request model, keeping installation and reinstallation processing consistent.

## Installer Delivery

Installer endpoints are conditional on `openframe.installer.file.url-template`. When that property is not configured, the controller beans are not exposed.

### Authenticated Installer Administration

`InstallCodeController` and `InstallerDownloadController` require `Devices Manage`. Before creating links, revoking files, counting active files, or downloading an installer, they call `CustomerScopeGuard.requireVisible(organizationId)`. This prevents a user restricted to selected customers from operating on an invisible organization.

- `POST /installer/links` creates a tokenized installer link for an organization and email address.
- `POST /installer/revoke-all` revokes all installer files for an organization and returns the count revoked.
- `GET /installer/active-files?organizationId=...` returns the number of active installer files.
- `GET /installer/download?organizationId=...&platform=...` downloads an authenticated installer.

Installer platforms are parsed through `InstallerPlatform.parse`. Invalid values are rejected with a bad-request error; the accepted values are Windows and macOS.

### Tokenized Public Installer Downloads

`InstallerLinkController` is public because the link token acts as the credential. Both `GET /installer/file/{token}/info` and `GET /installer/file/{token}?platform=...` first derive the client IP from the trusted edge header and socket address, then apply `InstallerLinkRateLimiter`. The info endpoint returns the MSP name, while the file endpoint returns platform-specific binary content.

`InstallerFileResponses` centralizes download response construction. It sets an attachment content disposition, disables caching with `no-store`, uses `application/octet-stream`, and writes the generated file bytes to the response body. This avoids leaking installer content through intermediary caches.

## Invitations and Users

### InvitationController

The invitation API requires `Users and Roles Manage` by default. Creating and resending invitations use grant rules so a caller cannot issue or reissue roles above their authority.

- `POST /invitations` creates an invitation and returns `201 Created`.
- `GET /invitations?page=0&size=20` lists invitations and narrows access to `Users and Roles View`.
- `DELETE /invitations/{id}` revokes an invitation and returns `204 No Content`.
- `POST /invitations/{id}/resend` renews and resends an invitation, returning `201 Created`.

### UserController

`UserController` requires `Users and Roles View` for reads and uses service-layer and method-security checks for mutations:

- `GET /users` lists users with page and size defaults of `0` and `20`.
- `GET /users/{id}` returns one user.
- `PUT /users/{id}` updates a user only when `userAccess.canChange` permits it.
- `DELETE /users/{id}` uses grant rules. Deleting the authenticated user's own account follows the dedicated self-delete path; deleting another user follows the administrative path.
- `POST /users/{id}/transfer-ownership` requires the separate `Ownership Transfer` permission.

## Organizations and Tenant Configuration

### OrganizationController

Organization mutations require `Customers Manage`. The controller delegates creation and updates to `OrganizationCommandService`, maps domain objects with `OrganizationMapper`, and uses `OrganizationService` for existence and archive checks.

- `POST /organizations` creates an organization and returns `201 Created`.
- `PUT /organizations/{id}` updates an existing organization.
- `GET /organizations/{id}/can-archive` requires `Customers View` and reports whether active devices prevent archiving.
- `PATCH /organizations/{id}/status` changes the organization status and returns `204 No Content`.

The private `requireOrganization` method converts an absent organization into a domain-specific `ORGANIZATION_NOT_FOUND` response rather than allowing a lower-level bad-argument error to surface as a misleading `400`.

### SSOConfigController

The SSO API uses `Settings Manage` as its class-level policy and narrows provider discovery to `Settings View`:

- `GET /sso/providers` lists enabled providers for login components.
- `GET /sso/providers/available` lists provider strategies available to administrators.
- `GET /sso/{provider}` returns a provider configuration and audits access when a client secret is present.
- `POST` and `PUT /sso/{provider}` create or update configuration.
- `POST /sso/{provider}/domains/verify` checks a DNS TXT record and records verification.
- `PATCH /sso/{provider}/toggle?enabled=...` enables or disables a provider.
- `DELETE /sso/{provider}` removes a provider configuration.

Every SSO mutation calls `CallerCustomers.requireEveryCustomer()`. SSO affects tenant-wide sign-in, so a caller limited to only some customers cannot change it. Toggle and delete operations use `ApiServiceAudit` to preserve audit behavior for OpenFrame login and external providers.

## Knowledge-Base Images

`KnowledgeBaseImageController` is enabled only when `storage.s3.disabled=false`. It requires `Knowledge Base View` at class level and `Knowledge Base Manage` for uploads.

- `POST /knowledge-base/images` validates file metadata, asks `KnowledgeBaseImageService` for an upload record and signed PUT URL, and returns the permanent API image URL, upload URL, and a content-length-range header.
- `GET /knowledge-base/images/{id}` generates a fresh signed download URL and returns `302 Found` with a private cache lifetime just shorter than the signature lifetime.

The permanent API URL can remain in markdown content while the underlying storage URL rotates. Image bytes are served by storage after the redirect rather than being proxied through the API.

## Public and Access-Exempt Metadata

### HealthController

`GET /health` is marked `@PublicOperation` because it returns no data. It logs the probe and responds with `200 OK` and the body `OK`.

### MeController

`GET /me` is an access-exempt own-profile endpoint. For an authenticated principal it returns a `MeView` containing the stable user contract plus effective access information: role, levels, customers, permissions, and features. If authentication is unexpectedly absent, it returns `401 Unauthorized` with a small JSON error object instead of dereferencing a null principal.

### OpenFrameClientConfigurationController and ReleaseVersionController

These controllers provide metadata read by the client on every page and are explicitly access-exempt:

- `GET /openframe-client/configuration` returns `ClientConfigurationResponse`.
- `GET /release-version` returns `ReleaseVersionResponse` or `404 Not Found` when no release version is available.

## HTTP and Error Semantics

The controllers use conventional response statuses:

- `200 OK` for successful reads and ordinary updates.
- `201 Created` for creation, rotation, and generation operations.
- `204 No Content` for deletions, status changes, revocations, and command-style mutations without a response body.
- `302 Found` for knowledge-base image redirects.
- `401 Unauthorized` for an absent authenticated principal on `/me`.
- `404 Not Found` for missing release metadata or organizations identified by mutation endpoints.
- Validation and domain exceptions are delegated to the service application's global exception handling.

Request DTOs are the boundary for validation. Controllers do not duplicate domain validation; they use `@Valid`, `@NotBlank`, enum parsing, scope guards, and method-security expressions before invoking services.

## Dependencies and Integration Boundaries

The module is part of the published Maven artifact `com.openframe.oss:openframe-api-service-core` at version `7.3.41`. It collaborates with the API DTO and service packages in the same artifact and with shared capabilities from the OpenFrame access, audit, core, data, security, installer, and storage modules.

The principal integration boundaries are:

- **Access and security:** `Permissions`, `RequiresPermission`, `AccessExempt`, `PublicOperation`, authenticated principals, caller-customer checks, and method-security beans.
- **Audit:** `Audited`, audit actions and details, and `ApiServiceAudit` for sensitive reads and mutations.
- **Agent and device services:** Key management, registration secrets, device status, force commands, and installer generation.
- **Data and storage:** Organization services, knowledge-base image services, signed object-storage URLs, and release configuration.
- **User and tenant services:** Invitations, user lifecycle, SSO configuration, domain verification, and current-user access description.

Because this artifact is consumed by OpenFrame services, changes to public paths, DTO shapes, permission annotations, status codes, or endpoint semantics should be treated as cross-repository API changes. The repository graph identifies OpenFrame OSS Tenant as a Maven consumer of the API service core artifact.

## Maintenance Guidance

When changing a controller:

1. Preserve the established class-level permission and add narrower method-level rules where an operation has different sensitivity.
2. Keep ownership and grant checks in method-security expressions or dedicated guards rather than relying only on broad permissions.
3. Enforce organization visibility before accepting organization-scoped installer or configuration operations.
4. Use the existing DTO and service layers instead of embedding persistence or external-client logic in the controller.
5. Preserve audit annotations and audit detail fields for secret access, key lifecycle operations, API-key changes, and tenant-wide configuration changes.
6. Preserve conditional properties for integrations that are optional at deployment time.
7. Maintain explicit response statuses because clients and operational tooling rely on the distinction between `200`, `201`, `204`, `302`, and `404`.
8. Before removing or renaming a public endpoint or DTO, check downstream consumers of `com.openframe.oss:openframe-api-service-core` and coordinate the change across repository boundaries.

## Source Files

All controller definitions documented here are under the verified source directory below:

`openframe-api-service-core/src/main/java/com/openframe/api/controller/`

The principal service and DTO implementations are adjacent under `com.openframe.api.service` and `com.openframe.api.dto`. Their detailed behavior should be documented with the corresponding modules rather than duplicated in this controller overview.
