# Gateway Service Core

## Purpose

The Gateway Service Core module is the reactive edge layer for OpenFrame. It combines Spring Cloud Gateway, Spring WebFlux, Spring Security, Reactor Netty, and NATS WebSocket mediation to expose authenticated HTTP, WebSocket, tool-proxy, and external API entry points.

Its responsibilities are broader than simple route forwarding:

- Authenticate users, agents, and tenant-issued tokens.
- Apply route-specific roles and access modes.
- Resolve tenant-aware upstream destinations.
- Proxy integrated-tool REST and WebSocket traffic.
- Protect NATS and JetStream operations at the command and subject level.
- Enforce API-key authentication and rate limits for external APIs.
- Record audit events, client-version metrics, WebSocket failures, and rate-limit outcomes.
- Configure reliable Netty connections and bounded outbound HTTP behavior.

The module is published as `com.openframe.oss:openframe-gateway-service-core:7.3.41`.

## Position in the Platform

The Gateway Service Core sits between browser clients, agents, integrations, and OpenFrame services. It uses shared OpenFrame libraries for data access, security, auditing, Jackson compatibility, and proxy URL resolution. Its NATS protocol implementation is assembled around the `async_nats` client from the NATS Rust Client repository, pinned at version `0.53.1` in the repository ecosystem.

```mermaid
flowchart LR
    Clients["Browsers, Agents, and External Clients"] --> Edge["Gateway Service Core"]
    Edge --> Security["JWT, API Key, Access, and CORS"]
    Edge --> Routes["HTTP and WebSocket Routes"]
    Edge --> Tools["Integrated Tool Upstreams"]
    Edge --> Nats["NATS and JetStream"]
    Edge --> Services["OpenFrame Services"]
    Edge --> Audit["Audit and Metrics"]
    Tools --> Fleet["Fleet MDM"]
    Tools --> Mesh["MeshCentral"]
```

## Architectural Overview

The module is organized around several cooperating layers:

1. **Transport configuration** establishes Netty socket behavior and bounded `WebClient` timeouts.
2. **HTTP filters and security** normalize credentials, gate client versions, authenticate API keys, resolve JWT issuers, and authorize paths.
3. **HTTP controllers** provide tool health checks, integration tests, general tool REST proxying, and an optional internal authorization probe.
4. **WebSocket routing** maps tool and NATS paths to upstream targets and decorates WebSocket sessions with security, observability, and cleanup behavior.
5. **Tenant routing** applies trusted tenant identifiers and Kubernetes namespace substitutions to upstream URLs.
6. **NATS validation** evaluates client commands, subjects, JetStream consumer creation, and session-owned consumer access before relay.
7. **Upstream resolvers** select per-tool or shared Fleet and MeshCentral destinations.

```mermaid
flowchart TD
    Request["Incoming Request"] --> Origin["Origin Sanitization"]
    Origin --> Credential["Credential Normalization"]
    Credential --> Version["Client Version Metrics and Upgrade Gate"]
    Version --> Auth["JWT or API Key Authentication"]
    Auth --> Access["Path Access Rules"]
    Access --> Route["HTTP or WebSocket Route"]
    Route --> Tenant["Tenant-Aware Upstream Resolution"]
    Tenant --> Validation["NATS Command Validation When Applicable"]
    Validation --> Upstream["Tool, Service, or NATS Upstream"]
    Upstream --> Observability["Audit, Metrics, and Safe Logging"]
```

## HTTP and WebSocket Entry Points

### Tool REST Proxy

`IntegrationController` owns the `/tools` controller surface:

- `GET /tools/{toolId}/health` checks an integration connection.
- `POST /tools/{toolId}/test` runs the same integration connectivity test through an explicit test endpoint.
- `/tools/{toolId}/**` proxies browser-facing tool API calls for GET, POST, PUT, PATCH, DELETE, and OPTIONS.
- `/tools/agent/{toolId}/**` proxies agent-facing tool calls for the same methods.

The controller delegates connection checks to `IntegrationService` and proxy operations to `RestProxyService`. The controller itself does not resolve upstream credentials; that responsibility belongs to the gateway service and tool-specific upstream components.

### Tool WebSocket Proxy

