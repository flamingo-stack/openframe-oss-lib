# Api Dto Installer

The Api Dto Installer module defines the request and response objects used by the installer-link and installer-file flows in the OpenFrame API service. It is a small Java DTO boundary in the `com.openframe.api.dto.installer` package and is published as part of the `openframe-api-service-core` library.

The module contains six Lombok-backed data classes:

- Two validated request DTOs for creating installer links and revoking installer files.
- Four response DTOs for active-file counts, installer-link metadata, generated links, and revocation results.

The classes are intentionally behavior-light. They carry validated input into the service layer and serialize service results back to API callers.

## Scope and Responsibilities

Api Dto Installer is responsible for:

1. Representing the organization and optional recipient email used to create an installer link.
2. Representing the organization whose installer files should be revoked.
3. Returning generated installer-link data, including whether the link was emailed.
4. Returning installer-link context such as the MSP name.
5. Returning aggregate counts for active and revoked installer files.
6. Providing JavaBean-style accessors, constructors, builders, `equals`, `hashCode`, and `toString` through Lombok.

It does not create links, send email, download files, revoke files, or perform persistence. Those responsibilities belong to the surrounding API controllers and installer services.

## Package and Placement

All six types reside in:

```text
com.openframe.api.dto.installer
```

They are located under the API service core module:

```text
openframe-api-service-core/src/main/java/com/openframe/api/dto/installer
```

The surrounding module tree identifies these adjacent integration points:

- `api-controllers` contains `InstallerLinkController`, `InstallerDownloadController`, and `InstallerFileResponses`.
- `api-service-installer` contains `InstallerDownload`, `InstallerHosts`, `InstallerLinkCode`, and `NewInstallerLink`.
- `api-config` supplies the API application, validation, security, and scalar configuration around the service.

These adjacent components are not duplicated here because the Api Dto Installer module only defines their transport objects.

## Architecture Overview

The DTOs form the boundary between API transport handling and installer-domain services. Requests enter through controllers, are validated by Jakarta Bean Validation, and are passed to installer services. Service results are mapped into response DTOs before being returned to the client.

```mermaid
flowchart LR
    Client["API Client"] --> Controllers["Installer API Controllers"]
    Controllers --> Requests["Api Dto Installer Requests"]
    Requests --> Validation["Jakarta Bean Validation"]
    Validation --> Services["Installer Services"]
    Services --> Responses["Api Dto Installer Responses"]
    Responses --> Controllers
    Controllers --> Client
```

The module is therefore a contract layer rather than an orchestration layer. Its fields define the data exchanged at the API boundary, while the controller and service modules determine when each DTO is used.

## Component Inventory

| Type | Direction | Purpose |
| --- | --- | --- |
| `CreateInstallerLinkRequest` | Request | Identifies an organization and optionally an email recipient for a new installer link. |
| `RevokeInstallerFilesRequest` | Request | Identifies the organization whose installer files are to be revoked. |
| `ActiveInstallerFilesResponse` | Response | Reports the number of active installer files. |
| `InstallerLinkInfoResponse` | Response | Reports installer-link context, currently the MSP name. |
| `InstallerLinkResponse` | Response | Returns the generated link and whether it was emailed. |
| `RevokedInstallerFilesResponse` | Response | Reports how many installer files were revoked. |

## Request DTOs

### Create Installer Link Request

`CreateInstallerLinkRequest` contains the inputs needed to request an installer link.

| Field | Type | Constraints | Meaning |
| --- | --- | --- | --- |
| `organizationId` | `String` | `@NotBlank` | Required organization identifier. Blank or whitespace-only values are invalid. |
| `email` | `String` | `@Email`, `@Size(max = 254)` | Optional recipient email address. When supplied, it must have a valid email shape and contain no more than 254 characters. |

The class has no class-level validation and does not normalize the organization identifier or email. Validation consumers should invoke Jakarta Bean Validation before the request reaches installer business logic.

### Revoke Installer Files Request

`RevokeInstallerFilesRequest` contains the organization scope for a revocation operation.

| Field | Type | Constraints | Meaning |
| --- | --- | --- | --- |
| `organizationId` | `String` | `@NotBlank` | Required organization identifier whose installer files are targeted. |

The DTO does not carry a file identifier or a revocation reason. The service layer is expected to determine the applicable installer files from the organization identifier.

## Response DTOs

### Active Installer Files Response

`ActiveInstallerFilesResponse` contains one aggregate value:

| Field | Type | Meaning |
| --- | --- | --- |
| `count` | `long` | Number of active installer files. |

The primitive `long` means the value is always present in the Java object and defaults to `0` when constructed without an explicit value.

### Installer Link Info Response

`InstallerLinkInfoResponse` exposes installer-link context:

| Field | Type | Meaning |
| --- | --- | --- |
| `mspName` | `String` | MSP name associated with the installer-link context. |

