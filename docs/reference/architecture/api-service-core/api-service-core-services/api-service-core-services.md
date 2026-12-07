# Api Service Core Services

## Purpose

The Api Service Core Services module contains application services that coordinate tenant-aware API behavior which does not belong in a controller, data fetcher, or persistence adapter. Its current responsibilities are:

- Providing the default domain-existence policy used while validating SSO auto-provisioning domains.
- Managing external SSO configuration and the built-in OpenFrame password-login toggle.
- Normalizing and validating allowed email domains before an SSO configuration is created or updated.
- Encrypting SSO client secrets at rest and decrypting them only when an administrator requests configuration data for editing.
- Publishing post-save, post-delete, and post-toggle hooks through the SSO configuration processor.

The module is part of the `openframe-api-service-core` Maven artifact, published by OpenFrame OSS Library at version `7.3.41` in the indexed ecosystem metadata.

## Position in the API Service

Api Service Core Services sits between API entry points and shared infrastructure. Controllers and other API adapters invoke its public methods, while the services delegate persistence, encryption, validation, mapping, and side effects to specialized collaborators.

```mermaid
flowchart LR
    EntryPoints["API Controllers and API Adapters"] --> Services["Api Service Core Services"]
    Services --> Repository["SSO Configuration Repository"]
    Services --> Mapper["SSO Configuration Mapper"]
    Services --> Crypto["Encryption Service"]
    Services --> Validation["Domain Validation Services"]
    Services --> Policy["Email Domain Policy"]
    Services --> Processor["SSO Configuration Processor"]
    Repository --> Mongo["Persisted SSO Configuration"]
    Processor --> Hooks["Post-Change Processing"]
    Validator["Default Domain Existence Validator"] -.-> Validation
```

The module is intentionally small but is a policy boundary for SSO administration. The `SSOConfigService` owns workflow decisions, while `DefaultDomainExistenceValidator` supplies a replaceable library default for deployments that do not provide a stricter tenant implementation.

## Components

### SSO Config Service

`com.openframe.api.service.SSOConfigService` is a Spring `@Service` with constructor-injected dependencies. It is also marked `@Validated`, so method-level validation infrastructure can participate when validation annotations are applied to its public API.

Its collaborators are:

- `SSOConfigRepository`: Loads and persists provider configuration documents.
- `EncryptionService`: Encrypts client secrets when mapping requests to entities and decrypts stored secrets for administrative responses.
- `SSOProperties`: Supplies the configured list of available providers.
- `SSOConfigProcessor`: Performs post-change work after configuration creation, update, deletion, or enablement changes.
- `SSOConfigMapper`: Converts requests and persisted documents to and from API DTOs.
- `DomainValidationService`: Applies generic public-domain checks and existence validation.
- `EmailDomainPolicy`: Applies the deployment's allowed-domain policy.

### Default Domain Existence Validator

`com.openframe.api.service.DefaultDomainExistenceValidator` is a Spring component implementing `DomainExistenceValidator`. Its `anyExists` method always returns `false`.

This is a deliberate library default: the base library does not block a request because one of its domains already exists. A SaaS or tenant deployment can provide its own `DomainExistenceValidator`; `@ConditionalOnMissingBean` prevents this default from replacing an application-specific implementation.

## SSO Configuration Lifecycle

The service supports two categories of login configuration:

1. External providers, such as Microsoft, whose records contain provider credentials and optional provisioning policy.
2. The built-in OpenFrame login, represented by the `OPENFRAME_PROVIDER` document only as an enablement switch.

```mermaid
flowchart TD
    Request["SSO Configuration Request"] --> ProviderCheck{{"Built-in OpenFrame Login?"}}
    ProviderCheck -->|"Yes"| BuiltIn["Use OpenFrame Toggle Semantics"]
    ProviderCheck -->|"No"| External["Load External Provider Configuration"]
    External --> Validate["Normalize and Validate Domains"]
    Validate --> Map["Map Request and Encrypt Secret"]
    Map --> Save["Save Configuration"]
    Save --> Process["Run Post-Save Processing"]
    BuiltIn --> Toggle["Create or Update Enablement Document"]
    Toggle --> ProcessToggle["Run Post-Toggle Processing"]
    Process --> Response["Return Configuration Response"]
    ProcessToggle --> Response
```