`WebSocketGatewayConfig` registers two dynamic tool routes:

- `/ws/tools/{toolId}/**` for tool API WebSockets.
- `/ws/tools/agent/{toolId}/**` for agent WebSockets.

Both routes use `no://op` as their route URI because `ToolWebSocketProxyUrlFilter` computes the real URI from the integrated-tool record and `ToolUpstreamResolverRegistry`.

`ToolWebSocketProxyUrlFilter` performs the shared lifecycle:

1. Extract the tool identifier from the path.
2. Load the tool by key, or by tenant and key when tenant routing is enabled.
3. Reject missing tools with `404` and disabled tools with an error rather than proxying them.
4. Resolve the REST or WebSocket upstream.
5. Store the resolved URL and tool in exchange attributes.
6. Preserve the original authorization value for downstream handling.
7. Remove client-supplied MeshCentral authentication headers.
8. Allow the specialized filter to mutate the request before forwarding.

`ToolAgentWebSocketProxyUrlFilter` extracts the agent route's tool identifier and selects `/ws/tools/agent`. `ToolApiWebSocketProxyUrlFilter` extracts the API route's identifier, removes the `Origin` header, adds tool API-key headers, and adds MeshCentral upstream authentication when the path requires it. It also strips credential query parameters for MeshCentral control paths.

### NATS WebSocket Routes

Two routes expose NATS through WebSockets:

- `/ws/nats`
- `/ws/nats-api`

Both use `nats-ws-url` as their base URI and attach `NamespaceRewriteGatewayFilter`. The filter rewrites a configured cluster-local namespace placeholder to the trusted tenant namespace in shared deployments. `WebSocketGatewayConfig.NATS_ROUTE_IDS` identifies these routes for the NATS subject filter, which uses the matched route rather than only the request path.

## Authentication and Authorization

### Authorization Token Normalization

`AddAuthorizationHeaderFilter` is a pre-authentication WebFilter. For private paths, it supplies the standard `Authorization: Bearer ...` header when one is absent. Tokens may come from:

- The access-token cookie.
- The alternate access-token header.
- The configured authorization query parameter.

Public installer-file paths and explicitly public client registration, metrics, reinstall, uninstall, and release-version paths are excluded from this lookup. Existing authorization headers take precedence.

`OriginSanitizerFilter` removes an `Origin` header whose value is `null`. This prevents the literal browser origin value from entering downstream request processing.

### JWT Issuer Resolution

`JwtAuthConfig` builds a reactive authentication manager per accepted issuer. The design is intentionally non-blocking because an issuer can route back through the gateway itself. It provides:

- A local public-key decoder for the gateway's own issuer.
- Reactive issuer discovery and JWKS fetching for accepted external issuers.
- Bounded connection and response timeouts.
- A dedicated connection pool with idle and lifetime eviction.
- One retry for an established connection that was reset or closed before the response.
- Short-lived suppression for unreachable issuers.
- Strict issuer validation.
- Token revocation checks after signature validation.

`IssuerUrlProvider` defines the accepted-issuer boundary. `DefaultIssuerUrlProvider` is the OSS fallback and accepts the configured single tenant issuer. A deployment-specific provider can accept a family of tenant issuers while retaining separate tenant-boundary enforcement.

Tenant-issued agent tokens are handled by `TenantKeyAuthentication`. It obtains the tenant from the token issuer, resolves the corresponding key and key identifier, and validates the token without making a remote discovery request.

### Token Revocation

`TokenRevocationChecker` optionally performs reactive Mongo lookups for users, devices, and tenants. It rejects tokens when:

- A user is no longer active.
- A user or device token predates its revocation timestamp.
- A device has been deleted.
- The device's tenant is blocked or deleted.

Results are cached briefly per subject. Missing records and lookup failures do not reject tokens, which makes the check fail-open for availability while still rejecting positive revocation evidence.

`VerifiedTokenRefusal` carries the token and refusal reason to the authentication entry point. `WsAwareAuthenticationEntryPoint` makes failed WebSocket upgrades observable, classifies failures such as missing, expired, invalid, or unavailable tokens, and returns `503` with `Retry-After` when the access store is unavailable rather than incorrectly signing the user out with `401`.

