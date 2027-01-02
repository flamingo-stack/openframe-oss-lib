# Aggregation Projections

## Purpose

The Aggregation Projections sub-module contains the simple result objects returned by Repository Rmm Osupdate's MongoDB grouping and counting queries. These classes are Lombok-backed data carriers. They are not query builders and do not contain persistence behavior.

## Update Option Projections

`OsUpdateOptionCount` represents a count grouped by one update option, such as classification or severity. Its `value` is nullable: a null value represents updates without that option. `updateCount` contains the number of matching update documents.

## Device Status and Organization Projections

`OsUpdateOnDeviceStatusCount` contains an update identifier, an `OsUpdateOnDeviceStatus`, and a device count. It is suitable for status distribution results where the identifier distinguishes the update group.

`OsUpdateOrganizationDeviceCount` groups devices by organization identifier. A null organization identifier represents a device row without an organization.

## Identifier and Product-Name Projections

`OsUpdateIdentifiersOfMachine` groups identifiers by machine ID and includes the reported platform. `OsUpdateIdentifiersOfPlatform` groups identifiers by `OsPlatform`. In both classes, the field marked with `@Id` is the aggregation key rather than an independently persisted identifier.

`OsUpdateProductNamesOfIdentifier` groups distinct operating-system product names by update identifier. The repository excludes null and empty product names before grouping, so the list contains only reported names.

## OS Version Projections

`OsVersionDeviceCounts` is the top-level result for the device-state version aggregation. Its `osVersion` field is the group key, while the two lists contain build and product-name breakdowns.

`OsVersionBuildCount` counts devices for an OS build. A build can occur once for each product-name combination, so consumers that need a total by build must add the relevant rows.

`OsVersionProductNameCount` counts devices for an OS product name. A product name can occur once for each build on which it appears, so consumers that need a total by product name must add the relevant rows. A null product name represents devices that reported no product name.

## Projection Relationships

```mermaid
flowchart TD
    UpdateAggregation["OS Update Aggregation"] --> OptionCount["OsUpdateOptionCount"]
    DeviceAggregation["Update on Device Aggregation"] --> StatusCount["OsUpdateOnDeviceStatusCount"]
    DeviceAggregation --> OrganizationCount["OsUpdateOrganizationDeviceCount"]
    DeviceAggregation --> ProductNames["OsUpdateProductNamesOfIdentifier"]
    StateAggregation["Device OS State Aggregation"] --> VersionCounts["OsVersionDeviceCounts"]
    VersionCounts --> BuildCount["OsVersionBuildCount"]
    VersionCounts --> ProductCount["OsVersionProductNameCount"]
    IdentifierAggregation["Identifier Aggregation"] --> MachineIdentifiers["OsUpdateIdentifiersOfMachine"]
    IdentifierAggregation --> PlatformIdentifiers["OsUpdateIdentifiersOfPlatform"]
```

## Consumer Guidance

Projection keys should be interpreted according to their comments and not assumed to be globally unique outside the query's tenant and filter scope. Null keys are meaningful in several projections and should not automatically be discarded. In particular, null option, organization, and product-name values represent missing source data and may be needed for complete reporting.

When changing a projection field, update the corresponding MongoDB aggregation alias and verify the mapped result type. Aggregation aliases such as `deviceCount`, `updateCount`, `osVersionBuildCounts`, and `osVersionProductNameCounts` are part of the mapping contract.

## Source Files

- [OsUpdateIdentifiersOfMachine.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsUpdateIdentifiersOfMachine.java)
- [OsUpdateIdentifiersOfPlatform.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsUpdateIdentifiersOfPlatform.java)
- [OsUpdateOnDeviceStatusCount.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsUpdateOnDeviceStatusCount.java)
- [OsUpdateOptionCount.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsUpdateOptionCount.java)
- [OsUpdateOrganizationDeviceCount.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsUpdateOrganizationDeviceCount.java)
- [OsUpdateProductNamesOfIdentifier.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsUpdateProductNamesOfIdentifier.java)
- [OsVersionBuildCount.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsVersionBuildCount.java)
- [OsVersionDeviceCounts.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsVersionDeviceCounts.java)
- [OsVersionProductNameCount.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/OsVersionProductNameCount.java)
