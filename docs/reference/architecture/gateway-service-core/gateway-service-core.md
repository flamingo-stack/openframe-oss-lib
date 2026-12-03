# Gateway Service Core

## Purpose

Gateway Service Core is the reactive edge layer for OpenFrame. It packages the Spring Cloud Gateway configuration, WebFlux security, HTTP and WebSocket proxying, tenant-aware upstream routing, NATS-over-WebSocket authorization, API-key protection for external APIs, client-version enforcement, and gateway observability used by OpenFrame services and agents.

The module is published as Maven artifact `com.openframe.oss:openframe-gateway-service-core` at version `7.3.41`. It is consumed by OpenFrame OSS Tenant as `7.0.11`; the repository ecosystem snapshot is partial, so additional consumers may exist.

## Architectural Role

The Gateway Service Core sits between browsers, agents, API clients, and internal OpenFrame services. It authenticates requests before they reach protected routes, resolves an upstream from the requested tool or tenant, and preserves reactive execution throughout the request lifecycle.

```mermaid
flowchart LR
    Client["Browser, Agent, or API Client"] --> Edge["Gateway Service Core"]
    Edge --> Auth["JWT, API Key, and Tenant Checks"]
    Edge --> Tool["Tool HTTP and WebSocket Proxies"]
    Edge --> Nats["NATS and JetStream WebSocket Gateway"]
    Edge --> Fleet["Fleet MDM Upstream"]
    Edge --> Mesh["MeshCentral Upstream"]
    Edge --> Services["OpenFrame APIs and Services"]
    Edge --> Metrics["Metrics and Audit Events"]
```

The module depends on shared OpenFrame libraries for data repositories, JWT configuration, Jackson compatibility, proxy URL resolution, client-version models, and audit writing. It also uses the NATS Rust client ecosystem indirectly through the NATS-facing gateway protocol and publishes the gateway artifact for Java consumers.

## Request Processing Model

Most request processing is implemented as ordered WebFlux filters and Spring Security filters. The order is important: request normalization and client telemetry happen before upgrade enforcement, authorization headers are synthesized before JWT authentication, and route-specific proxy filters run after the gateway has selected a route.

```mermaid
flowchart TD
    Start["Incoming HTTP or WebSocket Request"] --> Origin["Sanitize Null Origin"]
    Origin --> ClientMetrics["Record Client Version Metrics"]
    ClientMetrics --> Upgrade["Apply Mobile Upgrade Gate"]
    Upgrade --> Token["Resolve Bearer Token"]
    Token --> Security["Authenticate JWT and Check Revocation"]
    Security --> ApiKey["Authenticate External API Key When Applicable"]
    ApiKey --> Route["Select Gateway Route"]
    Route --> Tenant["Apply Tenant Namespace or Tool Routing"]
    Tenant --> Proxy["Proxy HTTP or WebSocket Traffic"]
    Proxy --> Audit["Record Metrics and Audit Information"]
```

A rejection is normally produced at the layer that owns the decision. For example, `ApiKeyAuthenticationFilter` writes JSON responses directly because a low-level WebFlux filter is not handled by controller advice, while `WsAwareAuthenticationEntryPoint` delegates the final 401 response to Spring Security after recording the WebSocket rejection.

## Public Gateway Routes

The route constants in `WebSocketGatewayConfig` define the WebSocket surface shown below. HTTP tool and external API routes are handled by controllers and global filters in the same artifact.

| Surface | Path | Authorization or Behavior |
|---|---|---|
| Tool REST proxy | `/tools/{toolId}/**` | Administrative tool proxy; resolved through the tool registry |
| Agent REST proxy | `/tools/agent/{toolId}/**` | Agent-scoped proxy; requires the agent role |
| Tool WebSocket proxy | `/ws/tools/{toolId}/**` | Administrative tool WebSocket proxy |
| Agent WebSocket proxy | `/ws/tools/agent/{toolId}/**` | Agent-scoped tool WebSocket proxy |
| NATS WebSocket | `/ws/nats` | NATS protocol relay for agents and administrators |
| NATS API WebSocket | `/ws/nats-api` | NATS API relay for agents and administrators |
| External API | `/external-api/**` | API-key authentication, rate limiting, and user-context headers |
| Integration health | `/tools/{toolId}/health` | Tests the configured integration connection |
| Integration test | `/tools/{toolId}/test` | Tests the configured integration connection |
| Internal authorization probe | `/internal/authz/probe` | Enabled only when `openframe.gateway.internal.enable` is true |