### Path Authorization

`GatewaySecurityConfig` configures the reactive security chain. The principal path policies are:

| Path | Default policy |
| --- | --- |
| `/api/**` | Staff access policy |
| `/tools/agent/**` and `/ws/tools/agent/**` | Agent role |
| `/ws/nats` and `/ws/nats-api` | Staff and NATS access policy |
| `/chat/**` and `/content/**` | Staff or device access policy |
| `/clients/**` | Agent role, except explicitly public client endpoints |
| `/tools/**` | Tool access policy, normally Admin and Owner |
| `/ws/tools/**` | WebSocket tool-session access policy |
| Installer file routes | Public GET access |
| OPTIONS requests | Permitted |

Access modes can be global or tenant-specific. `GatewayAccessModeOnCondition` activates access-resolution infrastructure when either the global mode or at least one tenant override is not off. `GatewayAccessConfiguration` then creates reactive access resolution and listens for Redis access-change events so cached access decisions can be evicted.

`AuditedAccessDeniedHandler` records access refusals before delegating to Spring Security's bearer-token denial handler.

### CORS

`CorsConfig` binds the global Spring Cloud Gateway CORS configuration when CORS is enabled. `CorsDisableConfig` is selected when `openframe.gateway.disable-cors=true` and creates a permissive filter with credentials, wildcard origin patterns, all methods, all headers, and exposed incident-report and content-disposition headers. The permissive mode is intended for same-domain SaaS deployment and should not replace explicit origin policy for cross-origin OSS deployment.

## External API Authentication and Rate Limiting

`ApiKeyAuthenticationFilter` is a global filter for `/external-api/**`:

1. Swagger and OpenAPI paths are passed through.
2. Other external API requests must include `X-API-Key`.
3. `ApiKeyValidationService` validates the key and increments request accounting.
4. `RateLimitService` checks the key's limits, optionally scoped by tenant.
5. Allowed requests receive rate-limit headers when configured.
6. The filter replaces the raw API key with `X-API-Key-Id` and `X-User-Id` context headers.
7. The raw key is removed before forwarding.
8. Invalid keys return `401`.
9. Exceeded limits return `429` with `Retry-After: 60`.
10. Unexpected filter failures return a JSON `500` response.

`RateLimitConstants` centralizes the log message templates used by rate-limit operations. Rate-limit responses can expose minute, hour, and day limit and remaining counts.

```mermaid
sequenceDiagram
    participant Client
    participant Gateway
    participant KeyService
    participant RateService
    participant ExternalApi

    Client->>Gateway: Request with X-API-Key
    Gateway->>KeyService: Validate key and record request
    KeyService-->>Gateway: Key identity or refusal
    Gateway->>RateService: Check tenant-scoped limits
    RateService-->>Gateway: Allowed or exceeded
    alt allowed
        Gateway->>ExternalApi: Forward with user and key-id context
        ExternalApi-->>Gateway: Response
        Gateway-->>Client: Response with optional rate headers
    else exceeded
        Gateway-->>Client: 429 with Retry-After
    end
```

## Client Version Gating and Metrics

`ClientVersionMetricsFilter` runs before `ClientUpgradeGateFilter`. It records client kind, shell version, bundle version, tenant, and authenticated subject. A bounded Caffeine cache suppresses duplicate “Client seen” logs for the same user and build for 24 hours while request counters continue to be recorded.

`ClientUpgradeGateFilter` can reject mobile clients whose bundle version is below the configured minimum. It exempts OPTIONS requests, WebSocket upgrades, OAuth, actuator, health, and WebSocket paths. When enforcement is enabled, it returns `426 Upgrade Required` with a structured response containing the minimum bundle version and the platform store URL. Missing client headers can either pass or be rejected according to policy.

## Tenant-Aware Routing

`TenantRoutingHeaders` defines the trusted `X-Tenant-Id` and `X-Tenant-Ns` request headers. The headers are expected to be injected and validated at the trust boundary. The helper methods:

- Read the tenant identifier and Kubernetes namespace.
- Validate namespaces as DNS-1123 labels.
- Replace the namespace label immediately before `svc.cluster.local`.
- Preserve URI scheme, authority details, raw path, query, and fragment.

