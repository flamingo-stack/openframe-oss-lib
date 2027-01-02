# Audit Targets

The Audit Targets module defines the audit target catalog and the supporting transformations used to describe audited resources safely and consistently. It belongs to the audit library and connects domain documents, audit target types, audit metadata, and lifecycle-driven audit entries.

The module has four responsibilities:

- Provide extension points for registering audit target descriptors.
- Register the OpenFrame domain objects that can appear as audit targets.
- Normalize display names, identifiers, organization scope, tenant scope, and device scope.
- Produce supplemental audit entries for schedule removals and credential fields returned to a caller.

## Module Position

Audit Targets is a child module of Audit Core. Its primary implementation is the Spring component `OssAuditTargets`, while `ScheduleRemovals` and `ToolCredentialParts` provide focused audit-entry transformations.

```mermaid
flowchart TD
    AuditCore["Audit Core"] --> AuditTargets["Audit Targets"]
    AuditTargets --> TargetProvider["Audit Target Provider"]
    AuditTargets --> TargetCatalog["OpenFrame Target Catalog"]
    AuditTargets --> ScheduleSupport["Schedule Removal Support"]
    AuditTargets --> CredentialSupport["Credential Field Support"]
    TargetCatalog --> DomainDocuments["Domain Documents"]
    TargetCatalog --> AuditTypes["Audit Target Types"]
    ScheduleSupport --> AuditEntries["Audit Entries"]
    CredentialSupport --> AuditEntries
```

The module does not persist audit records itself. Instead, it supplies descriptors and creates `AuditEntry` values for callers in the surrounding audit and service layers to publish or process.

## Architecture Overview

The module is organized around two complementary patterns:

1. **Descriptor-based target resolution**: `AuditTargetProvider` returns a list of `AuditTarget<?>` descriptors. Each descriptor associates an audit target type with a domain class and the functions or policies needed to identify and render it.
2. **Event-specific entry construction**: `ScheduleRemovals` and `ToolCredentialParts` create concrete `AuditEntry` values for operations that are not represented only by a changed domain object.

```mermaid
flowchart LR
    DomainObject["Domain Object"] --> Descriptor["Audit Target Descriptor"]
    Descriptor --> TargetType["Audit Target Type"]
    Descriptor --> DisplayName["Display Name"]
    Descriptor --> Scope["Tenant, Organization, or Device Scope"]
    Descriptor --> FieldPolicy["Ignored and Masked Field Policy"]
    Descriptor --> AuditPipeline["Audit Pipeline"]
    LifecycleChange["Machine Lifecycle Change"] --> RemovalBuilder["Schedule Removal Builder"]
    RemovalBuilder --> AuditPipeline
    ToolResponse["Integrated Tool Response"] --> CredentialBuilder["Credential Field Builder"]
    CredentialBuilder --> AuditPipeline
```

## Core Contracts

### Audit Person Ids

`AuditPersonIds` is a small lookup contract for resolving every identifier associated with a person. Its single operation is:

```java
List<String> everyIdOf(String personId);
```

The contract accepts one person identifier and returns all identifiers that should be considered equivalent for audit purposes. This supports audit searches or attribution logic when a person can be represented by more than one identifier. The interface intentionally leaves the source of those identifiers to the implementing service.

### Audit Target Provider

`AuditTargetProvider` is the registration boundary for target descriptors:

```java
List<AuditTarget<?>> targets();
```

An implementation returns the complete set of descriptors it contributes. `OssAuditTargets` is the OpenFrame implementation and is registered as a Spring component, allowing the surrounding audit configuration to discover it through dependency injection.

### Target Descriptor Configuration

The `AuditTarget.of(...)` calls in `OssAuditTargets` demonstrate the descriptor capabilities used by this module:

| Capability | Purpose |
| --- | --- |
| Target type | Maps a domain object to an `AuditTargetType` such as `DEVICE`, `TICKET`, or `USER`. |
| Domain class | Identifies the document class represented by the descriptor. |
| Name function | Produces a human-readable target name for audit displays. |
| Identifier field | Overrides the default identifier field when the document uses a domain-specific key. |
| Organization resolver | Associates a target with an organization. |
| Tenant resolver | Associates a target with a tenant. |
| Device resolver | Associates a target with a machine or device. |
| Ignored fields | Excludes volatile, derived, or operational fields from audit comparisons. |
| Masked fields | Keeps sensitive values out of audit output while preserving field-level awareness. |
| Secret identifier | Marks an identifier as sensitive for audit handling. |

