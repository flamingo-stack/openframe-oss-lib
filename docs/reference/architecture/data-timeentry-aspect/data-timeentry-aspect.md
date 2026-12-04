# Data Timeentry Aspect

The Data Timeentry Aspect module keeps denormalized ticket titles on time-entry records synchronized when a ticket is updated through the ticket repository. It is a Spring Boot auto-configuration that installs a repository interception aspect and a cascade service. The module is intentionally limited to title propagation: it does not expose endpoints, publish messages, or change ticket persistence semantics.

The module is enabled by default and can be disabled with the `openframe.timeentry.cascade.enabled` property.

## Purpose And Scope

Time entries retain a `ticketId` and a copied ticket title. When a ticket title changes, existing time entries can otherwise retain stale display data. The module addresses that consistency gap by:

- Intercepting `TicketRepository.save` and `TicketRepository.saveAll`.
- Reading the persisted title before the write for existing tickets.
- Allowing the repository write to complete normally.
- Detecting title changes after the write.
- Finding time entries by ticket ID and updating only entries whose copied title differs.
- Skipping the local cascade when ticket aggregate publishing is enabled, because the published-ticket stream projection owns that propagation path.

The module does not cascade new ticket titles when a ticket is first inserted because there is no prior title to compare. It also does not update time entries for changes to fields other than the ticket title.

## Module Architecture

The module has three runtime roles:

- `TimeEntryCascadeAutoConfiguration` conditionally registers the module's beans.
- `TimeEntryCascadeAspect` wraps ticket repository writes and decides whether a title cascade is required.
- `TimeEntryCascadeService` performs the time-entry lookup and bulk update.

The aspect depends on repository abstractions rather than concrete MongoDB implementations. The repositories are tenant-aware, so the cascade participates in the repository layer's tenant isolation behavior.

```mermaid
flowchart LR
    App["Application service"] --> TicketRepo["TicketRepository"]
    TicketRepo --> Aspect["TimeEntryCascadeAspect"]
    Aspect --> TicketRepo
    Aspect --> PublishedTopics["PublishedAggregateTopics"]
    Aspect --> CascadeService["TimeEntryCascadeService"]
    CascadeService --> TimeEntryRepo["TimeEntryRepository"]
    TimeEntryRepo --> TimeEntries["Time-entry records"]
    TicketRepo --> Tickets["Ticket records"]
    AutoConfig["TimeEntryCascadeAutoConfiguration"] --> Aspect
    AutoConfig --> CascadeService
```

## Auto-Configuration And Activation

`TimeEntryCascadeAutoConfiguration` is annotated with `@AutoConfiguration`, allowing Spring Boot to discover it as part of the library's auto-configuration set. It is guarded by:

```java
@ConditionalOnProperty(
    name = "openframe.timeentry.cascade.enabled",
    havingValue = "true",
    matchIfMissing = true
)
```

Consequences:

- The feature is active when the property is absent.
- The feature is active when the property is explicitly `true`.
- The feature is inactive for any other configured value.
- When inactive, neither the cascade service nor the aspect is registered by this configuration.

The configuration creates the following beans:

| Bean | Constructor dependencies | Responsibility |
| --- | --- | --- |
| `TimeEntryCascadeService` | `TimeEntryRepository` | Finds and updates time entries for a ticket title change. |
| `TimeEntryCascadeAspect` | `TimeEntryCascadeService`, `TicketRepository`, `PublishedAggregateTopics` | Intercepts ticket saves and coordinates title comparison and cascading. |

## Write Interception Flow

The aspect defines two `@Around` pointcuts:

- `TicketRepository.save(..)` with a `Ticket` argument.
- `TicketRepository.saveAll(..)` with an `Iterable<Ticket>` argument.

For a single-ticket save, the aspect reads the existing ticket title when the incoming ticket has an ID, proceeds with the original repository operation, and compares the saved title with the captured title. For a bulk save, it captures existing titles by ID before proceeding and evaluates each saved ticket afterward.

```mermaid
sequenceDiagram
    participant Caller as Application caller
    participant Aspect as TimeEntryCascadeAspect
    participant Tickets as TicketRepository
    participant Service as TimeEntryCascadeService
    participant Entries as TimeEntryRepository

    Caller->>Aspect: save(ticket)
    Aspect->>Aspect: Check published aggregate mode
    Aspect->>Tickets: Read existing ticket title
    Tickets-->>Aspect: Previous title or no value
    Aspect->>Tickets: Proceed with save
    Tickets-->>Aspect: Saved ticket
    Aspect->>Aspect: Compare previous and saved titles
    Aspect->>Service: Cascade changed title
    Service->>Entries: Find entries by ticket ID
    Entries-->>Service: Matching time entries
    Service->>Entries: Save changed entries
    Entries-->>Service: Bulk write complete
    Service-->>Aspect: Return
    Aspect-->>Caller: Saved ticket
```

## Title Cascade Algorithm

`TimeEntryCascadeService.updateTimeEntriesForTicketTitleChange` applies the following steps:

1. Query `TimeEntryRepository.findByTicketId(ticketId)`.
2. Return immediately when no matching time entries exist, logging at debug level.
3. Filter out entries whose `ticketTitle` already equals the new title.
4. Set the new title only on entries that differ.
5. Persist the changed entries with `TimeEntryRepository.saveAll`.
6. Log the number of updated entries at info level.