## Provider Discovery

### Enabled Providers

`getEnabledProviders()` reads enabled records from the repository and returns `SSOConfigStatusResponse` values. The built-in OpenFrame provider is filtered out because its toggle document is not an external SSO provider.

Each external provider response contains:

- The provider identifier.
- `enabled=true`.
- The provider client identifier.

The client secret is intentionally not included in this status-oriented operation.

### Available Providers

`getAvailableProviders()` returns the provider descriptors configured in `SSOProperties`. This allows login or administration clients to discover providers supported by the deployment without reading persisted credentials.

## Configuration Reads

`getConfig(provider)` returns a complete administrative configuration response.

For the built-in login, the service returns a response based on the canonical OpenFrame provider document. If no document exists, the login is treated as enabled by default. The response uses the requested provider identifier, which supports both the canonical `openframe-sso` identifier and the `openframe` compatibility alias.

For an external provider:

1. The repository searches by provider identifier.
2. A stored client secret is decrypted through the mapper and encryption service.
3. The mapper builds the response.
4. If no record exists, the service returns a non-null disabled response with empty configuration fields.

Returning an empty response object instead of `null` gives administrative forms a stable shape for first-time configuration.

## Configuration Writes

### Upsert Behavior

`upsertConfig(provider, request)` updates an existing provider record or creates one when no record is found.

Before either path persists an external configuration, `validateAutoProvision` runs. Creation maps the request to a new entity, while update mutates the existing entity through the mapper. Both paths then:

1. Save through `SSOConfigRepository`.
2. Log the successful operation.
3. Invoke `SSOConfigProcessor.postProcessConfigSaved`.
4. Return a response containing the submitted client secret rather than rereading and decrypting it.

The service also exposes `isNewConfig(provider)`, which reports whether a provider has no persisted configuration.

### Delete Behavior

`deleteConfig(provider)` resolves the canonical OpenFrame provider when the requested identifier is either OpenFrame login alias. It deletes the matching document and invokes `postProcessConfigDeleted`.

For an external provider, a successful deletion returns `true`. For the built-in login, the return value is `true` only when the deleted document was disabled. This preserves the special meaning of the built-in login's document and lets callers distinguish whether password login remains active.

If no matching document exists, deletion returns `false` and no processor hook runs.

### Enablement Toggles

`toggleEnabled(provider, enabled)` uses standard provider behavior for external SSO records:

- It finds the record.
- It compares the previous state with the requested state.
- It persists the new state.
- It invokes `postProcessConfigToggled`.
- It returns whether the state actually changed.

The OpenFrame login follows a separate path. Its record is created on first toggle, because the absence of a document means enabled. The method therefore treats a missing record as previously enabled, persists the requested state, runs the toggle processor, and returns whether the effective state changed.

## Domain Validation

Auto-provisioning validation is applied to every external-provider create or update, including providers that do not currently have provider-specific rules.

The normalization pipeline is:

1. Treat a `null` domain list as empty.
2. Remove `null` entries.
3. Trim whitespace.
4. Remove blank values.
5. Convert domains to lowercase using `Locale.ROOT`.
6. Remove duplicates while preserving stream order.

The normalized list is written back to the request before mapping. Validation then applies these rules:

- `DomainValidationService.validateGenericPublicDomain` rejects domains that violate generic public-domain rules.
- `EmailDomainPolicy.ensureDomainsAllowed` enforces the deployment's permitted-domain policy.
- `DomainValidationService.validateExists` applies the configured existence policy. With the default validator, no domain is rejected solely because it already exists.
- When `autoProvisionUsers` is `true`, at least one normalized domain is required.
- For Microsoft, `autoProvisionUsers=true` additionally requires `msTenantId`, representing a Microsoft single-tenant application requirement.