## OpenFrame Target Catalog

`OssAuditTargets.targets()` registers the following target families. Multiple domain classes may use the same audit target type; script executions and command executions, for example, both use `EXECUTION`.

| Audit Target Type | Domain Class | Display Name | Scope or Identifier Notes |
| --- | --- | --- | --- |
| `TICKET` | `Ticket` | Title, or ticket number when the title is blank | Organization and device scope; volatile activity fields are ignored and requester name and phone are masked |
| `DEVICE` | `Machine` | Device name | Uses `machineId`; organization and device scope; telemetry and enrollment fields are ignored |
| `USER` | `User` | Name or email | CRM synchronization and last login are ignored; password hash is masked |
| `ORGANIZATION` | `Organization` | Organization name | Uses `organizationId` and organization scope |
| `TENANT` | `Tenant` | Tenant name | Uses tenant identifier scope |
| `SCRIPT` | `Script` | Script name | Content hash is ignored; script body, environment values, and default arguments are masked |
| `OS_UPDATE` | `OsUpdate` | Display name | Uses the default descriptor identifier behavior |
| `OS_UPDATE_POLICY` | `OsUpdatePolicy` | Policy name | Updated timestamp is ignored |
| `DISK_ENCRYPTION` | `WindowsDiskEncryptionSettings` | No display name | Uses the tenant identifier as its identifier; synchronization metadata is ignored |
| `MDM_PROFILE` | `WindowsMdmProfile` | Profile name | Assignment state and lease fields are ignored; payload is masked |
| `SCRIPT_SCHEDULE` | `ScheduleScript` | Schedule name | Next and last run timestamps are ignored; custom parameter values are masked |
| `SOFTWARE_SCHEDULE` | `SoftwareSchedule` | Schedule name | Next and last run timestamps are ignored |
| `EXECUTION` | `ScriptExecution` | Package name, or execution identifier | Device scope; waiting state is ignored and output or error fields are masked |
| `EXECUTION` | `CommandExecution` | Execution identifier | Device scope; standard output, standard error, and error fields are masked |
| `TAG` | `Tag` | Tag key | Uses the default descriptor identifier behavior |
| `KB_ARTICLE` | `KnowledgeBaseItem` | Item name | Content is masked |
| `KB_FOLDER` | `KnowledgeBaseItem` | Item name | Content is masked; the same document class is classified with a different target type |
| `IMAGE` | `KnowledgeBaseImage` | File name | Uses the default descriptor identifier behavior |
| `TICKET_STATUS` | `TicketStatusDefinition` | Status name | Uses the default descriptor identifier behavior |
| `TIME_ENTRY` | `TimeEntry` | Ticket title, or ticket number when available | Organization scope |
| `ROLE` | `Role` | Role name | Version and timestamps are ignored |
| `API_KEY` | `ApiKey` | Key name | Hashed key is masked |
| `INSTALL_CODE` | `InstallCode` | Platform, or `link` when absent | Organization scope; code hashes are masked and usage counters are ignored |
| `INTEGRATED_TOOL` | `IntegratedTool` | Tool name | Credentials and Debezium connector configuration are masked |
| `INVITATION` | `Invitation` | Email address | Identifier is marked as secret |
| `OAUTH_CLIENT` | `OAuthClient` | Client identifier | Device scope; client secret is masked |
| `SSO_CONFIG` | `SSOConfig` | Provider | Uses `provider` as its identifier; client secret is masked |

## Field Visibility Policy

The catalog distinguishes between fields that should not participate in an audit representation and fields whose presence may matter but whose values must not be exposed.

### Ignored Fields

Ignored fields are generally volatile, derived, operational, or synchronization-related. Examples include device telemetry timestamps, schedule execution timestamps, login timestamps, assignment generations, and usage counters. Excluding these fields reduces audit noise and prevents routine background activity from appearing as a meaningful configuration change.

### Masked Fields

Masked fields contain secrets, credentials, personally identifying data, or potentially large operational output. Examples include password hashes, script bodies, environment variable values, tool credentials, OAuth client secrets, SSO client secrets, execution output, and knowledge-base content. Masking protects the value while allowing the audit system to represent the affected resource and field safely.

