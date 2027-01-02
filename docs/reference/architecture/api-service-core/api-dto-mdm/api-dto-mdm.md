# Api Dto Mdm

The Api Dto Mdm module defines the request model used to update Windows disk-encryption-related state for one or more organizations. It currently contains one Java DTO, `UpdateWindowsDiskEncryptionInput`, whose responsibility is to carry a required collection of organization identifiers through the API layer.

The module is intentionally small: it does not perform encryption, persistence, authorization, or orchestration. Those concerns belong to the service and data layers that consume the DTO.

## Module Scope

Api Dto Mdm is part of the API service core's data-transfer-model layer. Its single model is located in the `com.openframe.api.dto.mdm` package:

| Component | Responsibility |
| --- | --- |
| `UpdateWindowsDiskEncryptionInput` | Carries organization identifiers for a Windows disk-encryption update request. |

The source file is `openframe-api-service-core/src/main/java/com/openframe/api/dto/mdm/UpdateWindowsDiskEncryptionInput.java`.

## Architecture Overview

The DTO sits at the boundary between an API operation and the application logic that handles the operation. It provides a typed request shape while leaving request execution to downstream components.

```mermaid
flowchart LR
    Client["API Client"] --> Request["Windows Disk Encryption Request"]
    Request --> Input["UpdateWindowsDiskEncryptionInput"]
    Input --> Handler["API Handler or Service"]
    Handler --> Domain["Disk Encryption Workflow"]
    Domain --> Organizations["Organization-Scoped Operations"]
```

The module has no direct dependency on a database, message broker, device agent, or encryption provider. Its observable role is to define the input contract used by those surrounding layers.

## Component Design

### Update Windows Disk Encryption Input

`UpdateWindowsDiskEncryptionInput` is a mutable Java data class with one field:

| Field | Java Type | Constraints | Meaning |
| --- | --- | --- | --- |
| `organizationIds` | `List<String>` | `@NotNull` | Organization identifiers targeted by the update request. |

The class uses Lombok annotations to provide its standard object-model behavior:

- `@Data` generates accessors and common methods such as `equals`, `hashCode`, and `toString`.
- `@Builder` provides a builder-based construction API.
- `@NoArgsConstructor` provides a no-argument constructor.
- `@AllArgsConstructor` provides a constructor accepting `organizationIds`.

The `@NotNull` constraint applies to the collection reference. It requires the caller to provide a non-null list, but the class itself does not declare constraints on list size or on the contents of individual identifiers.

## Data Contract

The effective request shape is equivalent to the following Java model:

```java
public class UpdateWindowsDiskEncryptionInput {
    @NotNull
    private List<String> organizationIds;
}
```

A conceptual serialized payload contains an `organizationIds` property whose value is a list of strings:

```json
{
  "organizationIds": [
    "organization-id-1",
    "organization-id-2"
  ]
}
```

The DTO does not specify whether identifiers must be unique, whether an empty list is meaningful, or how an identifier is resolved. Those rules, if required, must be enforced by the consuming API or service layer.

## Request Processing Flow

The DTO participates in request processing as a validation boundary rather than as an executor.

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Boundary as API Boundary
    participant Validator as Bean Validation
    participant Service as Application Service
    Client->>Boundary: Submit organization identifiers
    Boundary->>Validator: Validate UpdateWindowsDiskEncryptionInput
    alt organizationIds is null
        Validator-->>Boundary: Reject request
        Boundary-->>Client: Validation error
    else organizationIds is present
        Validator-->>Boundary: Accept DTO
        Boundary->>Service: Pass organization-scoped input
        Service-->>Boundary: Return operation result
        Boundary-->>Client: Return API response
    end
```

The source code establishes the validation annotation, while the surrounding API framework determines when validation is triggered and how validation failures are represented to clients.

## Construction Options

Because the class exposes both constructors and a Lombok-generated builder, callers can construct it in several standard ways.

### Builder Construction

```java
UpdateWindowsDiskEncryptionInput input = UpdateWindowsDiskEncryptionInput.builder()
    .organizationIds(organizationIds)
    .build();
```

### Constructor Construction

```java
UpdateWindowsDiskEncryptionInput input =
    new UpdateWindowsDiskEncryptionInput(organizationIds);
```

### Bean-Style Construction

The no-argument constructor and generated setter support frameworks that instantiate an object first and populate its properties afterward.

```java
UpdateWindowsDiskEncryptionInput input = new UpdateWindowsDiskEncryptionInput();
input.setOrganizationIds(organizationIds);
```

## Validation And Edge Cases

The declared validation contract is narrow and should be interpreted precisely:

1. A `null` `organizationIds` reference violates the `@NotNull` constraint.
2. An empty list is not rejected by this class because no size constraint is declared.
3. A list containing `null`, blank, malformed, or duplicate strings is not rejected by this class because no element-level constraint is declared.
4. Organization existence, caller permissions, tenant scope, and device applicability are outside this DTO's responsibility.
5. The DTO does not define a response model or operation status.

A consuming service should apply any additional business rules needed before executing an update.

## Component Interaction

The interaction boundaries are intentionally simple:

```mermaid
flowchart TD
    Input["UpdateWindowsDiskEncryptionInput"] --> Constraint["NotNull Constraint"]
    Input --> Accessors["Generated Accessors"]
    Input --> Builder["Generated Builder"]
    Constraint --> Boundary["API Validation Boundary"]
    Accessors --> Binding["Request Binding"]
    Builder --> Construction["Programmatic Construction"]
    Boundary --> Consumer["Downstream MDM Consumer"]
    Binding --> Consumer
    Construction --> Consumer
```

`UpdateWindowsDiskEncryptionInput` is therefore a stable handoff object. It can be created by request binding or by application code, validated at the API boundary, and then passed to the component responsible for the actual Windows disk-encryption operation.

## Maintenance Guidance

When changing this module, preserve the distinction between transport concerns and business concerns:

- Add fields only when they are part of the API input contract.
- Use validation annotations for structural input requirements that should be checked at the boundary.
- Keep organization lookup, authorization, device selection, and encryption execution in their respective service layers.
- Consider compatibility for clients when renaming `organizationIds` or changing its type.
- If element validation or non-empty semantics become required, declare those constraints explicitly and document their effect on clients.

## Summary

Api Dto Mdm provides a focused API input model for organization-scoped Windows disk-encryption updates. `UpdateWindowsDiskEncryptionInput` carries a non-null list of organization identifiers and supplies standard Lombok-generated construction and access behavior. It defines the shape and basic nullability of the request, while validation orchestration and update execution remain outside the module.