```mermaid
flowchart TD
    Domains["Requested Allowed Domains"] --> Nulls["Remove Null and Blank Values"]
    Nulls --> Normalize["Trim, Lowercase, and Deduplicate"]
    Normalize --> PublicCheck["Validate Generic Public-Domain Rules"]
    PublicCheck --> PolicyCheck["Apply Email Domain Policy"]
    PolicyCheck --> ExistsCheck["Apply Domain Existence Policy"]
    ExistsCheck --> ProvisionCheck{{"Auto-Provisioning Enabled?"}}
    ProvisionCheck -->|"No"| Valid["Validated Request"]
    ProvisionCheck -->|"Yes"| DomainCount{{"At Least One Domain?"}}
    DomainCount -->|"No"| Reject["Reject Request"]
    DomainCount -->|"Yes"| MicrosoftCheck{{"Microsoft Provider?"}}
    MicrosoftCheck -->|"No"| Valid
    MicrosoftCheck -->|"Yes"| TenantCheck{{"Microsoft Tenant ID Present?"}}
    TenantCheck -->|"Yes"| Valid
    TenantCheck -->|"No"| Reject
```

## OpenFrame Login Compatibility

`isOpenframeLogin(provider)` is a public static helper that recognizes both provider identifiers:

- `openframe-sso`, the canonical persisted and discovery identifier.
- `openframe`, a compatibility alias used by some clients.

The alias is handled consistently for reads, deletes, and toggles. This prevents the alias from falling through to the generic external-provider behavior, which would otherwise report the default-enabled built-in login as disabled.

## Security And Data Handling

The service does not expose stored external client secrets in enabled-provider status responses. Full administrative reads decrypt the secret for editing, while writes use the request secret when building the response after persistence.

The mapper and encryption service form the boundary responsible for secret representation. Callers should use the service API rather than reading `SSOConfig` documents directly, because direct reads can bypass decryption, response shaping, and provider-specific login semantics.

## Extension Points

### Tenant-Specific Domain Existence Rules

Provide an application bean implementing `DomainExistenceValidator` to replace `DefaultDomainExistenceValidator`. The default is conditional on the absence of another implementation, so a tenant or SaaS application can enforce organization-wide uniqueness or other domain ownership rules.

### Post-Change Processing

`SSOConfigProcessor` receives lifecycle notifications for saved, deleted, and toggled configurations. Implementations can use these callbacks to refresh identity-provider state, invalidate caches, or synchronize dependent services without moving those concerns into controllers.

### Provider Metadata

`SSOProperties` is the source for available-provider metadata. Adding a provider to deployment configuration makes it discoverable, but provider-specific validation and persistence behavior must still be compatible with the service's request and entity model.

## Operational Considerations

- A missing OpenFrame login document means password login is enabled; disabling it creates or updates the toggle document.
- A missing external provider document produces a valid disabled configuration response, which is suitable for an initial setup form.
- Repeating an enablement request returns `false` from `toggleEnabled` when the effective state did not change, even though the current state is persisted and post-toggle processing is invoked.
- Domain values are canonicalized before persistence, so callers should expect lowercased, trimmed, deduplicated values.
- Secret-bearing responses should be restricted to administrative flows. Enabled-provider discovery intentionally returns only status and client identifier data.
- The default existence validator does not enforce cross-tenant uniqueness; deployments requiring that behavior must provide an override.

## Component Source Map

The module is implemented by these source files:

- `openframe-api-service-core/src/main/java/com/openframe/api/service/SSOConfigService.java`
- `openframe-api-service-core/src/main/java/com/openframe/api/service/DefaultDomainExistenceValidator.java`

The surrounding API service contains the controllers, DTOs, processors, repository adapters, and configuration components that consume or support these services. Those components remain separate so this module can focus on reusable service policy and orchestration.