### Secret Identifiers

Invitation targets are explicitly configured with a secret identifier. This signals that the target identifier itself, an email address, requires sensitive handling rather than ordinary display treatment.

```mermaid
flowchart TD
    ChangedObject["Changed Domain Object"] --> FieldClassifier["Field Policy Classifier"]
    FieldClassifier --> Ignored["Ignored Field"]
    FieldClassifier --> Masked["Masked Field"]
    FieldClassifier --> Visible["Visible Field"]
    Ignored --> Omitted["Omit From Audit Representation"]
    Masked --> Redacted["Redact Value"]
    Visible --> Retained["Retain Value"]
    Omitted --> AuditRecord["Safe Audit Representation"]
    Redacted --> AuditRecord
    Retained --> AuditRecord
```

## Display Name Resolution

`OssAuditTargets` uses method references for straightforward names and dedicated helper methods where fallback behavior is required.

### Tickets

`ticketName` returns the ticket title when it contains text. If the title is blank, it falls back to the ticket number converted to a string. This ensures that a ticket can still be identified when a title has not been supplied.

### Script Executions

`scriptExecutionName` prefers the package name and falls back to the execution identifier when the package name is absent. The fallback uses `Objects.requireNonNullElse`, so a valid identifier is expected to be available when no package name exists.

### Install Codes

`installCodeName` uses the platform value when it contains text. Otherwise, it returns the stable label `link`, representing an installation link that has no platform-specific name.

### Time Entries

`timeEntryName` prefers the ticket title. If no title exists, it returns the ticket number when present; if neither is available, it returns `null`. The nullable result reflects that a time entry may not be associated with a ticket.

## Schedule Removal Audits

`ScheduleRemovals` converts a machine lifecycle change into audit entries for schedule-device removals. It reads the machine identifier and the script-schedule and software-schedule identifiers from `LifecycleChange`.

For each script schedule, it creates an entry with `SCRIPT_SCHEDULE_DEVICES_REMOVE`. For each software schedule, it creates an entry with `SOFTWARE_SCHEDULE_DEVICES_REMOVE`. Every generated entry has:

- A successful outcome.
- The schedule identifier as `targetId`.
- A `MACHINE_IDS` detail containing a single machine identifier.

The two streams are concatenated and materialized as an immutable list with `Stream.toList()`.

```mermaid
flowchart TD
    LifecycleChange["Machine Lifecycle Change"] --> MachineId["Machine Identifier"]
    LifecycleChange --> ScriptIds["Script Schedule Identifiers"]
    LifecycleChange --> SoftwareIds["Software Schedule Identifiers"]
    ScriptIds --> ScriptEntries["Script Schedule Removal Entries"]
    SoftwareIds --> SoftwareEntries["Software Schedule Removal Entries"]
    MachineId --> ScriptEntries
    MachineId --> SoftwareEntries
    ScriptEntries --> Combined["Combined Audit Entry List"]
    SoftwareEntries --> Combined
```

This transformation makes implicit cleanup actions auditable: removing a machine can produce a separate audit record for every schedule from which the machine was removed.

## Tool Credential Field Audits

`ToolCredentialParts` records which credential fields were returned for integrated tools without recording the credential values themselves.

### View Entry Generation

`views` accepts a list of `IntegratedTool` objects and examines each tool's credentials. When at least one credential field is present, it emits a successful `TOOL_CREDENTIALS_VIEW` entry with:

- The integrated tool identifier as `targetId`.
- A `FIELDS` detail containing the names of the fields that were sent.

Tools with no credentials or no populated credential fields do not produce entries.

### Credential Field Selection

`sent` accepts credentials and a `Predicate<String>` named `asked`. It returns only populated fields accepted by the predicate:

| Predicate Key | Output Field Name | Condition |
| --- | --- | --- |
| `username` | `username` | Username contains text |
| `password` | `password` | Password contains text |
| `apiKey/key` | `apiKey` | An API key exists and its key contains text |

A null `ToolCredentials` value returns an empty list. The helper uses `StringUtils.hasText`, so blank or whitespace-only values are not reported as sent.

