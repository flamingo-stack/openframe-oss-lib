# Projection Models

The Projection Models module contains the typed result models used by the RMM operating-system update repositories. Each class represents the shape of one MongoDB aggregation result or one nested portion of an aggregation result. The models are deliberately small: they hold grouping keys, counts, timestamps, and grouped lists without embedding repository or business logic.

The module belongs to the `openframe-data-mongo-sync` data-access area, under the RMM operating-system update repository package:

`com.openframe.data.repository.rmm.osupdate`

These models are consumed by repository implementations and interfaces in the surrounding operating-system update repository area. They allow aggregation pipelines to be mapped into Java objects instead of untyped documents.

## Module Scope

Projection Models covers eight Java data classes:

| Model | Primary purpose | Aggregation shape |
| --- | --- | --- |
| `InstalledOsUpdateDevice` | Identifies a device and the time of its latest successful update installation | One result per machine |
| `OsUpdateDeviceCount` | Counts devices grouped by an update identifier | One result per identifier |
| `OsUpdateIdentifiersOfPlatform` | Groups update identifiers by operating-system platform | One result per platform |
| `OsUpdateOptionCount` | Counts updates grouped by an optional update field | One result per option value, including a null group |
| `OsUpdatePendingDeviceCount` | Counts affected devices and the subset whose latest installation failed | One result per identifier |
| `OsVersionBuildCount` | Counts devices for a build within an operating-system version | One result per build and product-name combination |
| `OsVersionDeviceCounts` | Groups build and product-name counts under an operating-system version | One result per operating-system version |
| `OsVersionProductNameCount` | Counts devices for a product name within an operating-system version | One result per build and product-name combination |

The models do not execute queries, validate aggregation results, or update MongoDB directly. Their responsibility ends at representing the result shape expected by the synchronous MongoDB repository layer.

## Architecture Overview

The models sit between MongoDB aggregation pipelines and higher-level repository consumers. Repository code defines the grouping and projection stages, Spring Data maps the returned fields into these classes, and service or API layers consume the resulting values.

```mermaid
flowchart LR
    SourceData["OS update documents"] --> Pipeline["MongoDB aggregation pipeline"]
    Pipeline --> Mapper["Spring Data result mapping"]
    Mapper --> Projections["Projection Models"]
    Projections --> Repository["OS update repository implementations"]
    Repository --> Services["RMM services and API consumers"]
```

The module is a set of result contracts rather than a standalone runtime service:

```mermaid
flowchart TD
    Aggregation["Aggregation result"] --> Scalar["Scalar projection models"]
    Aggregation --> Nested["Nested grouped projection"]
    Scalar --> Installed["InstalledOsUpdateDevice"]
    Scalar --> DeviceCount["OsUpdateDeviceCount"]
    Scalar --> Platform["OsUpdateIdentifiersOfPlatform"]
    Scalar --> Option["OsUpdateOptionCount"]
    Scalar --> Pending["OsUpdatePendingDeviceCount"]
    Nested --> Version["OsVersionDeviceCounts"]
    Version --> Build["OsVersionBuildCount"]
    Version --> Product["OsVersionProductNameCount"]
```

## Common Model Conventions

All eight classes use the following conventions:

- Lombok `@Data` supplies getters, setters, `equals`, `hashCode`, and `toString`.
- Lombok `@NoArgsConstructor` supplies the no-argument constructor required for mapping and framework use.
- Lombok `@AllArgsConstructor` supplies a constructor covering every field.
- Lombok `@Builder` is present on the count-oriented models where convenient construction is useful: `OsUpdateOptionCount`, `OsUpdatePendingDeviceCount`, `OsVersionBuildCount`, `OsVersionDeviceCounts`, and `OsVersionProductNameCount`.
- Spring Data `@Id` marks the aggregation grouping key in models that represent a grouped result. It identifies the result key for mapping; it does not by itself imply that the projection is a standalone MongoDB collection entity.
- Count fields use primitive `long`, so a missing mapped value defaults to zero in Java.
- Time values use `java.time.Instant`, preserving an absolute point in time for installation events.

## Model Details

### Installed Os Update Device

`InstalledOsUpdateDevice` represents the latest successful installation of an update for a device.

| Field | Type | Meaning |
| --- | --- | --- |
| `machineId` | `String` | The device identifier and aggregation key, marked with `@Id` |
| `installedAt` | `Instant` | The timestamp of the device's latest successful update installation |

This model is useful when a repository needs device-level installation recency rather than a summary count. The `installedAt` value is an absolute timestamp and should be interpreted in UTC semantics as provided by `Instant`.

