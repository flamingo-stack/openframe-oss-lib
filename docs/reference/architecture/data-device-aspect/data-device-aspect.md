# Data Device Aspect

The Data Device Aspect module keeps device projections synchronized with the device and tag data stored by OpenFrame. It observes repository writes for machines, tags, and device tag assignments, assembles a complete `MachinePinotMessage`, and publishes that representation to the tenant Kafka devices topic.

The module is intentionally event-oriented rather than query-oriented. It does not expose an HTTP endpoint or own a database. Instead, it attaches to existing Spring Data repository and writer operations and emits a device snapshot after relevant changes. Downstream consumers can therefore rebuild or update device indexes, including Pinot-backed views, without each write path having to implement its own publication logic.

The module is published as the Maven artifact `com.openframe.oss:openframe-data-device-aspect` at version `7.3.41`.

## Purpose and Scope

Data Device Aspect provides four related capabilities:

- Detect successful machine writes and publish the resulting machine state.
- Detect machine field updates made through `MachineWriter`, using the post-update document returned by the writer.
- Detect device tag-assignment and tag changes and republish affected machines with current tag metadata.
- Handle tag-assignment deletion by reconstructing the machine snapshot without the removed tag.

The module depends on shared device and tag documents, repositories, tenant context, and Kafka infrastructure supplied by other OpenFrame library modules. The aspect and service are enabled by default and can be disabled with `openframe.device.aspect.enabled=false`.

## Architecture Overview

```mermaid
flowchart LR
    MachineRepo["Machine Repository"] --> MachineAspect["Machine Tag Event Aspect"]
    MachineWriter["Machine Writer"] --> MachineAspect
    AssignmentRepo["Tag Assignment Repository"] --> AssignmentAspect["Machine Tag Event Aspect"]
    TagRepo["Tag Repository"] --> TagAspect["Machine Tag Event Aspect"]
    MachineAspect --> EventService["Machine Tag Event Service"]
    AssignmentAspect --> EventService
    TagAspect --> EventService
    EventService --> MachineRepo
    EventService --> AssignmentRepo
    EventService --> TagRepo
    EventService --> Snapshot["Machine Pinot Message"]
    Snapshot --> Kafka["Tenant Kafka Producer"]
    Kafka --> DevicesTopic["Outbound Devices Topic"]
    DevicesTopic --> Pinot["Device Projection Consumers"]
```

`MachineTagEventAspect` is the interception layer. `MachineTagEventServiceImpl` contains the business rules for resolving related entities and creating the outbound snapshot. The Kafka producer supplies tenant-aware publication and retry behavior. The `MachinePinotMessage` model is defined by the data Kafka module and represents the projection payload.

## Components

### Machine Tag Event Aspect

Source: [`MachineTagEventAspect.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-device-aspect/src/main/java/com/openframe/data/aspect/MachineTagEventAspect.java)

`MachineTagEventAspect` is a Spring AOP aspect and component. Its conditional configuration is:

```yaml
openframe:
  device:
    aspect:
      enabled: true
```

The property defaults to enabled when absent. The aspect delegates all domain processing to `MachineTagEventService`; it is responsible for identifying write operations, selecting the appropriate advice type, and protecting the original repository operation from publication errors.

#### Intercepted Machine Operations

- `MachineRepository.save(..)` uses `@AfterReturning` and publishes the saved `Machine`.
- `MachineWriter.update(..)` uses `@AfterReturning`. When the result is an `Optional<MachineWriteResult>`, the aspect publishes `MachineWriteResult.after()`, ensuring the projection receives post-update values. Empty or unrelated results produce no event.
- `MachineRepository.saveAll(..)` uses `@AfterReturning` and publishes each supplied machine.

#### Intercepted Tag-Assignment Operations

- `TagAssignmentRepository.save(..)` publishes the affected device when the assignment entity type is `DEVICE`.
- `TagAssignmentRepository.saveAll(..)` processes only `DEVICE` assignments and de-duplicates entity IDs within the batch.
- `TagAssignmentRepository.deleteByEntityIdAndTagIdAndEntityType(..)` uses `@Around` advice. Before proceeding with the delete, it reconstructs the affected machine without the removed assignment.
- `TagAssignmentRepository.deleteByTagId(..)` uses `@Around` advice to identify all affected devices and publish each pre-delete projection without the deleted tag.

The delete advice runs before `joinPoint.proceed()`. This is important because the repository state may no longer contain enough information to identify the removed assignment after the delete completes.

#### Intercepted Tag Operations

- `TagRepository.save(..)` uses `@Around` advice and publishes affected machines after the repository save succeeds.
- `TagRepository.saveAll(..)` captures existing IDs, proceeds with the batch save, then publishes the returned tag entities whose IDs were present in the captured input.

Tag changes are propagated to every machine currently assigned that tag. This allows a tag key change to update the denormalized tag fields of all affected device projections.

### Machine Tag Event Service Implementation

Source: [`MachineTagEventServiceImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-device-aspect/src/main/java/com/openframe/data/service/impl/MachineTagEventServiceImpl.java)

