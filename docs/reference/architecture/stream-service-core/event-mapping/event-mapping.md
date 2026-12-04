# Event Mapping

The Event Mapping module translates event names emitted by integrated tools into OpenFrame's canonical `UnifiedEventType` values. It also provides human-readable Fleet MDM activity messages and centralizes source-event constants for RMM, MeshCentral, Fleet MDM, Microsoft 365, and Google Workspace.

The module is part of the stream service's event-normalization boundary. Downstream handlers can consume a stable event vocabulary without embedding provider-specific names throughout the stream-processing pipeline.

## Purpose And Scope

Event Mapping addresses three related concerns:

- **Source vocabulary:** `SourceEventTypes` defines provider-specific event identifiers and groups them by integration.
- **Semantic normalization:** `EventTypeMapper` converts a provider and source event into a `UnifiedEventType`.
- **Presentation text:** `FleetActivityTypeMapping` converts Fleet activity identifiers into human-readable descriptions for activity feeds and audit-style views.

The module does not deserialize Kafka payloads, enrich event data, persist events, or dispatch handlers. Those responsibilities remain in the surrounding stream-service components. Event Mapping supplies the shared lookup vocabulary used by those components.

## Architecture Overview

```mermaid
flowchart LR
    SourceEvent["Integrated Tool Event"] --> Provider["IntegratedToolType"]
    SourceEvent --> Identifier["Source Event Identifier"]
    Provider --> Mapper["EventTypeMapper"]
    Identifier --> Mapper
    Mapper --> Unified["UnifiedEventType"]
    Identifier --> FleetText["FleetActivityTypeMapping"]
    FleetText --> Message["Human-readable Activity Message"]
    Mapper --> Consumer["Stream Handlers and Enrichment"]
    Unified --> Consumer
```

The normal event path is a keyed lookup:

```text
provider database name + ':' + source event type -> UnifiedEventType
```

Some MeshCentral agent-log events add a message identifier:

```text
provider database name + ':' + source event type + '#' + message id -> UnifiedEventType
```

## Components

### Event Type Mapper

`EventTypeMapper` is a static mapping facade in `com.openframe.stream.mapping`. It initializes the default mapping table when the class is loaded and exposes two overloads of `mapToUnifiedType`:

- `mapToUnifiedType(IntegratedToolType, String)` performs a provider and event-name lookup.
- `mapToUnifiedType(IntegratedToolType, String, Integer)` first tries a message-specific lookup and falls back to the provider and event-name lookup when the message ID is absent or has no registered mapping.

The mapper derives the provider portion of the key from `IntegratedToolType.getDbName()`. A missing mapping is not exceptional: the method logs at debug level and returns `UnifiedEventType.UNKNOWN`.

The default registry covers the following integrations:

| Integration | Source event families | Normalized event coverage |
| --- | --- | --- |
| OpenFrame RMM | Command runs, scripts, and operating-system updates | Execution success and failure, installation, and uninstallation outcomes |
| MeshCentral | Server, user, mesh, node, relay, and user-group events | Authentication, identity, group, device, file, remote-session, and system events |
| Fleet MDM | Activity types for users, devices, policies, scripts, software, profiles, integrations, and configuration | Lifecycle, configuration, automation, query, compliance, MDM, software, and host-action events |
| Microsoft 365 | Entra directory audit categories | User, group, application, role, policy, and directory management |
| Google Workspace | Admin application event types | User, group, security, domain, and delegated-administrator settings |

### Fleet Activity Type Mapping

`FleetActivityTypeMapping` is an immutable-by-convention utility class exposing `ACTIVITY_TYPE_MESSAGES`, a map from Fleet activity identifiers to display text. Its public methods are:

- `getMessage(String)` returns an `Optional<String>`, which is empty for an unknown activity.
- `isSupported(String)` checks whether an activity identifier has a display message.