Source: [`InstalledOsUpdateDevice.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/InstalledOsUpdateDevice.java)

### Os Update Device Count

`OsUpdateDeviceCount` summarizes how many devices are associated with an update identifier.

| Field | Type | Meaning |
| --- | --- | --- |
| `identifier` | `String` | The update identifier used as the aggregation key, marked with `@Id` |
| `deviceCount` | `long` | Number of devices in the group |

The identifier is intentionally modeled as a string because update identifiers may come from external RMM or operating-system metadata rather than from a numeric sequence.

Source: [`OsUpdateDeviceCount.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsUpdateDeviceCount.java)

### Os Update Identifiers of Platform

`OsUpdateIdentifiersOfPlatform` groups update identifiers under an `OsPlatform` value.

| Field | Type | Meaning |
| --- | --- | --- |
| `platform` | `OsPlatform` | The operating-system platform used as the aggregation key, marked with `@Id` |
| `identifiers` | `List<String>` | Update identifiers associated with that platform |

The model depends on `com.openframe.data.document.rmm.osupdate.OsPlatform`. The platform type keeps platform values constrained to the operating-system domain model while the identifiers remain strings to accommodate provider-specific update identifiers.

Source: [`OsUpdateIdentifiersOfPlatform.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsUpdateIdentifiersOfPlatform.java)

### Os Update Option Count

`OsUpdateOptionCount` counts updates by an optional value, such as a filterable update option.

| Field | Type | Meaning |
| --- | --- | --- |
| `value` | `String` | The option value and aggregation key, marked with `@Id` |
| `updateCount` | `long` | Number of updates in the group |

The class explicitly documents that a null `value` represents updates with no value. Consumers must therefore distinguish between an absent option and a literal string value when presenting filters or statistics.

Source: [`OsUpdateOptionCount.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsUpdateOptionCount.java)

### Os Update Pending Device Count

`OsUpdatePendingDeviceCount` represents pending-device statistics for an update identifier.

| Field | Type | Meaning |
| --- | --- | --- |
| `identifier` | `String` | The update identifier used as the aggregation key, marked with `@Id` |
| `deviceCount` | `long` | Number of devices represented by the group |
| `failedDeviceCount` | `long` | Number of those devices whose latest update installation failed |

`failedDeviceCount` is a subset of `deviceCount`, according to the model's contract. Consumers should not interpret it as an independent population or add it to `deviceCount`.

Source: [`OsUpdatePendingDeviceCount.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsUpdatePendingDeviceCount.java)

### Os Version Build Count

`OsVersionBuildCount` is a nested count entry for a build within an operating-system version grouping.

| Field | Type | Meaning |
| --- | --- | --- |
| `osBuild` | `String` | Operating-system build name or number |
| `deviceCount` | `long` | Number of devices represented by the build entry |

The source warns that one row exists per build and product name. A build can therefore occur multiple times when it is associated with multiple product names. Consumers calculating a total for a build must add the relevant rows rather than assuming that each build appears only once.

Source: [`OsVersionBuildCount.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsVersionBuildCount.java)

### Os Version Device Counts

`OsVersionDeviceCounts` is the aggregate container for all count details belonging to an operating-system version.

| Field | Type | Meaning |
| --- | --- | --- |
| `osVersion` | `String` | Operating-system version and aggregation key, marked with `@Id` |
| `osVersionBuildCounts` | `List<OsVersionBuildCount>` | Build-level counts for the version |
| `osVersionProductNameCounts` | `List<OsVersionProductNameCount>` | Product-name-level counts for the version |

This is the only model in the module that directly composes the two version-detail models. It provides a stable outer grouping while preserving the two different dimensions returned by the aggregation.

Source: [`OsVersionDeviceCounts.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsVersionDeviceCounts.java)

### Os Version Product Name Count

`OsVersionProductNameCount` is a nested count entry for a product name within an operating-system version grouping.

| Field | Type | Meaning |
| --- | --- | --- |
| `osProductName` | `String` | Product name associated with the count |
| `deviceCount` | `long` | Number of devices represented by the product-name entry |

The source warns that one row exists per build and product name, so a product name can occur once for every build on which it runs. Consumers calculating a product-name total must add rows for the same product name across builds. A null `osProductName` means that devices reported no product name.

Source: [`OsVersionProductNameCount.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsVersionProductNameCount.java)

## Projection Relationships

The relationships between the models are structural rather than inheritance-based. `OsVersionDeviceCounts` owns lists of the two nested count types; the remaining models are independent result shapes.

