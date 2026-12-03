# Security Core

The Security Core module provides the shared security primitives used by OpenFrame services. It centralizes RSA key loading, JWT encoder and decoder creation, gateway resource-server authentication, OAuth token naming, and PKCE support for OAuth 2.0 authorization-code flows.

The module is published as the Maven artifact `com.openframe.oss:openframe-security-core` at version `7.3.41`. It is consumed by the OpenFrame OSS Tenant together with the related authorization, gateway, and OAuth service libraries.

## Purpose and Scope

Security Core is a Spring-based library rather than a standalone application. Its configuration classes become active when imported or discovered by a host service. The module has four primary responsibilities:

- Load RSA public and private keys from `jwt` configuration properties.
- Expose Nimbus-based `JwtEncoder` and `JwtDecoder` beans.
- Configure gateway resource-server authentication and JWT role authorities.
- Supply stable OAuth token names and cryptographic PKCE helpers.

The module does not implement a login page, token persistence, tenant registration, or OAuth callback controller. Those responsibilities belong to the authorization and OAuth service layers that consume these primitives.

## Architecture Overview

```mermaid
flowchart LR
    Properties["jwt configuration"] --> JwtConfig["JwtConfig"]
    JwtConfig --> KeyMaterial["RSA key material"]
    KeyMaterial --> JwtSecurity["JwtSecurityConfig"]
    JwtSecurity --> Encoder["Nimbus JwtEncoder"]
    JwtSecurity --> Decoder["Nimbus JwtDecoder"]
    GatewayConfig["GatewayAuthSecurityConfig"] --> GatewayChain["Spring Security filter chain"]
    GatewayConfig --> VerifiedDecoder["Gateway verified JWT decoder"]
    GatewayConfig --> Authorities["roles and scope authorities"]
    PKCE["PKCEUtils"] --> OAuthFlow["OAuth authorization code flow"]
    Constants["SecurityConstants"] --> OAuthFlow
    Encoder --> Services["OpenFrame services"]
    Decoder --> Services
    GatewayChain --> Services
```

At startup, `JwtConfig` translates configured PEM values into RSA key objects. `JwtSecurityConfig` uses those keys to expose signing and verification beans. Gateway applications additionally use `GatewayAuthSecurityConfig`, which installs a resource-server filter chain and converts claims into Spring Security authorities.

## Component Responsibilities

| Component | Responsibility |
| --- | --- |
| `AccessDeniedObserver` | Defines an extension point for observing Spring Security access-denied events. |
| `GatewayAuthSecurityConfig` | Enables web and method security, configures JWT resource-server authentication, and imports access-denied handling. |
| `JwtSecurityConfig` | Creates Nimbus JWT encoder and decoder beans from the configured RSA key pair. |
| `JwtConfig` | Binds `jwt.*` properties and parses public and private RSA keys. |
| `SecurityConstants` | Defines OAuth query parameters, token names, and token header names. |
| `PKCEUtils` | Generates OAuth state and PKCE verifier values and derives SHA-256 code challenges. |

## JWT Key Configuration

`JwtConfig` is a Spring service and configuration-properties holder with the prefix `jwt`. It exposes public and private key configuration, together with issuer and audience values for consumers that need to build or validate token claims.

The public key is converted through the configured `KeyConfig` implementation. The private key parser expects PKCS#8 PEM content, removes the `BEGIN PRIVATE KEY` and `END PRIVATE KEY` markers, strips whitespace, Base64-decodes the body, and creates an RSA private key through `KeyFactory`.

A representative configuration shape is shown below. The exact external configuration mechanism is host-application specific.

```yaml
jwt:
  issuer: https://issuer.example.invalid
  audience: openframe
  public-key:
    value: "-----BEGIN PUBLIC KEY-----...-----END PUBLIC KEY-----"
  private-key:
    value: "-----BEGIN PRIVATE KEY-----...-----END PRIVATE KEY-----"
```

Private key material should be injected through a secret-management system and should not be committed to source control. The parser requires a PKCS#8 private key, not a PKCS#1 `BEGIN RSA PRIVATE KEY` value.

## JWT Encoder and Decoder

`JwtSecurityConfig` creates two Spring Security beans:

- `JwtEncoder`: a `NimbusJwtEncoder` backed by an immutable JWK set containing the configured RSA public and private key pair. It is used by services that issue signed JWTs.
- `JwtDecoder`: a `NimbusJwtDecoder` backed by the configured RSA public key. It verifies signatures on incoming JWTs without requiring the private key.

The encoder and decoder share the same configured key pair. Consequently, deployments that issue tokens and deployments that only verify tokens can be separated operationally, but the issuer must publish or otherwise distribute the matching public key to verifiers.

```mermaid
sequenceDiagram
    participant Service as "OpenFrame service"
    participant Config as "JwtConfig"
    participant Encoder as "JwtEncoder"
    participant Decoder as "JwtDecoder"
    participant Token as "JWT"

    Service->>Config: Load configured RSA keys
    Config-->>Encoder: Provide public and private keys
    Service->>Encoder: Sign claims
    Encoder-->>Token: Return signed JWT
    Service->>Decoder: Validate incoming JWT
    Decoder-->>Service: Return verified claims
```

## Gateway Authentication

`GatewayAuthSecurityConfig` is enabled when Spring Security's `HttpSecurity` class is present. It enables web security and method security and defines a `SecurityFilterChain` with the following behavior:

1. CSRF protection is disabled because the gateway is configured as a stateless token-based resource server.
2. CORS handling is disabled at this layer, leaving cross-origin policy to the surrounding gateway or deployment configuration.
3. Requests are permitted by the URL authorization rule. Authentication remains available through the OAuth 2.0 resource-server integration and can be required by method-level security or downstream policy.
4. JWT decoding uses `GatewayVerifiedJwtDecoder`, which is supplied by the security runtime used by the gateway.
5. JWT authorities are collected from the default Spring Security claim conversion and from the `roles` claim.

The `roles` claim is mapped without an authority prefix. A role value such as `ADMIN` therefore becomes the authority `ADMIN`, rather than `ROLE_ADMIN`. This is important when applying `@PreAuthorize`, `@Secured`, or other method-security expressions.

```mermaid
flowchart TD
    Request["Incoming gateway request"] --> FilterChain["Security filter chain"]
    FilterChain --> JwtDecoder["Gateway JWT decoder"]
    JwtDecoder --> Valid{{"JWT valid?"}}
    Valid -->|"no"| Rejected["Authentication rejected"]
    Valid -->|"yes"| Claims["Read JWT claims"]
    Claims --> Authorities["Convert scopes and roles"]
    Authorities --> MethodSecurity["Method security checks"]
    MethodSecurity --> Allowed["Continue to handler"]
    MethodSecurity --> Denied["Access denied observer"]
```

`AccessDeniedObserver` is the module's small integration contract for access-denied reporting. The imported `AccessDeniedExceptionHandler` implementation is supplied by the module runtime but is not included among the provided core component definitions; consumers should treat it as an internal integration detail and depend on the observer contract instead.

## OAuth Constants

`SecurityConstants` prevents string drift between OAuth controllers, clients, and filters. It defines:

- `authorization`: the authorization query parameter name.
- `access_token` and `refresh_token`: token identifiers used in OAuth payloads or parameter handling.
- `Access-Token` and `Refresh-Token`: HTTP header names used when tokens are transported through headers.

The class has a private constructor and exposes only constants. It has no runtime state and is safe to use from any OAuth integration point.

## PKCE Utilities

`PKCEUtils` implements the client-side cryptographic values needed for OAuth 2.0 Proof Key for Code Exchange:

- `generateState()` creates 16 random bytes and encodes them as unpadded Base64URL. The value binds an authorization response to the initiating browser flow and helps prevent CSRF.
- `generateCodeVerifier()` creates 32 random bytes and encodes them as unpadded Base64URL. The verifier remains secret until the authorization-code exchange.
- `generateCodeChallenge(String)` hashes the verifier with SHA-256 using US-ASCII bytes, then encodes the digest as unpadded Base64URL. This is the `S256` challenge form.
- `urlEncode(String)` applies UTF-8 URL encoding for constructing authorization requests.

The expected flow is:

```mermaid
sequenceDiagram
    participant Client as "OAuth client"
    participant Authorization as "Authorization server"
    participant Token as "Token endpoint"

    Client->>Client: Generate state and code verifier
    Client->>Client: Derive S256 code challenge
    Client->>Authorization: Send authorization request with state and challenge
    Authorization-->>Client: Return authorization code and state
    Client->>Client: Verify returned state
    Client->>Token: Exchange code with original verifier
    Token-->>Client: Return access and refresh tokens
```

The caller is responsible for storing the state and verifier safely, validating the returned state before continuing, and ensuring that the original verifier is sent only to the token endpoint.

## Runtime Integration

Security Core is commonly assembled with neighboring OpenFrame libraries:

- The authorization service layer owns login, tenant discovery, SSO, password reset, and authorization-server endpoints.
- The OAuth service layer owns backend-for-frontend OAuth handling and redirect resolution.
- The gateway service layer applies gateway routing, API-key handling, WebSocket policy, and NATS subject validation.
- API service components consume Spring Security's authenticated principal and method-security facilities.

These relationships describe integration boundaries rather than additional files in this documentation set. The module tree supplied for this request does not provide verified documentation files for those sibling modules, so no links to assumed sibling pages are included.

## Security Considerations

- Keep private RSA keys outside source control and rotate them through the deployment secret-management process.
- Ensure every verifier has the correct public key and that issuer and audience validation is configured by the consuming service where required.
- Review the permissive URL authorization rule before exposing a gateway directly. Endpoint protection may depend on method security or upstream controls.
- Preserve the no-prefix `roles` mapping when writing authorization expressions, or change the converter and authorization policy together.
- Always validate OAuth `state` values and use the generated PKCE verifier for the corresponding token exchange.
- Do not log raw access tokens, refresh tokens, PKCE verifiers, private keys, or authorization codes.

## Source Files

The implementation is contained in the following verified source files:

- [`AccessDeniedObserver.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/gatewayauth/AccessDeniedObserver.java)
- [`GatewayAuthSecurityConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/gatewayauth/GatewayAuthSecurityConfig.java)
- [`JwtSecurityConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/security/config/JwtSecurityConfig.java)
- [`JwtConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/security/jwt/JwtConfig.java)
- [`SecurityConstants.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/security/oauth/SecurityConstants.java)
- [`PKCEUtils.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/security/pkce/PKCEUtils.java)
