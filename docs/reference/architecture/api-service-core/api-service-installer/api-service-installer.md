# Api Service Installer

The Api Service Installer module provides the value objects and deterministic helper logic used to create, validate, and deliver OpenFrame agent installer links. It belongs to the `openframe-api-service-core` Maven artifact and sits between API-facing installer workflows and the lower-level secret-generation utilities.

The module is intentionally small. It does not persist installer state, expose HTTP endpoints, or retrieve installer files by itself. Instead, it supplies the data contracts and security-related primitives that controllers, processors, and repositories can compose into a complete installer-link workflow.

## Module Responsibilities

The Api Service Installer module has four responsibilities:

- Represent a downloadable installer and its binary content.
- Represent the identity and secret material associated with a newly created installer link.
- Derive a stable installer code from a token without exposing the token in diagnostic output.
- Validate that a candidate installer host has a syntactically valid, non-empty hostname form.

## Architecture Overview

The module has two kinds of components:

1. **Data contracts**: `InstallerDownload` and `NewInstallerLink` carry installer metadata between application layers.
2. **Static helpers**: `InstallerLinkCode` derives link codes, while package-private `InstallerHosts` validates host names.

```mermaid
flowchart LR
    Workflow["Installer Workflow"] --> Link["NewInstallerLink"]
    Workflow --> Download["InstallerDownload"]
    Workflow --> Code["InstallerLinkCode"]
    Workflow --> Hosts["InstallerHosts"]
    Code --> Secret["SecretKeyGenerator"]
    Link --> Persist["Link Persistence"]
    Download --> Response["Installer Response"]
    Hosts --> Workflow
```

`SecretKeyGenerator` is supplied by the `openframe-core` artifact. The Api Service Installer module contributes the installer-specific seed label and delegates the actual derivation operation to that shared utility.

## Component Summary

| Component | Visibility | Role |
| --- | --- | --- |
| `InstallerDownload` | Public | Mutable Lombok data object containing an install-code identifier, file name, and installer bytes. |
| `InstallerHosts` | Package-private | Utility class that checks whether a domain matches the module's hostname pattern. |
| `InstallerLinkCode` | Public | Utility class that derives an installer link code from a token using a namespace-specific seed label. |
| `NewInstallerLink` | Public | Immutable Lombok value object containing organization, user, MSP, and token metadata for a new link. |

## Installer Link Lifecycle

A typical application workflow uses these components in the following order:

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Controller as "Installer Controller"
    participant Service as "Installer Service"
    participant Code as "InstallerLinkCode"
    participant Secret as "SecretKeyGenerator"
    participant Store as "Installer Repository"

    Client->>Controller: Request installer link
    Controller->>Service: Validate request and host
    Service->>Code: Derive code from token
    Code->>Secret: Derive namespaced secret
    Secret-->>Code: Deterministic code
    Code-->>Service: Installer link code
    Service->>Store: Save link metadata
    Service-->>Controller: NewInstallerLink result
    Controller-->>Client: Link response
```

The exact controller and repository orchestration is outside this module. The diagram describes the intended composition boundary rather than a method-level call graph for the four classes listed here.

## InstallerDownload

`InstallerDownload` is a public data transfer object for installer file delivery. It contains:

- `installCodeId`: the identifier connecting the file to an installation code.
- `fileName`: the name presented to the client when the file is downloaded.
- `content`: the installer bytes.

The class uses Lombok `@Data`, `@Builder`, `@NoArgsConstructor`, and `@AllArgsConstructor`, providing getters, setters, equality, string conversion, a builder, and both no-argument and full-argument construction paths.

The `content` field is annotated with `@ToString.Exclude`. This prevents binary installer content from being included in generated diagnostic strings, which reduces log volume and avoids accidentally writing executable content to logs.

```mermaid
flowchart TD
    FileSource["Installer File Source"] --> Download["InstallerDownload"]
    CodeId["Install Code Identifier"] --> Download
    FileName["Download File Name"] --> Download
    Download --> Http["HTTP File Response"]
    Download --> Log["Safe Diagnostic Output"]
    Content["Binary Content"] --> Download
    Download -.->|"content excluded from toString"| Log