The map is constructed once by `createActivityTypeMessages()`. The display text is intentionally separate from `EventTypeMapper`: a single human-readable activity can be presented independently of whether the event is later normalized into a canonical event type.

The message catalog includes Fleet categories such as activity automations, packs, policies, saved queries, teams, users, enrollment, disk encryption, profiles, GitOps, scripts, host actions, software, App Store applications, certificate integrations, conditional access, custom variables, and setup experience.

### Source Event Types

`SourceEventTypes` is an interface containing nested namespaces for each provider. It is the single source of truth for event identifiers used by the default mapper registrations.

- `Rmm` contains dotted event names such as `cmd_run.finished` and `os_update.install_failed`.
- `MeshCentral` contains dotted `user`, `mesh`, `node`, `relay`, `ugrp`, and `server` events, plus standalone event names that do not carry an `etype`.
- `Fleet` contains snake-case activity names such as `created_policy`, `ran_script`, and `policy_membership_fail`.
- `Microsoft365` contains Graph directory-audit category values such as `UserManagement` and `DirectoryManagement`.
- `GoogleWorkspace` contains Reports API admin event types such as `USER_SETTINGS` and `DELEGATED_ADMIN_SETTINGS`.

The MeshCentral namespace also defines integer message identifiers for clipboard operations. Those identifiers are used with the message-aware mapper overload to distinguish clipboard reads and writes from the broader `node.agentlog` event.

## Mapping Flow

```mermaid
flowchart TD
    Input["Provider and Source Event"] --> Key["Build Lookup Key"]
    Key --> Specific{{"Message ID Present"}}
    Specific -->|"Yes"| MessageKey["Provider:Event#Message ID"]
    Specific -->|"No"| EventKey["Provider:Event"]
    MessageKey --> Lookup["Read Mapping Registry"]
    EventKey --> Lookup
    Lookup --> Found{{"Mapping Found"}}
    Found -->|"Yes"| Result["Return UnifiedEventType"]
    Found -->|"No"| Fallback["Fallback to Provider:Event"]
    Fallback --> FallbackFound{{"Fallback Found"}}
    FallbackFound -->|"Yes"| Result
    FallbackFound -->|"No"| Unknown["Return UNKNOWN"]
```

For the three-argument overload, a non-null message ID does not automatically guarantee a message-specific result. If the message key is absent, the implementation falls back to the two-argument lookup. This preserves broad event behavior while allowing specific events to override it.

## Provider-Specific Behavior

### OpenFrame RMM

RMM mappings represent outcomes from native command, script, and operating-system update processing:

- `cmd_run.finished` becomes `COMMAND_RUN_FINISHED`.
- `script_run.finished` becomes `SCRIPT_EXECUTED`.
- `script_run.failed` becomes `SCRIPT_FAILED`.
- Operating-system update installation and removal outcomes map to their corresponding installed, failed, or uninstalled canonical events.

### MeshCentral

MeshCentral events are grouped by provider event family. Examples include:

- Server startup and shutdown map to `SYSTEM_START` and `SYSTEM_SHUTDOWN`.
- User login, logout, password changes, account creation, account removal, and account changes map to authentication and user-lifecycle events.
- Mesh lifecycle events map to group creation, update, and deletion.
- Node lifecycle events map to device registration, update, deletion, diagnostics, system-information updates, and out-of-band activation requests.
- Relay log and recording events map to remote-session activity and recording completion.
- User-group events map to group changes, creation, and deletion.
- Standalone scan, timeline, and WebSocket session-count events map to device discovery, system monitoring, and session-count updates.

The broad `node.agentlog` event maps to `FILE_OPERATION`. Two message-specific overrides refine that behavior:

| Source event | Message ID | Canonical event |
| --- | ---: | --- |
| `node.agentlog` | 21 | `REMOTE_CLIPBOARD_COPIED` |
| `node.agentlog` | 22 | `REMOTE_CLIPBOARD_PASTED` |

### Fleet MDM

