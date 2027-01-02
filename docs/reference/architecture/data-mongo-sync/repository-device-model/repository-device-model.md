# Repository Device Model

The Repository Device Model module defines the small, read-only projection contracts used by the Mongo-backed device repository layer. It represents the identifiers needed to associate a machine with an organization without exposing or loading a complete device aggregate.

The module contains two Java interfaces:

- `MachineIdView`, which exposes a machine identifier.
- `MachineOrganizationView`, which extends `MachineIdView` and adds the owning organization identifier.

These contracts belong to the `openframe-data-mongo-sync` Maven artifact, published as `com.openframe.oss:openframe-data-mongo-sync:7.3.41`. The interfaces are intentionally persistence-neutral at the API level: they describe the result shape that repository queries can return, while the repository implementation determines how the values are selected from MongoDB.

## Purpose and Scope

Repository Device Model provides the minimum device identity data required by device-oriented persistence operations and downstream services:

1. Identify a machine with `MachineIdView`.
2. Identify both a machine and its customer organization with `MachineOrganizationView`.
3. Reuse the shared machine identifier contract through interface inheritance.
4. Allow repository queries to return narrow projections instead of full machine documents when only identity data is required.

The module does not define device mutation behavior, MongoDB configuration, indexes, aggregation pipelines, tenant isolation, or API DTOs. Those concerns remain in the surrounding repository, configuration, service, and API modules.

## Module Structure

The module is located at `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/model`.

| Component | Responsibility | Source |
| --- | --- | --- |
| `MachineIdView` | Defines the machine identifier projection through `getMachineId()` | [MachineIdView.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/model/MachineIdView.java) |
| `MachineOrganizationView` | Extends the machine projection with `getOrganizationId()` | [MachineOrganizationView.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/model/MachineOrganizationView.java) |

## Architecture Overview

Repository Device Model sits between Mongo-backed repository queries and consumers that need device identity. The repository layer can select only the fields represented by a projection, while callers depend on stable accessor methods rather than a concrete persistence document.

```mermaid
flowchart LR
    Query["Device Repository Query"] --> Projection["Repository Device Model"]
    Projection --> MachineId["MachineIdView"]
    Projection --> MachineOrganization["MachineOrganizationView"]
    MachineId --> MachineIdentity["Machine Identifier Consumer"]
    MachineOrganization --> OrganizationIdentity["Machine and Organization Consumer"]
    Mongo["MongoDB Device Document"] --> Query
```

The module has a simple inheritance relationship:

```mermaid
classDiagram
    class MachineIdView {
        <<interface>>
        +getMachineId() String
    }
    class MachineOrganizationView {
        <<interface>>
        +getOrganizationId() String
    }
    MachineOrganizationView --|> MachineIdView
```

## Core Components

### MachineIdView

`MachineIdView` is the base projection contract for machine identity. It declares one accessor:

```java
public interface MachineIdView {

    String getMachineId();
}
```

The interface establishes a stable, narrow result shape for operations that need only a machine identifier. Because it has no implementation or persistence annotations, it does not prescribe how the value is stored or retrieved. A compatible repository projection or implementation must provide `getMachineId()` and return the machine identifier as a `String`.

### MachineOrganizationView

`MachineOrganizationView` specializes the base identity contract for queries that also need customer ownership information:

```java
/** Identifies a device and the customer it belongs to. */
public interface MachineOrganizationView extends MachineIdView {

    String getOrganizationId();
}
```

By extending `MachineIdView`, it provides both accessors:

- `getMachineId()` inherited from `MachineIdView`.
- `getOrganizationId()` declared by `MachineOrganizationView`.

This design avoids duplicating the machine identifier method and lets a consumer accept the narrower `MachineIdView` contract when organization context is unnecessary.

## Data Flow

A typical read path uses the projections as follows:

```mermaid
flowchart TD
    Start["Device Identity Request"] --> Select["Select Required Device Fields"]
    Select --> ProjectionChoice{{"Organization Context Required?"}}
    ProjectionChoice -->|"No"| IdProjection["MachineIdView"]
    ProjectionChoice -->|"Yes"| OrganizationProjection["MachineOrganizationView"]
    IdProjection --> MachineId["Read machineId"]
    OrganizationProjection --> MachineIdAndOrg["Read machineId and organizationId"]
    MachineId --> Result["Return Narrow Identity Result"]
    MachineIdAndOrg --> Result
```

The contracts support two related read patterns:

- **Machine-only lookup:** Use `MachineIdView` when the caller needs to identify a device but does not need customer ownership.
- **Machine ownership lookup:** Use `MachineOrganizationView` when the caller must carry both device and organization identity through a repository or service operation.

The interfaces themselves do not validate identifiers, perform tenant authorization, or guarantee that either value is non-null. Those behaviors must be enforced by the repository query, service layer, or consuming boundary that uses the projection.

## Contract Details

| Contract | Method | Return type | Meaning |
| --- | --- | --- | --- |
| `MachineIdView` | `getMachineId()` | `String` | Identifier of the device or machine |
| `MachineOrganizationView` | `getOrganizationId()` | `String` | Identifier of the organization that owns the device |
| `MachineOrganizationView` | `getMachineId()` | `String` | Inherited machine identifier |

### Naming and Mapping Expectations

The accessor names are part of the projection contract. Repository query results and projection mapping must expose fields that correspond to `machineId` and `organizationId`, or explicitly map equivalent stored fields to these accessors.

The module does not include annotations that define aliases, field names, nullability, or serialization rules. Consumers should therefore treat these method names as the public Java contract and avoid assuming additional fields are available on either view.

## Relationship to the Data Access Layer

Repository Device Model is a supporting model module within `openframe-data-mongo-sync`:

- The device repository implementation is responsible for constructing or returning values compatible with these views.
- Mongo configuration and conversion components are responsible for database connectivity and mapping behavior, not these interfaces.
- Device services can use the views to pass identity data without depending on a full Mongo document.
- API DTOs and GraphQL or HTTP response models should remain separate from these persistence projection contracts.

The sibling device repository area contains the custom machine repository and organization lookup behavior. Repository Device Model supplies the result contracts that those operations can use; it does not contain the query methods themselves.

## Design Characteristics

### Minimal Surface Area

Each interface exposes only the identity needed by its use case. This reduces coupling between consumers and the full device persistence model.

### Composable Identity

`MachineOrganizationView` composes machine identity through inheritance. Consumers can depend on `MachineIdView` for common behavior and opt into organization ownership only where required.

### Read-Oriented Contract

Both interfaces contain accessors only. They do not expose setters or mutation operations, which makes them appropriate for read projections and lookup results.

### Persistence Boundary

The interfaces are located under the repository package and should be treated as data-access model contracts. They should not be used as a replacement for domain entities or externally exposed API response types.

## Usage Guidance

Use `MachineIdView` when:

- A query needs to return only the machine identifier.
- A service needs to correlate an event or record with a device.
- Loading the full device record would add unnecessary data or cost.

Use `MachineOrganizationView` when:

- A query must identify both the machine and its owning organization.
- A downstream operation needs organization context for routing, filtering, or tenant-aware processing.
- A caller should be able to consume the result as a `MachineIdView` while retaining the richer projection for other operations.

Avoid using these views when:

- The caller needs mutable device state.
- The caller needs fields beyond machine and organization identity.
- The result is an external API contract with different compatibility or serialization requirements.

## Compatibility Considerations

The following changes affect consumers of the published `openframe-data-mongo-sync` artifact:

- Renaming `getMachineId()` or `getOrganizationId()` is a source and projection-mapping breaking change.
- Removing `MachineIdView` or changing the inheritance relationship can break repository and service consumers.
- Changing a return type from `String` is a binary and source compatibility risk.
- Adding methods to an interface can require changes for concrete implementations and projection adapters.
- Adding a new specialized view is generally safer than broadening an existing view with unrelated fields.

Because the artifact is published for use by other OpenFrame modules, changes to these public interfaces should be reviewed as library API changes rather than as private implementation details.

## Testing Considerations

Tests for consumers of Repository Device Model should verify the behavior that depends on the projection, rather than testing the interfaces for logic they do not contain. Useful coverage includes:

- Repository queries return the expected machine identifier through `getMachineId()`.
- Organization-aware queries return matching machine and organization identifiers.
- Consumers correctly handle the selected projection type.
- Empty or missing identity data is handled according to the owning repository or service contract.
- Projection field aliases, if used by a query, map to the exact accessor names expected by the interfaces.

## Summary

Repository Device Model provides two focused Java projection contracts for device identity in the Mongo synchronous data layer. `MachineIdView` supplies machine identity, while `MachineOrganizationView` adds organization ownership without duplicating the base contract. Their intentionally small, read-only surface allows repository queries and services to exchange device identity efficiently while keeping persistence documents, domain behavior, and external API models separate.
