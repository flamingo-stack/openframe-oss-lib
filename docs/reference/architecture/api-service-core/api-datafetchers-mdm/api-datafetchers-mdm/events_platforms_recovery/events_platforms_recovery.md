# Events, Platforms, and Recovery

This sub-module covers MDM observability and discovery operations: device-event history, supported platform status, and recovery-key reveal. It contains `MdmDeviceEventDataFetcher`, `MdmPlatformDataFetcher`, and `RecoveryKeyDataFetcher`.

## MDM Device Events

`MdmDeviceEventDataFetcher` exposes the `mdmDeviceEvents` query. It requires `DEVICES_VIEW`, accepts a machine ID and cursor inputs (`first` and `after`), and uses `GraphQLMdmDeviceEventMapper` to translate API pagination into `CursorPaginationCriteria`.

The fetcher delegates retrieval to `MdmDeviceEventService.events`, then maps the `GenericQueryResult<MdmDeviceEvent>` back into a `GenericConnection<GenericEdge<MdmDeviceEvent>>`. Pagination conversion is therefore kept at the GraphQL boundary while the service works with an API-independent criteria type.

## Platform Discovery

`MdmPlatformDataFetcher` exposes `mdmPlatforms`, protected by `DEVICES_VIEW`. It delegates to `MdmPlatformService.platforms` and returns a list of `MdmPlatformStatus` values. The fetcher does not infer platform support from the request; the service is the source of platform status.

## Recovery-Key Reveal

`RecoveryKeyDataFetcher` exposes the `revealRecoveryKey` mutation. It requires `DEVICES_MANAGE`, extracts a human actor as `viewedBy`, and delegates to `RecoveryKeyService.revealRecoveryKey`.

The actor name `viewedBy` reflects that revealing a recovery key is a tracked viewing action rather than a device mutation. The returned `RecoveryKey` is therefore produced by a service that can apply the required access checks and audit behavior.

```mermaid
flowchart LR
    Query["MDM Query or Mutation"] --> Permission["DEVICES_VIEW or DEVICES_MANAGE"]
    Permission --> Events["MdmDeviceEventService"]
    Permission --> Platforms["MdmPlatformService"]
    Permission --> Recovery["RecoveryKeyService"]
    Events --> Connection["Cursor Connection"]
    Platforms --> Status["Platform Status List"]
    Recovery --> Key["Recovery Key"]
```

## Pagination Contract

The event query accepts the standard forward-pagination pair. `first` controls page size and `after` identifies the cursor after which results should be read. The mapper owns conversion in both directions, so callers receive generic GraphQL edges and page information rather than service-specific pagination objects.

## Feature Gating

All three fetchers are conditional on the Windows MDM profiles feature flag. With the flag disabled, their DGS components are not registered and the corresponding GraphQL operations are unavailable from this service instance.
