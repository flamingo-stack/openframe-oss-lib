# Table Declarations

The Table Declarations module defines the Apache Pinot table configurations exposed by the OpenFrame Pinot initializer. It registers Spring-managed `PinotConfig` beans for the `devices` and `logs` tables and, when auditing is enabled, the `audit_events` table.

The module is intentionally declarative: it identifies each table and the resource files that describe its schema and realtime table settings. The configuration model also supports an optional offline table configuration, although the declarations in this module do not currently set that field.

## Module Scope

Table Declarations belongs to the Pinot Initializer module and contains two focused responsibilities:

- `OssPinotTables` declares the OpenFrame table set as Spring beans.
- `PinotConfig` provides the data model built by those declarations.

The module declares three logical tables:

| Table | Schema Resource | Realtime Table Resource | Availability |
| --- | --- | --- | --- |
| `devices` | `schema-devices.json` | `table-config-devices.json` | Always registered |
| `logs` | `schema-logs.json` | `table-config-logs-realtime.json` | Always registered |
| `audit_events` | `schema-audit-events.json` | `table-config-audit-events-realtime.json` | Registered only when `openframe.audit.enabled=true` |

The resource names are stored as strings. This module does not parse the JSON resources or directly create Pinot tables; those responsibilities belong to the surrounding initializer and its runtime infrastructure.

## Architecture Overview

```mermaid
flowchart TD
    SpringContext["Spring Application Context"] --> OssPinotTables["OssPinotTables Configuration"]
    OssPinotTables --> DevicesBean["devicesPinotTable()"]
    OssPinotTables --> LogsBean["logsPinotTable()"]
    OssPinotTables --> AuditCondition{"openframe.audit.enabled=true?"}
    AuditCondition -->|"true"| AuditBean["auditEventsPinotTable()"]
    AuditCondition -->|"false or absent"| AuditSkipped["Audit table bean is not registered"]
    DevicesBean --> DevicesConfig["PinotConfig: devices"]
    LogsBean --> LogsConfig["PinotConfig: logs"]
    AuditBean --> AuditConfig["PinotConfig: audit_events"]
    DevicesConfig --> Initializer["Pinot initialization infrastructure"]
    LogsConfig --> Initializer
    AuditConfig --> Initializer
```

`OssPinotTables` is a Spring `@Configuration` class. Each `@Bean` method creates one `PinotConfig` instance through the Lombok-generated builder. Spring makes the resulting configurations available to the Pinot initialization infrastructure in the parent module.

## Components

### OssPinotTables

`com.openframe.management.config.pinot.OssPinotTables` is the module's configuration boundary. The `@Configuration` annotation causes Spring to process the class and register its bean methods.

#### Devices Table Declaration

`devicesPinotTable()` declares the `devices` table with:

- Table name: `devices`
- Schema: `schema-devices.json`
- Realtime table configuration: `table-config-devices.json`

This bean is unconditional and is available whenever the configuration class is loaded.

#### Logs Table Declaration

`logsPinotTable()` declares the `logs` table with:

- Table name: `logs`
- Schema: `schema-logs.json`
- Realtime table configuration: `table-config-logs-realtime.json`

This bean is also unconditional. The explicit `realtime` suffix in the resource name indicates that the declaration points to the realtime table configuration supplied by the deployment resources.

#### Audit Events Table Declaration

`auditEventsPinotTable()` declares the `audit_events` table with:

- Table name: `audit_events`
- Schema: `schema-audit-events.json`
- Realtime table configuration: `table-config-audit-events-realtime.json`

The method is guarded by `@ConditionalOnProperty`:

- Property name: `openframe.audit.enabled`
- Required value: `true`

The condition uses `havingValue = "true"`, so the audit table is not registered when the property is absent, set to `false`, or set to another value. This keeps audit-related Pinot configuration aligned with the application’s audit feature flag.

### PinotConfig

`com.openframe.management.config.pinot.PinotConfig` is a Lombok-backed configuration value object. It contains four nullable string properties:

| Property | Meaning |
| --- | --- |
| `name` | Logical Pinot table name |
| `schemaFile` | Schema resource associated with the table |
| `tableRealtimeConfigFile` | Realtime table configuration resource |
| `tableOfflineConfigFile` | Optional offline table configuration resource |

The class uses the following Lombok annotations:

- `@Data` generates accessors, `equals`, `hashCode`, and `toString`.
- `@Builder` provides the fluent construction API used by `OssPinotTables`.
- `@AllArgsConstructor` and `@NoArgsConstructor` provide full and empty constructors.

Only the first three fields are populated by the current OpenFrame declarations. `tableOfflineConfigFile` remains available for future or externally supplied offline table definitions.

## Configuration Lifecycle

```mermaid
sequenceDiagram
    participant Spring as Spring Context
    participant Tables as OssPinotTables
    participant Builder as PinotConfig Builder
    participant Init as Pinot Initializer
    participant Resources as Pinot Resource Files

    Spring->>Tables: Process @Configuration
    Spring->>Tables: Invoke devicesPinotTable()
    Tables->>Builder: Set name and resource file names
    Builder-->>Tables: Return devices PinotConfig
    Tables-->>Spring: Register devices bean
    Spring->>Tables: Invoke logsPinotTable()
    Tables->>Builder: Set name and resource file names
    Builder-->>Tables: Return logs PinotConfig
    Tables-->>Spring: Register logs bean
    Spring->>Tables: Evaluate audit condition
    alt openframe.audit.enabled equals true
        Spring->>Tables: Invoke auditEventsPinotTable()
        Tables->>Builder: Set audit table and resource file names
        Builder-->>Tables: Return audit_events PinotConfig
        Tables-->>Spring: Register audit bean
    else Audit is disabled
        Spring-->>Tables: Skip audit bean
    end
    Init->>Spring: Consume PinotConfig beans
    Init->>Resources: Resolve schema and table configuration resources
    Resources-->>Init: Return Pinot definitions
```

