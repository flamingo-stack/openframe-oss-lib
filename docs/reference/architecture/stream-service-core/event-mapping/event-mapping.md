# Event Mapping

The Event Mapping module provides the normalization boundary between event vocabularies emitted by integrated tools and OpenFrame's unified event model. It is part of the `openframe-stream-service-core` library and centralizes three related concerns:

- Declaring source event names and message identifiers.
- Translating source events into `UnifiedEventType` values.
- Translating Fleet MDM activity identifiers into human-readable audit messages.

This allows downstream stream handlers, enrichment services, audit processing, and persistence code to consume a stable event taxonomy without implementing vendor-specific rules themselves.

## Module Scope

The module contains three Java source files:

| Component | Responsibility |
| --- | --- |
| `SourceEventTypes` | Defines source-side event constants grouped by integration and event family. |
| `EventTypeMapper` | Converts an integration, source event type, and optional message identifier into a `UnifiedEventType`. |
| `FleetActivityTypeMapping` | Converts Fleet MDM activity identifiers into display messages and provides support checks. |

The source files are available in the repository:

- [`EventTypeMapper.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/mapping/EventTypeMapper.java)
- [`FleetActivityTypeMapping.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/mapping/FleetActivityTypeMapping.java)
- [`SourceEventTypes.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/mapping/SourceEventTypes.java)

## Architectural Role

Event Mapping sits between source-specific deserializers or message handlers and the normalized event processing path. A source event enters with an integration identity and vendor payload semantics. The mapper resolves the event to a platform-level type, after which generic processing can enrich, audit, persist, or publish it.

```mermaid
flowchart LR
    SourceEvent["Source Event"] --> Deserializer["Source Deserializer"]
    Deserializer --> Handler["Stream Message Handler"]
    Handler --> Mapper["Event Type Mapper"]
    Mapper --> UnifiedType["Unified Event Type"]
    UnifiedType --> Enrichment["Enrichment and Audit Processing"]
    Enrichment --> Storage["Event Storage or Publication"]
    FleetActivity["Fleet Activity Identifier"] --> FleetMessage["Fleet Activity Message Mapping"]
    FleetMessage --> AuditView["Human-Readable Audit Message"]
```

The module does not consume or publish messages itself. It is a deterministic in-process lookup layer used by the surrounding stream service.

## Processing Flow

`EventTypeMapper` initializes its default mappings when the class is loaded. Each mapping is stored under a string key composed of the integration database name, source event type, and, when applicable, a message identifier.

```mermaid
flowchart TD
    Input["Integration and Source Event"] --> HasMessageId{{"Message ID present?"}}
    HasMessageId -->|"No"| EventKey["Build tool:event key"]
    HasMessageId -->|"Yes"| MessageKey["Build tool:event#message key"]
    EventKey --> Lookup["Lookup Mapping"]
    MessageKey --> Lookup
    Lookup --> Found{{"Mapping found?"}}
    Found -->|"Yes"| Result["Return Unified Event Type"]
    Found -->|"No"| Unknown["Return UNKNOWN"]
```

For a message-specific lookup, the mapper first attempts the more specific `tool:event#messageId` key. If the message identifier is `null`, or the specific lookup does not resolve, the implementation falls back to the broader `tool:event` mapping. This permits a general event classification while still allowing selected event families to distinguish individual message variants.

## Source Event Taxonomy

`SourceEventTypes` is a constants-only interface organized by source system. The grouping makes integration-specific vocabulary discoverable and prevents repeated string literals in handlers and mapping registration code.

### OpenFrame RMM

The `Rmm` group defines command execution, script execution, and operating system update outcomes:

- `cmd_run.finished`
- `script_run.finished`
- `script_run.failed`
- `os_update.installed`
- `os_update.install_failed`
- `os_update.uninstalled`
- `os_update.uninstall_failed`

These events map to command, script, and OS update unified types.

### MeshCentral

The `MeshCentral` group covers a broad event surface, including:

- Server lifecycle events such as `server.started` and `server.stopped`.
- Authentication and account events such as `user.login`, `user.logout`, and account changes.
- Mesh, group, and node lifecycle events.
- Remote sessions, recordings, relay activity, and consent events.
- Device actions, file operations, diagnostics, and agent notices.
- Standalone events that do not carry an `etype` value, such as AMT scans and session counts.
- Numeric message identifiers for detailed account, access-rights, device, remote-session, consent, file, and agent events.

The numeric constants are important for event payloads where the textual type alone is too coarse. For example, multiple MeshCentral `node.agentlog` messages can be distinguished by message IDs for clipboard reads and clipboard writes.

### Fleet MDM

The `Fleet` group defines activity identifiers for Fleet administration and endpoint management. Its categories include authentication, users, enrollment, packs, policies, saved queries, teams, scripts, profiles, host actions, software, integrations, MDM configuration, and policy membership.

Fleet constants are also used by `FleetActivityTypeMapping` and by the Fleet entries registered in `EventTypeMapper`. The same source identifier therefore has both a normalized event meaning and, where supported, a display-oriented message.

### Microsoft 365 and Google Workspace

The `Microsoft365` group defines directory audit categories such as `UserManagement`, `GroupManagement`, and `DirectoryManagement`. The `GoogleWorkspace` group defines administrator event categories such as `USER_SETTINGS`, `GROUP_SETTINGS`, and `SECURITY_SETTINGS`.

These groups preserve the provider's category vocabulary while allowing the mapper to expose platform-specific unified event types such as `M365_USER_MANAGEMENT` and `GWS_USER_MANAGEMENT`.

## Event Type Normalization

### Mapper API

`EventTypeMapper` exposes two public overloads:

```java
public static UnifiedEventType mapToUnifiedType(
    IntegratedToolType toolType,
    String sourceEventType
)

public static UnifiedEventType mapToUnifiedType(
    IntegratedToolType toolType,
    String sourceEventType,
    Integer messageId
)
```

The two-argument overload performs a general lookup. The three-argument overload supports message-specific classification and falls back to the general lookup when no message ID is supplied or no specific entry is found.

Unknown events are intentionally non-fatal. The mapper logs at debug level and returns `UnifiedEventType.UNKNOWN`, allowing the stream pipeline to continue while making unsupported source vocabulary observable during troubleshooting.

### Mapping Families

The default registry covers the following families:

| Integration | Representative source events | Normalized result |
| --- | --- | --- |
| RMM | `cmd_run.finished`, `script_run.failed`, `os_update.installed` | Command, script, and OS update outcomes |
| MeshCentral | `user.login`, `node.addnode`, `relay.recording` | Authentication, device, remote session, and recording events |
| Fleet | `created_user`, `ran_script`, `installed_software` | User, script, software, configuration, and device events |
| Microsoft 365 | `UserManagement`, `GroupManagement`, `Policy` | Microsoft 365 directory and policy events |
| Google Workspace | `USER_SETTINGS`, `GROUP_SETTINGS`, `SECURITY_SETTINGS` | Google Workspace administration events |

The Fleet registry is particularly broad. It normalizes lifecycle operations, requested actions, completed actions, and failures separately where the unified event model supports those distinctions. For example, host locking maps to `HOST_LOCK_REQUESTED`, `HOST_LOCKED`, or `HOST_LOCK_FAILED` depending on the source activity.

### Specific Message Mappings

Message-specific mappings are currently used for selected MeshCentral agent-log events:

| Source event | Message ID | Unified type |
| --- | ---: | --- |
| `node.agentlog` | `21` | `REMOTE_CLIPBOARD_COPIED` |
| `node.agentlog` | `22` | `REMOTE_CLIPBOARD_PASTED` |

The general `node.agentlog` mapping remains available as `FILE_OPERATION` when a message-specific classification is not present.

## Fleet Activity Messages

`FleetActivityTypeMapping` is a separate presentation-oriented registry. It maps Fleet activity identifiers such as `created_pack` and `failed_lock` to messages such as `Created pack` and `Host lock failed`.

The class is a non-instantiable utility class and exposes an immutable-by-convention public map initialized during class loading:

```java
public static final Map<String, String> ACTIVITY_TYPE_MESSAGES
```

It also provides two query methods:

```java
public static Optional<String> getMessage(String activityType)

public static boolean isSupported(String activityType)
```

`getMessage` returns an empty `Optional` for an unknown activity type rather than inventing display text. `isSupported` performs a direct membership check. These methods are useful when rendering audit activity or deciding whether a Fleet activity can be displayed using the module's known vocabulary.

The display map covers activity families including:

- Activity automations, packs, policies, saved queries, and teams.
- User management and authentication.
- Fleet and MDM enrollment.
- OS requirements and disk encryption.
- macOS, Windows, and declaration profiles.
- GitOps, bootstrap packages, and MDM platform support.
- Scripts, host lock and wipe operations, and configuration profiles.
- Software, App Store apps, VPP, SCEP proxies, and certificate integrations.
- Conditional access, custom variables, and setup experience.

## Relationship Between the Registries

The two registries serve different output contracts:

```mermaid
flowchart LR
    FleetIdentifier["Fleet Activity Identifier"] --> Normalizer["Event Type Mapper"]
    FleetIdentifier --> DisplayRegistry["Fleet Activity Type Mapping"]
    Normalizer --> Unified["Unified Event Type"]
    DisplayRegistry --> Message["Human-Readable Message"]
    Unified --> AuditRecord["Normalized Audit Record"]
    Message --> AuditRecord
```

`EventTypeMapper` answers what an event means in the platform taxonomy. `FleetActivityTypeMapping` answers how a known Fleet activity should be described to a human. They can be used together, but neither registry depends on the other.

## Operational Characteristics

### Initialization

Default mappings are registered in a static initializer. Registration logs each mapping at info level, while lookup decisions use debug-level logging. This makes startup registration traceable and normal event processing comparatively quiet at default logging levels.

### Lookup Behavior

- General keys use the format `tool:event`.
- Message-specific keys use the format `tool:event#messageId`.
- The integration portion uses `IntegratedToolType.getDbName()` rather than the Java enum name.
- Missing mappings return `UnifiedEventType.UNKNOWN`.
- A `null` message ID uses the general event mapping.
- Message-specific misses fall back to the general event mapping.

### Mutability and Thread Safety

The mapping registry is a static `HashMap` populated during class initialization and then read during event processing. The class does not expose a public registration method. Consequently, the intended lifecycle is initialize once, then perform concurrent reads. Changes to the default vocabulary should be made in source and released with the library rather than applied dynamically at runtime.

`ACTIVITY_TYPE_MESSAGES` is publicly accessible as a map, so callers should treat it as read-only even though the declared type is mutable. The supported query methods should be preferred for normal access.

## Extension Guidance

When adding a source event:

1. Add the source identifier to the appropriate nested interface in `SourceEventTypes`.
2. Add a normalized mapping in `EventTypeMapper` if the event should participate in the unified event model.
3. Add a human-readable Fleet message in `FleetActivityTypeMapping` when the event is a Fleet activity intended for display.
4. Decide whether the source event requires a general mapping, a message-specific mapping, or both.
5. Confirm that the selected `UnifiedEventType` preserves the distinction between requested, successful, failed, created, updated, and deleted outcomes.
6. Add or update tests in the surrounding stream-service-core test suite to cover known, unknown, and message-specific inputs.

Avoid silently reusing a nearby unified type merely because the source event belongs to the same vendor. The normalized type is consumed as a cross-integration contract, so a new mapping should reflect the event's semantics rather than its source system.

## Edge Cases and Known Gaps

The source constants intentionally describe a wider vocabulary than the current default mappings. For example, `SourceEventTypes` contains additional Fleet and MeshCentral constants that are not registered in `EventTypeMapper`. Those events resolve to `UNKNOWN` unless a broader mapping is added later.

The mapping is also one-way: it does not provide reverse lookup from `UnifiedEventType` to source event identifiers. Multiple source activities may intentionally map to the same unified type, so reverse conversion would not be lossless.

Unknown Fleet activity identifiers similarly produce an empty result from `getMessage`. Callers should provide a fallback presentation strategy rather than assuming every source activity has a registered display message.

## Example Integration Pattern

A handler can normalize an event without coupling the rest of the pipeline to provider-specific strings:

```java
IntegratedToolType toolType = event.getToolType();
String sourceType = event.getSourceEventType();
Integer messageId = event.getMessageId();

UnifiedEventType unifiedType = EventTypeMapper.mapToUnifiedType(
    toolType,
    sourceType,
    messageId
);
```

For Fleet display text, the handler can independently resolve the source activity:

```java
String activityType = event.getActivityType();
String message = FleetActivityTypeMapping.getMessage(activityType)
    .orElse("Unknown Fleet activity");
```

The surrounding stream service remains responsible for deserialization, validation, enrichment, audit handling, and delivery. Event Mapping supplies the stable classification and presentation metadata those stages require.

## Summary

Event Mapping is the vocabulary adapter for OpenFrame stream events. `SourceEventTypes` defines provider-specific identifiers, `EventTypeMapper` normalizes those identifiers into `UnifiedEventType` values, and `FleetActivityTypeMapping` provides Fleet-specific human-readable descriptions. Together, these components isolate vendor event semantics from downstream processing and provide predictable behavior for both recognized and newly encountered events.