No validation annotation or formatting rule is defined on this response field.

### Installer Link Response

`InstallerLinkResponse` represents the result of creating or resolving an installer link:

| Field | Type | Meaning |
| --- | --- | --- |
| `link` | `String` | Generated or resolved installer-link value. |
| `emailed` | `boolean` | Indicates whether the link was emailed as part of the operation. |

The `emailed` field is a primitive boolean and therefore defaults to `false` when no value is supplied.

### Revoked Installer Files Response

`RevokedInstallerFilesResponse` reports the result of a revocation operation:

| Field | Type | Meaning |
| --- | --- | --- |
| `revoked` | `long` | Number of installer files revoked. |

As with `count`, the primitive `long` defaults to `0` for a no-argument instance.

## Request and Response Flow

The two request types describe commands, while the four response types describe results or related metadata. A typical create-link flow is represented below.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Controller as "Installer Link Controller"
    participant Request as "Create Installer Link Request"
    participant Service as "Installer Service"
    participant Response as "Installer Link Response"

    Client->>Controller: Submit organization and optional email
    Controller->>Request: Bind request fields
    Controller->>Request: Validate organizationId and email
    Controller->>Service: Create installer link
    Service-->>Controller: Link and delivery result
    Controller->>Response: Map service result
    Response-->>Client: Return link and emailed status
```

A revocation flow follows the same boundary pattern but returns an aggregate count.

```mermaid
flowchart TD
    Start["Revoke request"] --> Bind["Bind Revoke Installer Files Request"]
    Bind --> Validate["Validate organizationId"]
    Validate --> Service["Invoke installer revocation service"]
    Service --> Count["Calculate revoked count"]
    Count --> Result["Create Revoked Installer Files Response"]
    Result --> EndNode["Return API response"]
```

## Lombok and Object Semantics

Every class uses the same Lombok annotations:

- `@Data` generates getters, setters, `equals`, `hashCode`, and `toString`.
- `@Builder` provides fluent builder construction.
- `@NoArgsConstructor` provides a no-argument constructor.
- `@AllArgsConstructor` provides a constructor containing all declared fields.

Consequently, the DTOs support both framework-oriented JavaBean binding and explicit construction in application code. The module does not define custom constructors, methods, field aliases, or conversion logic.

## Validation and Serialization Considerations

Validation is defined only on request DTOs:

- `@NotBlank` rejects missing, empty, and whitespace-only organization identifiers.
- `@Email` applies to a supplied email value; the field itself is not marked required.
- `@Size(max = 254)` limits the email string length.

The response DTOs contain no validation annotations. Consumers should still treat nullable `String` response fields deliberately because `link` and `mspName` are reference types and have no default value in a no-argument instance.

The source does not declare Jackson-specific annotations. Serialization and deserialization therefore rely on the API service's configured defaults and the generated JavaBean accessors.

## Relationship to the Installer Services

Api Dto Installer is the transport-facing counterpart to the installer service components in the same API service core artifact:

- `NewInstallerLink` is the conceptual service-side partner for creating a link and producing `InstallerLinkResponse`.
- `InstallerLinkCode` is related to link-code handling and can use the link request or link response boundary depending on the controller operation.
- `InstallerDownload` is related to installer-file delivery and the active-file or link metadata responses.
- `InstallerHosts` supplies host-related installer behavior but is not represented by a DTO in this module.

The exact orchestration, authorization, persistence, email delivery, and download behavior are outside the six DTO definitions documented here.

## Source Files

The following source files are part of the Api Dto Installer module:

- [`ActiveInstallerFilesResponse.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/installer/ActiveInstallerFilesResponse.java)
- [`CreateInstallerLinkRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/installer/CreateInstallerLinkRequest.java)
- [`InstallerLinkInfoResponse.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/installer/InstallerLinkInfoResponse.java)
- [`InstallerLinkResponse.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/installer/InstallerLinkResponse.java)
- [`RevokeInstallerFilesRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/installer/RevokeInstallerFilesRequest.java)
- [`RevokedInstallerFilesResponse.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/installer/RevokedInstallerFilesResponse.java)

## Compatibility Notes

When changing this module:

1. Treat request fields and validation annotations as API contract changes.
2. Preserve response field names unless all API consumers are migrated together.
3. Consider the effect of changing primitive fields such as `count`, `revoked`, or `emailed`, because their defaults are observable.
4. Keep DTOs free of service logic so controllers and installer services remain responsible for orchestration.
5. Coordinate changes with consumers of the `openframe-api-service-core` artifact.

## Summary

Api Dto Installer provides the typed API boundary for installer-link and installer-file operations. Its request DTOs define the minimum validated input, and its response DTOs expose link metadata, delivery status, and operation counts. The module remains deliberately simple: validation annotations describe input rules, Lombok supplies standard object mechanics, and surrounding controllers and installer services perform the actual work.