```mermaid
classDiagram
    class InstalledOsUpdateDevice {
        +String machineId
        +Instant installedAt
    }
    class OsUpdateDeviceCount {
        +String identifier
        +long deviceCount
    }
    class OsUpdateIdentifiersOfPlatform {
        +OsPlatform platform
        +List~String~ identifiers
    }
    class OsUpdateOptionCount {
        +String value
        +long updateCount
    }
    class OsUpdatePendingDeviceCount {
        +String identifier
        +long deviceCount
        +long failedDeviceCount
    }
    class OsVersionDeviceCounts {
        +String osVersion
        +List~OsVersionBuildCount~ osVersionBuildCounts
        +List~OsVersionProductNameCount~ osVersionProductNameCounts
    }
    class OsVersionBuildCount {
        +String osBuild
        +long deviceCount
    }
    class OsVersionProductNameCount {
        +String osProductName
        +long deviceCount
    }
    OsVersionDeviceCounts "1" *-- "0..*" OsVersionBuildCount
    OsVersionDeviceCounts "1" *-- "0..*" OsVersionProductNameCount
```

## Data Flow and Aggregation Semantics

A typical repository flow is:

1. Select OS-update records from MongoDB.
2. Group records by a device, identifier, platform, option, version, build, or product name.
3. Project grouped values into field names matching one of these classes.
4. Let Spring Data instantiate the no-argument model and populate its fields.
5. Return the typed projection to a repository caller.
6. Let the caller combine nested rows where the aggregation deliberately produces one row per build and product-name combination.

```mermaid
sequenceDiagram
    participant Caller as Repository caller
    participant Repo as OS update repository
    participant Mongo as MongoDB aggregation
    participant Mapper as Spring Data mapper
    Caller->>Repo: Request OS update statistics
    Repo->>Mongo: Execute grouping and projection pipeline
    Mongo-->>Mapper: Return grouped documents
    Mapper-->>Repo: Map documents to projection models
    Repo-->>Caller: Return typed results
    Caller->>Caller: Combine repeated build or product rows when required
```

For the version-oriented result, the shape is hierarchical:

```mermaid
flowchart TD
    VersionDoc["osVersion group"] --> VersionProjection["OsVersionDeviceCounts"]
    VersionProjection --> BuildRows["osVersionBuildCounts"]
    VersionProjection --> ProductRows["osVersionProductNameCounts"]
    BuildRows --> BuildEntry["OsVersionBuildCount rows"]
    ProductRows --> ProductEntry["OsVersionProductNameCount rows"]
    BuildEntry --> BuildAggregate["Aggregate by build when needed"]
    ProductEntry --> ProductAggregate["Aggregate by product name when needed"]
```

## Null, Missing, and Repeated Values

Consumers should account for three intentional characteristics of these projections:

- `OsUpdateOptionCount.value` can be null, representing updates without an option value.
- `OsVersionProductNameCount.osProductName` can be null, representing devices that reported no product name.
- Build and product-name rows can repeat across the other dimension. A repeated `osBuild` or `osProductName` is not necessarily duplicate data; it may represent a different build/product-name pairing.

The primitive count fields default to zero when instantiated by Java. That default should not be confused with an aggregation result that explicitly counted zero records. Repository pipelines and consumers should preserve the distinction where it matters to reporting behavior.

## Construction and Mapping Contract

The generated constructors and accessors support both framework mapping and test or application construction. For example, a caller can construct a count projection with its builder:

```java
OsUpdatePendingDeviceCount count = OsUpdatePendingDeviceCount.builder()
        .identifier("update-identifier")
        .deviceCount(12L)
        .failedDeviceCount(3L)
        .build();
```

The mapping contract depends on aggregation aliases matching the Java property names. For example, a pipeline producing `deviceCount`, `failedDeviceCount`, and `identifier` can map naturally to `OsUpdatePendingDeviceCount`. Renaming a field or changing its type is therefore a compatibility change for repository implementations and downstream consumers.

## Maintenance Guidance

When modifying a projection model:

1. Confirm the corresponding MongoDB aggregation still emits the expected field names.
2. Check whether the model is nested inside `OsVersionDeviceCounts` or returned independently.
3. Preserve null semantics for missing option and product-name values.
4. Preserve the documented one-row-per-build-and-product-name behavior unless the aggregation itself changes.
5. Review repository implementations and tests that consume the projection before changing field names or types.
6. Keep the no-argument constructor and mapping-friendly accessors unless the data-mapping strategy is intentionally changed.

These classes are public library types in the OpenFrame OSS Library. Changes can affect applications that consume the `openframe-data-mongo-sync` artifact, so compatibility should be evaluated across repository and service boundaries.

## Summary

Projection Models provides the typed boundary for OS-update aggregation results. Its scalar projections represent device, identifier, platform, option, and pending-update statistics. Its version projections preserve build and product-name detail in nested lists, including the intentional duplication and null-value semantics needed for accurate reporting. The module contains no query execution logic; it makes the result of that logic explicit, mappable, and consumable by the surrounding repository layer.