The route table documents paths visible in the supplied module sources. Other routes may be added by applications that compose this library.

## HTTP Integration Proxying

`IntegrationController` exposes health and test operations and delegates general tool traffic to `RestProxyService`. Requests support GET, POST, PUT, PATCH, DELETE, and OPTIONS. The controller preserves the tool identifier and request body while the service resolves the actual upstream.

The WebClient foundation uses Reactor Netty with:

- A 30-second connection timeout.
- A 30-second response timeout.
- 30-second read and write timeout handlers.
- Jackson codecs supplied by `Jackson2Compatibility`.

`NettySocketConfig` applies low-level transport defaults to the reactive server, Spring Cloud Gateway HTTP clients, and the Reactor Netty WebSocket client. `SO_LINGER` is set to zero and `TCP_NODELAY` is enabled to favor prompt connection closure and low-latency frames.

## WebSocket Tool Proxying

`WebSocketGatewayConfig` creates route entries with `no://op` placeholder URIs. The route filter replaces the gateway request URL with the resolved tool WebSocket URI before proxying. The filter order is immediately after `RouteToRequestUrlFilter`, so the request URL attribute is available for mutation.

`ToolWebSocketProxyUrlFilter` supplies the shared behavior:

1. Extract the tool identifier from the request path.
2. Load the integrated tool through `ReactiveIntegratedToolRepository`.
3. Use tenant-scoped lookup when `openframe.gateway.tenant-routing.enabled` is true; otherwise use the single-tenant lookup.
4. Return not found when the tool does not exist and reject disabled tools.
5. Resolve the WebSocket URI through `ToolUpstreamResolverRegistry`.
6. Remove client-supplied MeshCentral authorization headers.
7. Preserve the original Authorization header as an exchange attribute when present.
8. Allow the specialized filter to mutate the URI and request headers.

`ToolAgentWebSocketProxyUrlFilter` reads the agent route's tool identifier from the fourth path segment and uses `/ws/tools/agent` as its endpoint prefix. `ToolApiWebSocketProxyUrlFilter` reads the API route identifier from the third path segment, rejects malformed paths with 400, removes the Origin header, adds tool API-key headers, and adds MeshCentral control authentication when the path requires it.

```mermaid
sequenceDiagram
    participant Client
    participant Gateway
    participant Repository
    participant Resolver
    participant Tool

    Client->>Gateway: WebSocket upgrade to /ws/tools/{toolId}/...
    Gateway->>Repository: Find enabled tool by tenant and key
    Repository-->>Gateway: Integrated tool configuration
    Gateway->>Resolver: Resolve WebSocket upstream
    Resolver-->>Gateway: Proxy URI
    Gateway->>Gateway: Remove client Mesh auth and add tool credentials
    Gateway->>Tool: Forward WebSocket upgrade
    Tool-->>Client: Proxied WebSocket session
```

## NATS WebSocket Security

NATS traffic is relayed through `/ws/nats` and `/ws/nats-api`. `WebSocketServiceSecurityDecorator` and the NATS components supplied to it enforce protocol-aware policy before commands are forwarded. The policy is intentionally stricter than simple route authentication because a client can otherwise use publish, subscribe, reply, or JetStream consumer fields to reach another tenant or subject.

### Command Validation Pipeline

`NatsCommandValidator` is a stateless extension point. Validators are selected by `appliesTo`, ordered with Spring `@Order`, and evaluated with a `NatsClientContext`. The supplied order establishes the following progression:

1. `SubscribeSubjectValidator` at order 200 permits only subjects allowed by the client's subscription policy.
2. `PublishSubjectValidator` at order 300 checks publish subjects and ensures reply subjects are also subscribable by the client.
3. `JetStreamConsumerCreateValidator` at order 400 parses consumer-create payloads, refuses ambiguous and durable consumers, validates push delivery subjects, delegates stream-specific authorization, and remembers allowed consumers in the session registry.
4. `JetStreamConsumerAccessValidator` at order 500 permits `INFO`, `DELETE`, and `MSG.NEXT` access only for consumers created by the same session.
5. `ConnectCredentialsValidator` at order 100 closes sessions that put credentials in a `CONNECT` command because credentials are not needed through this gateway.