Fleet activity identifiers are normalized into canonical events across several domains:

- Authentication and user administration map to login, login failure, user lifecycle, and role-change events.
- Enrollment and platform support map to device registration and MDM lifecycle events.
- Packs, policies, saved queries, teams, profiles, and software map to resource lifecycle or application events.
- Scripts and batch operations map to execution, failure, creation, update, cancellation, and batch status events.
- Host actions map to lock, unlock, wipe-requested, wiped, and wipe-failed events.
- Disk encryption activities map to key access, enablement, disablement, and escrow events.
- Integrations and conditional-access configuration map to integration and automation lifecycle events.
- Policy membership pass and fail activities map to `POLICY_APPLIED` and `POLICY_VIOLATION`.

Several distinct Fleet activities intentionally converge on one canonical type. For example, creating, editing, deleting, or applying a policy all map to `POLICY_APPLIED`, while multiple MDM enablement activities map to `MDM_ENABLED`.

### Microsoft 365 And Google Workspace

Microsoft 365 directory-audit categories map to dedicated `M365_*` event types. Google Workspace administrator event categories map to dedicated `GWS_*` event types. These mappings preserve the provider domain in the canonical name while allowing downstream consumers to process both providers through one event-type field.

## Registry And Lookup Semantics

The mapper uses a private `HashMap<String, UnifiedEventType>` populated by static initialization. Registration keys are constructed from the provider database name and source identifier. The message-aware registration appends `#` and the integer message ID.

Important lookup properties are:

1. **Exact provider matching:** The same source string can map differently for different providers because the provider database name is part of the key.
2. **Specific-before-general behavior:** A message-specific mapping can override the general event mapping for the same provider and source event.
3. **Safe unknown behavior:** Unknown provider-event pairs return `UnifiedEventType.UNKNOWN` rather than throwing an exception.
4. **Nullable message IDs:** A null message ID uses the general mapping directly.
5. **Diagnostic logging:** Registration is logged at info level; successful and missing lookups are logged at debug level.

The registry is populated from code rather than external configuration. Adding a mapping therefore requires changing the source constants and the mapper initialization, and adding a Fleet display message requires changing the Fleet message catalog as well.

## Operational Considerations

### Adding A New Source Event

When introducing a provider event, follow this sequence:

1. Add the source identifier to the appropriate nested interface in `SourceEventTypes`.
2. Add a corresponding `registerMapping` call in `EventTypeMapper`.
3. If the provider is Fleet and the event is shown to users, add a display message to `FleetActivityTypeMapping`.
4. If the event has a provider-specific message discriminator, add a message-aware mapping and document the discriminator.
5. Verify that the selected `UnifiedEventType` is appropriate for all downstream consumers, because several source events may intentionally share one canonical value.

### Unknown Events

Unknown events are expected when an integrated tool adds a new activity before the library is updated. Consumers should treat `UNKNOWN` as an unmapped event and retain enough source information for diagnosis. The mapper's debug log includes both the provider name and source event type.

### Naming And Compatibility

Source identifiers are external contract values. Renaming a constant changes the Java reference but should not change the string value emitted by the integrated tool. Changing a string, provider database name, or canonical enum target can alter event classification for all consumers of the published stream-service artifact.

## Source References

The implementation is available in the repository at the following verified paths:

- [EventTypeMapper.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/mapping/EventTypeMapper.java)
- [FleetActivityTypeMapping.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/mapping/FleetActivityTypeMapping.java)
- [SourceEventTypes.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/mapping/SourceEventTypes.java)

## Published Artifact Context

Event Mapping is delivered as part of the `com.openframe.oss:openframe-stream-service-core` Maven artifact. The repository publishes version `7.3.41` according to the repository ecosystem metadata. Because the mapping types are consumed by stream processing and event-handling code, changes to public constants, event identifiers, or normalized classifications should be reviewed as compatibility-sensitive changes.