The declaration layer does not make a decision based on resource contents. Its lifecycle is:

1. Spring loads the configuration class.
2. Spring creates unconditional table beans.
3. Spring evaluates the audit property condition.
4. Spring creates the audit bean only when the condition matches.
5. The surrounding Pinot initialization infrastructure consumes the registered `PinotConfig` objects and resolves their resource names.

## Table Configuration Model

Each declaration follows the same construction pattern:

```java
PinotConfig.builder()
        .name("table-name")
        .schemaFile("schema-file.json")
        .tableRealtimeConfigFile("table-config-file.json")
        .build();
```

This common shape provides a stable handoff contract for the initializer. The table declaration supplies identity and resource references; the initializer can process all registered tables without needing table-specific branching in this module.

```mermaid
flowchart LR
    Declaration["Table Declaration"] --> Name["name"]
    Declaration --> Schema["schemaFile"]
    Declaration --> Realtime["tableRealtimeConfigFile"]
    Declaration --> OptionalOffline["tableOfflineConfigFile"]
    Name --> Config["PinotConfig"]
    Schema --> Config
    Realtime --> Config
    OptionalOffline --> Config
    Config --> Runtime["Pinot Runtime Setup"]
```

## Feature-Flag Behavior

The audit declaration is the only conditional part of the module.

| `openframe.audit.enabled` | `devices` | `logs` | `audit_events` |
| --- | --- | --- | --- |
| `true` | Registered | Registered | Registered |
| `false` | Registered | Registered | Not registered |
| Absent | Registered | Registered | Not registered |
| Any other value | Registered | Registered | Not registered |

This behavior prevents the initializer from receiving an audit table configuration when audit processing is disabled. It also means that enabling audit support requires both the property value `true` and the corresponding resource files to be available to the runtime.

## Dependencies And Integration Points

### Spring Boot

The module depends on Spring Boot configuration support for:

- `@Configuration`, which identifies `OssPinotTables` as a source of bean definitions.
- `@Bean`, which exposes each `PinotConfig` as a managed object.
- `@ConditionalOnProperty`, which controls registration of the audit table.

### Lombok

`PinotConfig` relies on Lombok to generate its builder, constructors, accessors, and value-object methods at compile time. The declaration class therefore remains small and expresses only the configuration values that differ between tables.

### Pinot Initialization Infrastructure

The registered `PinotConfig` beans are intended for consumption by the surrounding Pinot initializer. This module does not include the initialization orchestration, resource loading, schema parsing, table creation, or error handling steps. Those behaviors should be documented with the parent Pinot Initializer and its deployment orchestration components.

## Runtime Data Flow

```mermaid
flowchart TD
    Property["Application Properties"] --> Condition["Audit Property Condition"]
    Condition --> TableBeans["Registered PinotConfig Beans"]
    TableBeans --> ResourceNames["Schema and Table Resource Names"]
    ResourceNames --> Classpath["Classpath Pinot Resources"]
    Classpath --> PinotInitializer["Pinot Initialization"]
    PinotInitializer --> DevicesTable["devices Table"]
    PinotInitializer --> LogsTable["logs Table"]
    PinotInitializer --> AuditTable["audit_events Table when enabled"]
```

The module supplies metadata rather than business data. The output of this stage is a set of `PinotConfig` objects whose file references are later used to initialize Pinot table definitions.

## Extension Guidelines

When adding a new table declaration:

1. Add a Spring `@Bean` method to `OssPinotTables`.
2. Set a stable, unique table name.
3. Reference the table’s schema resource with `schemaFile`.
4. Reference its realtime configuration with `tableRealtimeConfigFile` when the table is realtime.
5. Set `tableOfflineConfigFile` when an offline configuration is required.
6. Add `@ConditionalOnProperty` only when the table is controlled by an explicit feature flag.
7. Ensure the referenced resource files are packaged with the Pinot initializer.

For a table that supports both realtime and offline modes, the configuration can represent both resource references:

```java
PinotConfig.builder()
        .name("example_table")
        .schemaFile("schema-example.json")
        .tableRealtimeConfigFile("table-config-example-realtime.json")
        .tableOfflineConfigFile("table-config-example-offline.json")
        .build();
```

The example illustrates the available model fields; it is not an additional table declaration in the current module.

## Operational Considerations

- **Resource availability:** A bean can be registered successfully even if a referenced JSON resource is missing. Resource resolution and failure behavior occur in the downstream initializer.
- **Audit consistency:** The `audit_events` declaration follows the exact string value `true`; deployment configuration should use that value when audit support is enabled.
- **Bean discovery:** Consumers should discover `PinotConfig` beans through Spring rather than reimplementing the table list.
- **Naming stability:** Table names and resource filenames form an integration contract with Pinot setup resources. Renaming them requires coordinated changes to those resources and the initializer.
- **Offline support:** The model has an offline configuration field, but the current declarations are realtime-only from the perspective of this module.

## Summary

Table Declarations is the declarative table registry for the OpenFrame Pinot initializer. `OssPinotTables` registers the always-on `devices` and `logs` configurations and conditionally registers `audit_events`. `PinotConfig` standardizes the metadata passed to the surrounding initialization process, separating table identity and resource selection from Pinot provisioning logic.