The validator result distinguishes forwarding from refusal:

| Result | Gateway Behavior |
|---|---|
| `Allowed` | Relay the command unchanged |
| `Refused` | Drop the command and let the client observe a NATS-style permissions failure |
| `CloseSession` | End the session without forwarding the command |
| `ProtocolViolation` | Handle malformed protocol input according to session policy |
| `Undecided` | Observe or refuse according to enforcement mode when a lookup cannot decide |

`SubjectPolicyConsumerAuthorizer` is the lowest-precedence fallback for JetStream consumers. It rejects unfiltered consumers and otherwise requires every filter subject to pass the client's subscription policy. Product applications can add `NatsSubjectPatternContributor` implementations for additional publish and subscribe patterns, and can add earlier `StreamConsumerAuthorizer` implementations for streams with ownership rules that cannot be inferred from subject permissions.

```mermaid
flowchart TD
    Command["NATS Client Command"] --> Applicable["Find Applicable Validators"]
    Applicable --> Subscribe["Check Subscribe Subject"]
    Subscribe --> Publish["Check Publish and Reply Subjects"]
    Publish --> Create["Check JetStream Consumer Create"]
    Create --> Access["Check Session Consumer Ownership"]
    Access --> Decision{{"Allowed?"}}
    Decision -->|"Yes"| Relay["Relay to NATS"]
    Decision -->|"No"| Refuse["Refuse or Close Session"]
```

`JetStreamApiSubject` represents the stream, optional consumer name, and optional filter subject parsed from consumer-create subjects. This keeps subject parsing separate from request-body parsing, where filters, durability, and delivery mode are known.

## Authentication And Authorization

### JWT Authentication

`GatewaySecurityConfig` enables reactive resource-server security and maps both `roles` and `scope` claims to Spring authorities. The principal claim is `sub`. The default security chain disables CSRF, CORS integration inside Spring Security, HTTP Basic, and form login, then applies role checks to protected path families:

- `/api/**` requires `ADMIN`.
- `/tools/agent/**` and `/ws/tools/agent/**` require `AGENT`.
- `/tools/**` and `/ws/tools/**` require `ADMIN`.
- `/ws/nats` and `/ws/nats-api` accept `AGENT` or `ADMIN`.
- `/chat/**` and `/content/**` accept `AGENT` or `ADMIN`.
- Most `/clients/**` routes require `AGENT`, with registration and selected release or metrics paths permitted.

An optional higher-precedence security chain permits configured `openframe.gateway.security.auth-skip-paths`, intended for paths already authenticated by an upstream gateway.

`AddAuthorizationHeaderFilter` supports bearer tokens from the standard Authorization header, the access-token cookie, the `Access-Token` header, and the configured authorization query parameter. It only synthesizes the header for private route families. `OriginSanitizerFilter` removes an Origin header whose value is the literal `null`.

### Per-Issuer JWT Resolution

`JwtAuthConfig` caches reactive authentication managers per issuer. The local issuer uses the configured public key; accepted external issuers use non-blocking issuer discovery and JWKS retrieval with bounded timeouts. Untrusted issuers are rejected before cache or network access. Discovery failures are briefly cached to avoid repeatedly issuing outbound requests during an issuer outage.

`IssuerUrlProvider` defines the accepted issuer boundary. `DefaultIssuerUrlProvider` is the self-hosted fallback and accepts the configured single tenant issuer. A SaaS implementation may override it to resolve a family of tenant issuers.

After signature and standard claim validation, `TokenRevocationChecker` can reject tokens for inactive or revoked users, deleted devices, and blocked or deleted tenants. Its checks are disabled by default, cached per subject, and fail open on lookup failure so a database outage does not disconnect every client.

`WsAwareAuthenticationEntryPoint` makes failed WebSocket upgrades observable by classifying them as missing, expired, or invalid tokens, incrementing gateway metrics, and logging correlation information before returning the standard bearer-token 401 response.

## External API Keys And Rate Limiting

`ApiKeyAuthenticationFilter` is a global filter for `/external-api/**`:

1. It bypasses direct API documentation paths.
2. It requires `X-API-Key`.
3. It validates the key and increments request accounting through `ApiKeyValidationService`.
4. It checks minute, hour, and day limits through `RateLimitService`.
5. It adds rate-limit response headers when configured.
6. It removes the raw API key and forwards `X-API-Key-Id` and `X-User-Id` context headers.
7. It records successful and failed requests.

Missing or invalid keys produce a JSON 401. A limit violation produces a JSON 429 with `Retry-After: 60` and current limit headers. Unexpected filter failures produce a JSON 500. `RateLimitConstants` centralizes logging message templates used by rate-limit operations.

In tenant-routing mode, validation, statistics, and rate-limit keys are scoped with the trusted tenant identifier. In single-tenant mode, the tenant header is not read.

## Client Version Enforcement And Telemetry

`ClientVersionMetricsFilter` runs before `ClientUpgradeGateFilter` and records requests even when the request will later be rejected. It parses `X-OpenFrame-Client`, records kind, shell version, and bundle version, and logs each authenticated user/build combination at most once per day using a bounded Caffeine cache. Requests without the header are still counted, and native WebView origins are classified as legacy clients.

`ClientUpgradeGateFilter` can require a minimum mobile bundle version. OPTIONS, health, actuator, OAuth, and WebSocket paths are exempt. Missing headers are either accepted or rejected according to `enforce-missing-header`. A below-minimum mobile client receives HTTP 426 with a JSON `ClientUpgradeRequiredResponse`, the minimum bundle version, and the appropriate store URL.

## Tenant-Aware Routing

`TenantRoutingHeaders` defines the trusted `X-Tenant-Id` and `X-Tenant-Ns` request headers. The upstream tenant-context enforcement is responsible for establishing trust; this module validates namespace shape before using it in a Kubernetes hostname.

`NamespaceRewriteGatewayFilter` is attached only to routes that need dynamic cluster-local routing. When enabled, it rewrites the namespace label immediately before `svc.cluster.local` in the route target. It is used by the NATS WebSocket routes and is a no-op for single-tenant deployments.

`TenantRoutingHeaders.applyToUri` preserves raw authority, path, query, and fragment components. Preserving raw query text is important for credentials containing base64 padding and other characters that strict URI builders may reject.

## Tool Upstream Resolution

### Fleet MDM

`FleetUpstreamResolver` handles tool identifier `fleetmdm-server`. When `openframe.fleet.multi-tenancy.enabled` is true and the relevant endpoint URL is configured, REST and WebSocket traffic use the shared Fleet upstream. API and WebSocket routing are gated independently, so an API-only rollout continues to use the stored per-tenant WebSocket URL.

`FleetMultiTenancyProperties` binds the feature switch, endpoint allowlist, and separate API and WebSocket upstream URL and port settings under `openframe.fleet.multi-tenancy.*`. The allowlist is expressed as method-plus-path patterns and is intended to restrict the Fleet browser proxy when shared-DB multi-tenancy is enabled.

### MeshCentral

`MeshCentralUpstreamResolver` handles `meshcentral-server`. It resolves configured REST and WebSocket endpoints without requiring a MongoDB lookup for every request. In multi-tenant mode it rewrites the service namespace and replaces the `tenant-uuid` path-prefix token with the trusted tenant identifier. It avoids duplicating a prefix already present in a Mesh relay path.

`UriLogFormat.withoutQuery` provides safe proxy logging by retaining scheme, authority, and path while omitting query credentials.

## CORS Behavior

`CorsConfig` binds the standard Spring Cloud Gateway global CORS configuration and installs a reactive CORS filter unless `openframe.gateway.disable-cors` is true. `CorsDisableConfig` is selected when that property is true and installs a permissive filter allowing all origins, methods, and headers with credentials. The permissive mode is intended for same-domain SaaS deployment and should be reviewed carefully for cross-origin OSS deployments.

## Audit And Observability

`ReactiveAuditRecorder` resolves an audit caller from the authenticated JWT, API-key context headers, or a system fallback. It attaches request metadata and the served tenant identifier, then writes events through `ReactiveAuditEventWriter`. It supports normal writes and deduplicated writes with a configurable once window.

The module also provides or consumes gateway metrics for:

- Client requests by client kind and version.
- Required client upgrades.
- Rejected WebSocket upgrades and rejection reasons.
- Gateway traffic and WebSocket session behavior.

The WebSocket configuration can wrap the Reactor Netty client with `ProxySessionCleanupWebSocketClient` when cleanup or frame logging is enabled. The decorated `WebSocketService` combines JWT claim handling, traffic metrics, logging, MeshCentral command policy, relay access observation, remote-session caps, and NATS subject filtering.

## Configuration Summary

The following properties are used directly by the supplied components. Values are deployment-specific and should be provided by the composing application.

| Property | Purpose |
|---|---|
| `nats-ws-url` | Target URI for NATS WebSocket routes |
| `openframe.gateway.tenant-routing.enabled` | Enables tenant-scoped lookup and per-request namespace routing |
| `openframe.fleet.multi-tenancy.enabled` | Enables shared Fleet routing and browser-proxy policy |
| `openframe.fleet.multi-tenancy.allowed-endpoints` | Fleet browser-proxy method and path allowlist |
| `openframe.fleet.multi-tenancy.upstream.api.*` | Shared Fleet REST endpoint |
| `openframe.fleet.multi-tenancy.upstream.websocket.*` | Shared Fleet WebSocket endpoint |
| `openframe.gateway.security.auth-skip-paths` | Paths authenticated by an upstream boundary |
| `openframe.gateway.internal.enable` | Enables the internal authorization probe |
| `openframe.gateway.disable-cors` | Selects configured or permissive CORS behavior |
| `openframe.gateway.websocket.proxy-cleanup.enabled` | Enables the WebSocket proxy cleanup wrapper |
| `openframe.gateway.token-revocation.enabled` | Enables subject and tenant revocation checks |
| `openframe.gateway.token-revocation.cache-ttl` | Cache duration for revocation state |
| `openframe.security.jwt.*` | Issuer, key, discovery, and JWT manager cache settings |
| `spring.cloud.gateway.globalcors.cors-configurations.[/**].*` | Standard CORS configuration |

## Failure And Security Boundaries

- Do not treat `X-Tenant-Id` or `X-Tenant-Ns` as client-controlled identity. They are trusted only after upstream tenant-context enforcement.
- Do not pass raw proxy query strings into logs. `UriLogFormat` intentionally removes queries from proxy log output.
- Do not bypass the WebSocket NATS validators when adding a route. Subject and consumer authorization is separate from JWT role authorization.
- Keep issuer allowlisting before discovery. This prevents untrusted JWT issuers from causing outbound discovery requests.
- Preserve reactive behavior in repository, issuer, and revocation lookups. Blocking work can stall the Netty event loop.
- Keep API-key error responses inside the filter because controller exception handlers do not handle failures at that layer.
- Treat permissive CORS as a deployment decision, not a universal default.

## Source Files

The core implementation is in the repository paths below. These links point to the repository source at the default branch.

- [WebSocket gateway configuration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-gateway-service-core/src/main/java/com/openframe/gateway/config/ws/WebSocketGatewayConfig.java)
- [Tool WebSocket proxy filter](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-gateway-service-core/src/main/java/com/openframe/gateway/config/ws/ToolWebSocketProxyUrlFilter.java)
- [NATS command validation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-gateway-service-core/src/main/java/com/openframe/gateway/config/ws/nats/validation/NatsCommandValidator.java)
- [Gateway security configuration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-gateway-service-core/src/main/java/com/openframe/gateway/security/GatewaySecurityConfig.java)
- [JWT authentication configuration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-gateway-service-core/src/main/java/com/openframe/gateway/security/JwtAuthConfig.java)
- [API-key authentication filter](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-gateway-service-core/src/main/java/com/openframe/gateway/filter/ApiKeyAuthenticationFilter.java)
- [Tenant routing helpers](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-gateway-service-core/src/main/java/com/openframe/gateway/tenant/TenantRoutingHeaders.java)
- [Fleet upstream resolver](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-gateway-service-core/src/main/java/com/openframe/gateway/upstream/fleet/FleetUpstreamResolver.java)
- [MeshCentral upstream resolver](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-gateway-service-core/src/main/java/com/openframe/gateway/upstream/meshcentral/MeshCentralUpstreamResolver.java)