This makes repeated title propagation idempotent with respect to the copied title: entries already containing the new value are not written again.

```mermaid
flowchart TD
    Start["Ticket save completed"] --> Previous["Previous title exists?"]
    Previous -->|"No"| Return["Return saved ticket"]
    Previous -->|"Yes"| Changed["Title changed?"]
    Changed -->|"No"| Return
    Changed -->|"Yes"| Find["Find time entries by ticket ID"]
    Find --> Matches["Entries found?"]
    Matches -->|"No"| Return
    Matches -->|"Yes"| Filter["Keep entries with a different copied title"]
    Filter --> Updates["Changed entries remain?"]
    Updates -->|"No"| Return
    Updates -->|"Yes"| Save["Update titles and save all"]
    Save --> Return
```

## Published Aggregate Guard

Before capturing titles or invoking the wrapped repository method, the aspect checks `PublishedAggregateTopics.isPublishing(TicketAggregateSpec.TYPE)`.

When the ticket aggregate is being published, the aspect immediately calls the original repository operation and does not perform a local cascade. The source comment identifies the reason: published tickets reach time entries through the stream's projection instead. This avoids applying two propagation mechanisms to the same write.

`PublishedAggregateTopics` derives its set of active aggregate types from event-publishing configuration. A type is considered active only when event publishing is globally enabled and that topic is individually enabled. If publishing is disabled, the set is empty and the local time-entry cascade remains eligible.

```mermaid
flowchart TD
    SaveRequest["Ticket repository write"] --> Publishing["Ticket aggregate publishing enabled?"]
    Publishing -->|"Yes"| PublishedPath["Proceed only, stream projection handles propagation"]
    Publishing -->|"No"| LocalPath["Capture title, save, compare, cascade locally"]
```

## Repository Contracts And Tenant Boundaries

The module consumes two repository interfaces:

- `TicketRepository` extends Spring Data's `MongoRepository` and is marked `@TenantAwareRepository`. The aspect uses it to read existing titles by ID before a write.
- `TimeEntryRepository` extends `MongoRepository` and `CustomTimeEntryRepository`, and is also marked `@TenantAwareRepository`. The cascade uses `findByTicketId` and `saveAll`.

The module does not construct MongoDB queries directly. Query execution, persistence, and tenant scoping remain responsibilities of the repository and data-access infrastructure. The relevant time-entry query is derived from the method name `findByTicketId`, while the bulk persistence operation is inherited from Spring Data's repository contract.

## Single And Bulk Saves

### Single Ticket Save

For `save(ticket)`:

- A ticket without an ID has no prior persisted title and is returned after the normal save.
- An existing ticket ID triggers a title lookup through `TicketRepository.findById`.
- The cascade runs only when the old title is non-null and differs from the saved title.
- Any exception raised by the cascade is caught and logged; the saved ticket is still returned.

### Bulk Ticket Save

For `saveAll(tickets)`:

- Existing titles are collected for tickets that have IDs.
- Tickets without IDs are absent from the comparison map.
- The original bulk save is allowed to return its iterable result.
- Each saved ticket is compared with its captured title independently.
- A changed title triggers one cascade for that ticket.

The bulk path preserves the repository's returned iterable and does not replace or reorder it.

## Failure And Consistency Behavior

The repository write is the primary operation. In the single-save path, failures from the cascade service are caught by `cascadeTicketTitleChange`, logged at error level, and not rethrown. Therefore, a ticket write can succeed even if its denormalized time-entry titles cannot be updated immediately.

The service itself does not catch failures from `findByTicketId` or `saveAll`; those failures are handled by the surrounding aspect for intercepted ticket saves. This creates a best-effort secondary update model rather than a transaction that rolls back the ticket write.

Operational implications:

- Monitor error logs containing `Failed to cascade ticket title change`.
- A failed cascade may leave stale copied titles until a later repair or projection process updates them.
- If aggregate publishing is enabled, troubleshooting should follow the stream projection path rather than expecting the local aspect to update entries.
- The comparison prevents unnecessary writes but does not provide a cross-document transaction between the ticket and time entries.

## Configuration Guidance

Use the following property to control the local mechanism:

```yaml
openframe:
  timeentry:
    cascade:
      enabled: true
```

Set the property to `false` when another trusted propagation mechanism is responsible for ticket-title synchronization. In particular, do not enable competing local and published-aggregate paths without understanding the event-publishing configuration and projection behavior.

## Extension And Maintenance Notes

When changing this module:

- Preserve the distinction between local repository cascading and published aggregate projection.
- Keep title comparison based on the persisted pre-write value, not only on the incoming object.
- Preserve tenant-aware repository usage; do not bypass the repository interfaces with an unscoped data-access client.
- Keep bulk saves independent per ticket so one changed title does not affect another ticket's entries.
- Consider the best-effort failure behavior before introducing exceptions that could alter the success semantics of ticket writes.
- If repository method signatures or package names change, update the aspect pointcuts and auto-configuration dependencies together.

## Source Components

The primary implementation is available in the repository:

- [`TimeEntryCascadeAutoConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-timeentry-aspect/src/main/java/com/openframe/data/timeentry/aspect/TimeEntryCascadeAutoConfiguration.java)

The module is published as the Maven artifact `com.openframe.oss:openframe-data-timeentry-aspect` at version `7.3.41` in the indexed repository ecosystem. It is consumed by OpenFrame OSS Tenant as part of the OpenFrame service library set.