```

## InstallerHosts

`InstallerHosts` is a package-private Lombok utility class. Its `isHostName` method returns `true` only when:

- The input is not `null`.
- The entire input matches one or more labels separated by dots.
- Each label contains only ASCII letters, digits, or hyphens.
- The input contains no whitespace, URL scheme, port, path, or other punctuation.

The regular expression is:

```text
[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*
```

This is a syntactic check, not a DNS lookup. A matching value is structurally acceptable to this helper, but the helper does not prove that the host exists, resolves, is reachable, or is safe for a particular deployment environment.

Examples of values accepted by the pattern include `installer.example.com` and `localhost`. Values such as `null`, an empty string, `https://example.com`, `example.com:443`, and `example.com/path` are rejected.

## InstallerLinkCode

`InstallerLinkCode` is the module's deterministic code-derivation boundary. Its `of` method prepends the fixed seed label `openframe-installer-link-code:` to the supplied token and passes the combined value to `SecretKeyGenerator.derive`.

Conceptually, the operation is:

```text
installerCode = SecretKeyGenerator.derive("openframe-installer-link-code:" + token)
```

The seed label namespaces installer codes separately from other secret-derived values. This reduces the risk that the same token produces the same derived value when used by an unrelated feature with a different seed namespace.

The method does not generate a random token, persist a code, validate a token, or construct a URL. Callers remain responsible for token generation, storage, expiration, revocation, and response construction.

## NewInstallerLink

`NewInstallerLink` is an immutable public value object describing a newly created installer link. It contains:

- `organizationId`: the organization that owns the link.
- `userId`: the user associated with its creation or ownership context.
- `mspName`: the MSP name used when constructing or presenting the link.
- `token`: the secret token used as input to link-code derivation or subsequent installer-link processing.

The class uses Lombok `@Getter`, `@Builder`, and `@AllArgsConstructor`. There are no setters or no-argument constructor, so instances are created with all fields supplied and then exposed through read-only accessors.

The `token` field is annotated with `@ToString.Exclude`. This is a security boundary: calling `toString` on a `NewInstallerLink` instance must not disclose the token in logs, exception messages, or debugging output.

## Data And Security Boundaries

```mermaid
flowchart TD
    Request["Installer Link Request"] --> Metadata["Organization and User Metadata"]
    Request --> Token["Link Token"]
    Metadata --> NewLink["NewInstallerLink"]
    Token --> NewLink
    Token --> Derive["InstallerLinkCode.of"]
    Derive --> Code["Derived Installer Code"]
    NewLink --> Storage["Application Storage"]
    Code --> Storage
    Storage --> DownloadData["InstallerDownload Metadata"]
    Binary["Installer Binary"] --> DownloadData
    DownloadData --> Delivery["File Delivery"]
    NewLink -.->|"token excluded from toString"| Diagnostics["Diagnostics"]
    DownloadData -.->|"content excluded from toString"| Diagnostics
```

The sensitive values are handled explicitly:

- `NewInstallerLink.token` is excluded from generated string output.
- `InstallerDownload.content` is excluded from generated string output.
- Derived codes should be treated as link credentials by callers even though this module does not define persistence or expiration behavior.
- Host validation should be performed before a host is used to construct an installer URL, but it should not be treated as a substitute for authorization or network policy validation.

## Integration Guidance

### Creating A Link

A service integrating this module should generate or obtain a token, construct a `NewInstallerLink`, derive the installer code with `InstallerLinkCode.of`, and persist only the metadata required by the surrounding installer workflow. The service should define the token lifecycle, including expiration and revocation.

### Validating A Host

Use the package-private host helper from code in the same package when a workflow needs the module's hostname syntax check. Because `InstallerHosts` is not public, external packages should use a higher-level public service or controller contract rather than depending on this implementation detail.

### Delivering A File

Construct an `InstallerDownload` only at the boundary where installer bytes are ready for delivery. Keep the `content` field out of logs and avoid retaining large byte arrays longer than the response lifecycle requires.

### Logging And Troubleshooting

The generated `toString` methods intentionally omit the token and binary content. Troubleshooting should therefore use non-sensitive identifiers such as organization ID, user ID, install-code ID, file name, and request correlation identifiers. Do not compensate by manually logging the excluded values.

## Failure And Validation Considerations

The module itself performs limited validation:

- `InstallerHosts.isHostName` rejects `null` and values outside its regular expression.
- `InstallerLinkCode.of` delegates input handling to `SecretKeyGenerator.derive`; token presence, length, and lifecycle are caller concerns.
- `InstallerDownload` and `NewInstallerLink` are data containers and do not enforce field-level validation.

Consequently, the surrounding API layer should validate request fields, enforce authorization, apply tenant boundaries, handle missing installer files, and translate invalid input into the appropriate API errors.

## Published Artifact And Dependencies

The Api Service Installer module is part of the published Maven artifact `com.openframe.oss:openframe-api-service-core` at version `7.3.41`. Its link-code implementation consumes `SecretKeyGenerator` from the sibling `openframe-core` artifact in the same library ecosystem.

The module's source files are available in the repository:

- [`InstallerDownload.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/installer/InstallerDownload.java)
- [`InstallerHosts.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/installer/InstallerHosts.java)
- [`InstallerLinkCode.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/installer/InstallerLinkCode.java)
- [`NewInstallerLink.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/installer/NewInstallerLink.java)

## Design Summary

The Api Service Installer module is a focused composition layer rather than a complete installer service. It keeps installer metadata strongly typed, keeps sensitive fields out of generated diagnostics, applies a narrow hostname syntax check, and namespaces deterministic link-code derivation through `SecretKeyGenerator`. Persistence, HTTP behavior, authorization, file retrieval, revocation, and lifecycle policy remain responsibilities of the surrounding API service.