`NamespaceRewriteGatewayFilter` applies this behavior only to routes where it is explicitly attached, and only when tenant routing is enabled. This prevents fixed-namespace shared infrastructure routes from being rewritten accidentally.

`FleetMultiTenancyProperties` configures a master switch, Fleet endpoint allowlist, and independent REST and WebSocket upstream endpoints. `FleetUpstreamResolver` uses the shared Fleet endpoint only when multi-tenancy is enabled and the relevant endpoint URL is non-blank. Otherwise it preserves the per-tenant `IntegratedTool` routing behavior.

`MeshCentralUpstreamResolver` uses configured REST and WebSocket endpoints. In shared mode it rewrites the host namespace and substitutes `tenant-uuid` in the configured path prefix. It avoids duplicating a prefix when a Mesh relay URL is already tenant-scoped.

## NATS WebSocket Security

The NATS WebSocket layer treats the gateway as a policy enforcement point rather than a transparent tunnel. `NatsCommandValidator` defines an ordered, stateless validation rule that receives command and session context. `NatsValidationResult` distinguishes four outcomes:

- **Allowed**: relay the command.
- **Refused**: drop it and allow NATS-style permission failure behavior.
- **Close session**: terminate the session because the command must never reach NATS.
- **Protocol violation**: stop or close parsing according to session policy.
- **Undecided**: a lookup or policy decision failed; observation mode may relay it while enforcement mode refuses it.

### Subject Validation

`SubscribeSubjectValidator` permits `SUB` only when the client's subject policy allows subscription. `PublishSubjectValidator` applies the same principle to `PUB` and `HPUB`, and also checks reply subjects so a request cannot cause a responder to publish into another client's inbox or subject.

The validation order gives specialized JetStream rules a chance to run after generic publish checks. `ConnectCredentialsValidator` rejects credential-bearing `CONNECT` commands by closing the session because credentials are not needed through the gateway.

### JetStream Consumer Validation

`JetStreamApiSubject` models the stream, optional consumer name, and optional filter subject parsed from consumer-create subjects. `JetStreamConsumerCreateValidator`:

1. Recognizes consumer-create publish subjects.
2. Parses the request body.
3. Refuses ambiguous configurations.
4. Refuses durable consumers so client-created state cannot outlive the session.
5. Requires push delivery subjects to be subscribable by the same client.
6. Selects the first `StreamConsumerAuthorizer` supporting the stream.
7. Remembers allowed consumers in the session registry.

`SubjectPolicyConsumerAuthorizer` is the default last-resort authorizer. It rejects unfiltered consumers and allows filtered consumers only when every filter subject is subscribable under the client's policy. Product-specific stream rules can be added through `NatsSubjectPatternContributor` and specialized `StreamConsumerAuthorizer` implementations.

`JetStreamConsumerAccessValidator` protects later consumer operations such as consumer information, deletion, and message pulls. A session may access only consumers that it created through this gateway, preventing a client from using a learned consumer name to access another session's consumer.

## Netty and Outbound HTTP Configuration

`NettySocketConfig` customizes server, gateway client, and WebSocket client channels:

- `SO_LINGER` is set to zero.
- `TCP_NODELAY` is enabled.
- WebSocket forwarding uses a Reactor Netty client.

`WebClientConfig` creates the shared WebClient builder with:

- A 30-second connect timeout.
- A 30-second response timeout.
- 30-second read and write handlers.
- Reactor Netty transport.
- `Jackson2Compatibility` codec configuration.

These settings bound slow upstream behavior and keep proxy operations reactive.

## Observability and Audit Boundaries

The module deliberately records security and routing outcomes at the edge:

- `GatewayAudit` is used for API-key refusals, rate-limit failures, access denials, and invalid or revoked token outcomes.
- `GatewayTrafficMetrics` records client builds, upgrade-required responses, and rejected WebSocket upgrades.
- `UriLogFormat.withoutQuery` removes query strings from URI log output so credentials and other query data are not logged.
- WebSocket decoration in `WebSocketGatewayConfig` can add frame logging, cleanup, traffic metrics, JWT claim handling, relay access watching, remote-session caps, NATS filtering, and gateway audit behavior.