`MachineTagEventServiceImpl` implements `MachineTagEventService` and owns the event-processing workflow. It depends on:

- `MachineRepository` to resolve a machine by `machineId`.
- `TagAssignmentRepository` to resolve device assignments and affected machines.
- `TagRepository` to resolve tag documents by ID.
- `OssTenantRetryingKafkaProducer` to publish tenant-scoped messages with retry handling.
- `TenantIdProvider` to add the current tenant to every message.

The destination is injected from configuration:

```yaml
openframe:
  oss-tenant:
    kafka:
      topics:
        outbound:
          devices-topic: <configured-topic-name>
```

The actual topic name is deployment-specific and is not hard-coded by the module.

## Event Processing Flows

### Machine Save Flow

```mermaid
sequenceDiagram
    participant Caller
    participant Repository as "Machine Repository"
    participant Aspect as "Machine Tag Event Aspect"
    participant Service as "Machine Tag Event Service"
    participant Tags as "Tag Repositories"
    participant Kafka as "Tenant Kafka Producer"

    Caller->>Repository: Save machine
    Repository-->>Aspect: Return saved machine
    Aspect->>Service: Process machine save
    Service->>Tags: Resolve device assignments and tags
    Tags-->>Service: Return current tag state
    Service->>Service: Build complete machine snapshot
    Service->>Kafka: Publish to devices topic
    Kafka-->>Service: Accept publication
```

A machine save publishes the machine together with its current tag keys, tag values, directory information, organization, status, connectivity, operating-system type, and agent version.

### Tag-Assignment Save Flow

For a single assignment, the service first checks that the assignment targets a device. It then resolves the machine and all current device tags, rather than publishing only the changed assignment. For a batch, non-device assignments are ignored and only one publication is made per affected machine ID.

```mermaid
flowchart TD
    Start["Tag Assignment Write"] --> DeviceCheck{{"Entity Type Is Device?"}}
    DeviceCheck -->|"No"| Ignore["Ignore Assignment"]
    DeviceCheck -->|"Yes"| ResolveMachine["Resolve Machine"]
    ResolveMachine --> Found{{"Machine Found?"}}
    Found -->|"No"| Stop["Log Warning And Stop"]
    Found -->|"Yes"| ResolveTags["Resolve Current Device Tags"]
    ResolveTags --> Build["Build Machine Pinot Message"]
    Build --> Publish["Publish Snapshot"]
```

### Tag Save Flow

A tag save is treated as a potentially broad denormalization change. The service finds every device assignment referencing the tag, resolves each affected machine, fetches that machine's complete tag set, and publishes one snapshot per machine. A tag with no ID does not identify existing assignments and therefore does not result in affected-machine publication.

### Tag-Assignment Delete Flow

Deletion uses a pre-delete reconstruction strategy:

1. Identify the machine or machines affected by the deletion.
2. Load the machine and its current device assignments.
3. Remove the deleted tag ID from the in-memory assignment set.
4. Resolve the remaining tag documents.
5. Build a message from the machine, remaining tags, and remaining assignments.
6. Publish the reconstructed snapshot before the repository delete proceeds.

This prevents the deleted tag from remaining in the downstream projection even though the event is emitted before persistence completes.

## Outbound Message Model

The service creates one `MachinePinotMessage` per affected machine. The message contains the following projection-oriented fields:

| Field | Source or Meaning |
| --- | --- |
| `tenantId` | Current value from `TenantIdProvider` |
| `machineId` | Machine identifier used as the Kafka message key |
| `organizationId` | Machine organization |
| `deviceType` | String form of the machine type |
| `status` | String form of the machine status |
| `connectivity` | Machine telemetry status name |
| `agentVersionKey` | Machine agent version key |
| `osType` | Operating-system type name |
| `tags` | Tag keys associated with the device |
| `tagKeyValues` | Flattened `key:value` values from tag assignments |
| `directorySources` | Directory source enum names |
| `directoryUserLink` | Directory user-link name, or `NONE` when absent |
| `ingestionTime` | Current epoch time in milliseconds |

The tag arrays are deliberately denormalized. `tags` supports key-oriented filtering, while `tagKeyValues` preserves assignment values for indexing and filtering. When a tag has a null key, the key is omitted from `tags`; assignment values are still formatted using the available key value according to the builder logic.

The service preserves a machine without a directory user link by sending `DirectoryUserLink.NONE` rather than null. This allows downstream user facets to count such machines instead of dropping them as missing data.

## Data Resolution and Consistency

The service always resolves the current relationship graph before building a normal machine snapshot:

```mermaid
flowchart LR
    Machine["Machine"] --> Assignments["Device Tag Assignments"]
    Assignments --> TagIds["Tag IDs"]
    TagIds --> Tags["Tag Documents"]
    Machine --> Message["Machine Pinot Message"]
    Assignments --> Message
    Tags --> Message
    Tenant["Tenant ID Provider"] --> Message
```

The implementation uses repository lookups rather than trusting only the entity supplied to the intercepted write. This ensures that a machine event includes related tag data and that an assignment event reflects all current assignments. Delete handlers are the exception: they explicitly remove the soon-to-be-deleted assignment from the in-memory state before constructing the message.

## Failure Handling

The aspect and service use defensive error handling suited to asynchronous projection updates:

- Advice methods catch and log processing failures so a projection problem does not normally abort the original repository operation.
- Tag-save `@Around` advice rethrows exceptions from the repository operation, preserving the repository's failure semantics.
- Machine and tag lookup failures are logged. A missing machine causes the related event to be skipped.
- Batch tag deletion isolates each machine in its own try/catch so one failed machine does not prevent other affected machines from being republished.
- Kafka publication is delegated to `OssTenantRetryingKafkaProducer`, which provides the configured retry behavior.

Because publication is not described as part of the same transaction as the repository write, consumers should treat messages as projection updates and should be prepared for retries or repeated snapshots.

## Module Relationships

The Data Device Aspect module assembles capabilities from these modules named in the module tree:

- **Data Mongo Common** supplies the `Machine`, `Tag`, `TagAssignment`, and tag-entity concepts used to construct and filter the device projection.
- **Data Mongo Repository** supplies machine and tag repository abstractions used by the service and intercepted by the aspect.
- **Data Kafka** supplies `MachinePinotMessage` and the tenant-aware retrying Kafka producer used for outbound publication.
- **Core Foundation** contributes shared application conventions such as tenant-aware infrastructure through the broader OpenFrame library ecosystem.
- **NATS Core** and **JetStream Core** are not directly invoked by the two Data Device Aspect components shown here. They belong to the wider library graph and should not be treated as direct dependencies of this module's publication path.

The module is consumed by OpenFrame services that use the published Maven artifact, including the OpenFrame OSS Tenant repository according to the repository ecosystem metadata.

## Operational Configuration

At minimum, deployments embedding the module should verify:

1. `openframe.device.aspect.enabled` is enabled unless projection publication is intentionally disabled.
2. `openframe.oss-tenant.kafka.topics.outbound.devices-topic` resolves to the device-event topic consumed by the deployment's projection pipeline.
3. Tenant context is available through `TenantIdProvider` when repository writes occur.
4. The machine, tag, and tag-assignment repositories are Spring beans visible to the AOP proxying configuration.
5. Kafka producer retry and serialization settings are configured by the Data Kafka module.

No HTTP route, public controller, or standalone command-line entry point is defined by the module components documented here.

## Source Components

The module's core implementation consists of:

- `MachineTagEventAspect`, which intercepts repository and writer operations.
- `MachineTagEventServiceImpl`, which resolves related data, constructs snapshots, and publishes them.

The module has only these two core implementation components in the supplied module tree, so no additional sub-module documentation is required.