```mermaid
sequenceDiagram
    participant Caller
    participant CredentialParts as Credential Parts
    participant Tool as Integrated Tool
    participant Audit as Audit Pipeline
    Caller->>CredentialParts: views(tools)
    CredentialParts->>Tool: Read credentials
    CredentialParts->>CredentialParts: Filter requested and populated fields
    alt At least one field is present
        CredentialParts->>Audit: Create successful credential-view entry
    else No fields are present
        CredentialParts-->>Caller: No entry for this tool
    end
    CredentialParts-->>Caller: Return audit entries
```

The design provides accountability for credential disclosure while avoiding credential leakage into audit logs.

## End-to-End Processing

The typical descriptor path is:

1. Spring discovers `OssAuditTargets` as an `AuditTargetProvider`.
2. The audit configuration obtains the list returned by `targets()`.
3. A changed domain object is matched to a descriptor by its domain class and target type.
4. The descriptor resolves a display name and any configured scope identifiers.
5. Ignored fields are excluded from the audit representation.
6. Masked fields are redacted according to the audit pipeline's masking behavior.
7. The resulting target information is attached to the audit record.

The supplemental paths operate independently:

- A machine lifecycle cleanup invokes `ScheduleRemovals.of(...)` to create schedule-removal entries.
- A tool credential response invokes `ToolCredentialParts.views(...)` to record which credential parts were returned.

```mermaid
flowchart TD
    Input["Domain Change or Sensitive Response"] --> InputKind{{"Which Input?"}}
    InputKind -->|"Domain Change"| Lookup["Find Target Descriptor"]
    Lookup --> ScopeValues["Resolve Scope and Identifier"]
    ScopeValues --> ApplyPolicy["Apply Ignore and Mask Policies"]
    ApplyPolicy --> TargetAudit["Target Audit Record"]
    InputKind -->|"Machine Cleanup"| ScheduleEntries["Build Schedule Removal Entries"]
    InputKind -->|"Tool Credentials"| CredentialEntries["Build Credential View Entries"]
    ScheduleEntries --> SupplementalAudit["Supplemental Audit Records"]
    CredentialEntries --> SupplementalAudit
```

## Dependency Boundaries

The code shown in this module depends on the following domain and audit abstractions:

- Audit model types: `AuditTargetType`, `AuditAction`, `AuditOutcome`, `AuditDetailKey`, and `AuditEntry`.
- Audit descriptor type: `AuditTarget<?>`.
- Domain document types for devices, users, organizations, schedules, tools, tickets, knowledge-base content, authentication, and time tracking.
- Lifecycle input: `DeletedMachineCleanup.LifecycleChange`.
- Spring component scanning through `@Component`.
- Spring's `StringUtils.hasText` for non-blank checks.

The module intentionally keeps domain-specific naming and field policy in one catalog. Consumers do not need to duplicate knowledge of which fields are sensitive or operationally noisy.

## Operational Considerations

### Adding a New Audit Target

To add a target, extend `OssAuditTargets.targets()` with an `AuditTarget.of(...)` descriptor and decide explicitly:

1. Which `AuditTargetType` represents the resource.
2. Which domain class is being audited.
3. Which display name remains useful when optional fields are absent.
4. Which identifier and scope resolvers are required.
5. Which values are volatile and should be ignored.
6. Which values are secret or personal and should be masked.
7. Whether the identifier itself requires secret handling.

### Reusing a Target Type

The catalog already reuses target types where the audit action is conceptually the same. Both script and command executions are `EXECUTION` targets, while knowledge-base articles and folders share the `KnowledgeBaseItem` class but use distinct target types. When reusing a type, callers must be able to distinguish the domain objects through their descriptor metadata and identifiers.

### Maintaining Privacy

New descriptors should default to conservative exposure. Credentials, tokens, hashes, script content, command output, personal contact details, and client secrets should not be emitted as ordinary visible fields. Operational timestamps and derived state should be ignored when they do not represent an intentional configuration change.

### Maintaining Stable Names

Display-name helpers should provide deterministic fallbacks. A target name is used by audit consumers and should remain understandable even when a user-facing title, platform, or package name is missing.

## Source Components

The Audit Targets implementation is located in the `openframe-audit` module under `com.openframe.audit.targets`:

- `AuditPersonIds` defines person identifier expansion.
- `AuditTargetProvider` defines target descriptor registration.
- `OssAuditTargets` provides the OpenFrame target catalog and naming helpers.
- `ScheduleRemovals` creates schedule-device removal audit entries.
- `ToolCredentialParts` identifies credential fields returned to callers without exposing their values.