The WebSocket proxy cleanup wrapper and frame logging are disabled by default and enabled through their respective configuration properties.

## Representative Request Flows

### Authenticated Tool WebSocket

```mermaid
flowchart TD
    Start["WebSocket Upgrade"] --> Normalize["Resolve Bearer Token"]
    Normalize --> Security["Apply Gateway Security Rules"]
    Security --> Route["Match Tool WebSocket Route"]
    Route --> Lookup["Load Integrated Tool"]
    Lookup --> Enabled{{"Tool Enabled?"}}
    Enabled -->|"No"| Reject["Reject Request"]
    Enabled -->|"Yes"| Resolve["Resolve Tool Upstream"]
    Resolve --> Mutate["Remove Client Mesh Auth and Add Upstream Auth"]
    Mutate --> Decorate["Apply WebSocket Security and Metrics Decorator"]
    Decorate --> Proxy["Proxy WebSocket Session"]
```

### NATS Command

```mermaid
flowchart TD
    NatsRequest["NATS Command over WebSocket"] --> Parse["Parse Command"]
    Parse --> ConnectRule["CONNECT Credential Rule"]
    ConnectRule --> SubscribeRule["SUB Subject Rule"]
    SubscribeRule --> PublishRule["PUB or HPUB Subject Rule"]
    PublishRule --> JetStreamCreate["JetStream Consumer Create Rule"]
    JetStreamCreate --> ConsumerAccess["Session Consumer Ownership Rule"]
    ConsumerAccess --> Decision{{"Allowed?"}}
    Decision -->|"Yes"| Relay["Relay to NATS"]
    Decision -->|"No"| Refuse["Refuse, Close, or Mark Undecided"]
```

## Configuration Surface

The core configuration properties referenced by the module include:

| Property family | Function |
| --- | --- |
| `openframe.gateway.tenant-routing.*` | Enable tenant-aware lookups and namespace rewrites |
| `openframe.fleet.multi-tenancy.*` | Configure shared Fleet routing and endpoint allowlists |
| `openframe.gateway.internal.enable` | Enable the internal authorization probe |
| `openframe.gateway.websocket.proxy-cleanup.*` | Enable WebSocket cleanup and related logging behavior |
| `openframe.gateway.disable-cors` | Select configured or permissive CORS behavior |
| `openframe.gateway.security.auth-skip-paths` | Permit paths authenticated by an upstream proxy |
| `openframe.gateway.token-revocation.*` | Enable and size token revocation caching |
| `openframe.security.jwt.*` | Configure JWT issuer, discovery, and cache behavior |
| `openframe.access.*` | Configure global and tenant-specific access modes |
| `spring.cloud.gateway.globalcors.*` | Configure standard CORS rules |
| `nats-ws-url` | Base URI for NATS WebSocket routes |

## Published and Consumed Artifacts

The repository publishes the Gateway Service Core library as Maven coordinates `com.openframe.oss:openframe-gateway-service-core:7.3.41`. The OpenFrame OSS Tenant consumes this artifact at version `7.0.11` according to the repository ecosystem snapshot. The module also participates in the broader OpenFrame OSS Library release, which publishes related data, security, API, and service-core libraries at version `7.3.41`.

## Operational Considerations

- Keep all gateway filters and resolver lookups non-blocking; blocking work can stall the Netty event loop.
- Treat `X-Tenant-Id` and `X-Tenant-Ns` as trusted only after upstream tenant-context enforcement.
- Keep namespace substitution constrained to valid DNS labels and cluster-local service hosts.
- Do not log full upstream URIs when query parameters may contain credentials; use query-free formatting.
- Enable token revocation when immediate user, device, or tenant deactivation is required, and size its cache TTL according to the acceptable revocation window.
- Configure both Fleet API and WebSocket upstreams when migrating both planes to shared Fleet routing.
- Keep NATS subject patterns narrow. Consumer creation is authorized from both the API subject and request body because the body determines what a consumer can read.
- Use access shadow mode to observe would-be refusals before enabling enforcement for a tenant or globally.
- Preserve the distinction between an unavailable authorization dependency and an invalid token; the former should remain a retryable service-unavailable response.
