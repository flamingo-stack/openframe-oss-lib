# Target Metadata

The Target Metadata module defines the audit target catalog for OpenFrame domain objects and provides utilities for recording which integrated-tool credential fields were returned to a caller. It is part of the `openframe-audit` artifact and supplies the metadata consumed by the broader audit subsystem when it identifies targets, resolves display names, associates records with organizations, tenants, or devices, and protects sensitive fields from audit output.

The module contains three core components:

- `AuditTargetProvider`: an extension point that supplies audit target definitions.
- `OssAuditTargets`: the OpenFrame implementation that registers supported target types and their metadata policies as a Spring component.
- `ToolCredentialParts`: a stateless utility for producing credential-view audit entries and listing credential fields that were actually sent.

## Module Position

Target Metadata sits below the audit module's interception and configuration concerns. The target definitions describe how audit records should represent domain objects; they do not perform interception, persistence, authorization, or transport themselves.

```mermaid
flowchart TD
    AuditAspect["Audit interception"] --> AuditTargetLookup["Audit target lookup"]
    AuditTargetLookup --> TargetProvider["AuditTargetProvider"]
    TargetProvider --> OssTargets["OssAuditTargets"]
    OssTargets --> TargetMetadata["Target metadata policies"]
    TargetMetadata --> AuditEntry["Audit entry construction"]
    ToolViews["Credential view operation"] --> CredentialParts["ToolCredentialParts"]
    CredentialParts --> AuditEntry
    AuditEntry --> AuditStorage["Audit subsystem"]
```

`AuditTargetProvider` is intentionally small: implementations return a list of `AuditTarget<?>` definitions. `OssAuditTargets` is the default OpenFrame catalog. `ToolCredentialParts` addresses a related but distinct concern: credential exposure is represented as an explicit action with a list of fields, rather than by recording credential values.

## Architecture Overview

```mermaid
flowchart LR
    Provider["AuditTargetProvider"] --> Catalog["OssAuditTargets"]
    Catalog --> Ticket["Ticket target"]
    Catalog --> Device["Device target"]
    Catalog --> Identity["User, invitation, and SSO targets"]
    Catalog --> Organization["Organization and tenant targets"]
    Catalog --> Automation["Script, schedule, execution, and OS update targets"]
    Catalog --> Knowledge["Knowledge-base and image targets"]
    Catalog --> Integration["API key, tool, OAuth, and tag targets"]
    Catalog --> Time["Ticket status and time-entry targets"]
    CredentialUtility["ToolCredentialParts"] --> ToolAudit["Credential-view audit entries"]
```

### `AuditTargetProvider`

`AuditTargetProvider` declares one method:

```java
List<AuditTarget<?>> targets();
```

The interface separates catalog discovery from the catalog implementation. A provider can return multiple target definitions, allowing the audit subsystem to consume a uniform list even when different applications contribute different target sets.

### `OssAuditTargets`

`OssAuditTargets` is annotated as a Spring `@Component` and implements `AuditTargetProvider`. Its `targets()` method returns an immutable `List` created with `List.of(...)`. Each entry associates:

- An `AuditTargetType`, such as `TICKET`, `DEVICE`, or `USER`.
- A domain class used as the target payload type.
- A display-name function used to identify the target in audit records.
- Optional identifier, organization, tenant, or device extractors.
- Fields to ignore because they are noisy, volatile, or not useful for change auditing.
- Fields to mask because they contain secrets or sensitive content.
- A secret identifier flag for invitation records.

The implementation uses method references for straightforward accessors and dedicated helper methods where the display name needs fallback logic.

### `ToolCredentialParts`

`ToolCredentialParts` is a `final` utility class with a private constructor. It exposes two static operations:

- `views(List<IntegratedTool> tools)` creates successful `TOOL_CREDENTIALS_VIEW` entries for tools with at least one populated credential field.
- `sent(ToolCredentials credentials, Predicate<String> asked)` returns logical field names for populated fields accepted by the predicate.

The utility records field names such as `username`, `password`, and `apiKey`; it never places the corresponding credential values in the audit details.

## Registered Audit Targets

The following catalog is returned by `OssAuditTargets.targets()`.

| Audit target type | Domain class | Display-name source | Context and protection policy |
|---|---|---|---|
| `TICKET` | `Ticket` | Title, falling back to ticket number | Organization and device context; ignores activity and approval status fields |
| `DEVICE` | `Machine` | Device name | Uses `machineId`; includes organization and device context; ignores telemetry, security, directory, assignment, and agent state fields |
| `USER` | `User` | `nameOrEmail()` | Ignores CRM synchronization and login time; masks `passwordHash` |
| `ORGANIZATION` | `Organization` | Organization name | Uses `organizationId` as both identifier and organization context |
| `TENANT` | `Tenant` | Tenant name | Uses the tenant document ID |
| `SCRIPT` | `Script` | Script name | Ignores `contentHash`; masks `scriptBody`, `envVars.value`, and `defaultArgs` |
| `OS_UPDATE` | `OsUpdate` | Display name | Uses the default target identifier behavior |
| `OS_UPDATE_POLICY` | `OsUpdatePolicy` | Policy name | Ignores `updatedAt` |
| `SCRIPT_SCHEDULE` | `ScheduleScript` | Schedule name | Ignores next and last run timestamps; masks custom script parameters |
| `SOFTWARE_SCHEDULE` | `SoftwareSchedule` | Schedule name | Ignores next and last run timestamps |
| `EXECUTION` | `ScriptExecution` | Execution ID | Device context from machine ID; ignores `waiting`; masks standard output, standard error, and error fields |
| `EXECUTION` | `CommandExecution` | Execution ID | Device context from machine ID; masks standard output, standard error, and error fields |
| `TAG` | `Tag` | Tag key | Uses the default target identifier behavior |
| `KB_ARTICLE` | `KnowledgeBaseItem` | Item name | Masks `content` |
| `KB_FOLDER` | `KnowledgeBaseItem` | Item name | Masks `content` |
| `IMAGE` | `KnowledgeBaseImage` | File name | Uses the default target identifier behavior |
| `TICKET_STATUS` | `TicketStatusDefinition` | Status name | Uses the default target identifier behavior |
| `TIME_ENTRY` | `TimeEntry` | Ticket title, falling back to ticket number | Organization context |
| `API_KEY` | `ApiKey` | API-key name | Masks `hashedKey` |
| `INTEGRATED_TOOL` | `IntegratedTool` | Tool name | Masks `credentials` and `debeziumConnectors` |
| `INVITATION` | `Invitation` | Email address | Marks the target as having a secret identifier |
| `OAUTH_CLIENT` | `OAuthClient` | Client ID | Device context from machine ID; masks `clientSecret` |
| `SSO_CONFIG` | `SSOConfig` | Provider | Uses `provider` as the identifier; masks `clientSecret` |

The same `EXECUTION` target type is intentionally used for both script and command executions. The domain class and execution ID distinguish the concrete target while allowing consumers to handle execution auditing consistently.

## Target Metadata Flow

```mermaid
sequenceDiagram
    participant Audit as Audit subsystem
    participant Provider as AuditTargetProvider
    participant Catalog as OssAuditTargets
    participant Target as Domain object
    participant Entry as Audit entry builder

    Audit->>Provider: Request target definitions
    Provider-->>Audit: Return AuditTarget definitions
    Audit->>Catalog: Select definition by target type and class
    Catalog-->>Audit: Return name and context extractors
    Audit->>Target: Read identifier and context fields
    Target-->>Audit: Return domain values
    Audit->>Entry: Apply ignored and masked field policies
    Entry-->>Audit: Produce target-aware audit data
```

The implementation supplies metadata and extraction functions. The surrounding audit subsystem is responsible for invoking those functions and applying the resulting policy when it builds or persists audit records.

## Display-Name Resolution

Two target types use explicit fallback helpers:

### Ticket Names

`ticketName(Ticket ticket)` returns the ticket title when it contains non-whitespace text. If the title is blank, it returns the ticket number converted to a string. This ensures that untitled tickets still have a usable audit label.

### Time-Entry Names

`timeEntryName(TimeEntry entry)` returns the ticket title when available. Otherwise, it returns the ticket number when non-null. If neither value is available, it returns `null` rather than inventing a label.

```mermaid
flowchart TD
    Start["Resolve display name"] --> HasTitle{{"Has non-blank title?"}}
    HasTitle -->|"Yes"| Title["Use title"]
    HasTitle -->|"No"| HasNumber{{"Has ticket number?"}}
    HasNumber -->|"Yes"| Number["Use ticket number"]
    HasNumber -->|"No"| Empty["Return null"]
```

## Ignored and Masked Fields

Target metadata distinguishes between fields that should not participate in audit output and fields that may be represented only in protected form.

### Ignored Fields

Ignored fields are generally volatile operational values or derived state that would create noisy audit records. Examples include:

- Ticket activity and approval indicators.
- Device telemetry, security scans, compliance state, and directory synchronization data.
- Schedule execution timestamps.
- OS-update policy modification timestamps.
- Execution waiting state.
- Script content hashes where the content itself is separately protected.

### Masked Fields

Masked fields identify secrets or sensitive payloads that must not be exposed in audit data. Examples include passwords, script bodies, environment-variable values, command output, API-key hashes, integration credentials, OAuth client secrets, SSO client secrets, and knowledge-base content.

The field paths may be nested, such as `envVars.value`, `scriptCustomParams.args`, and `scriptCustomParams.value`. This allows protection to target sensitive members within structured fields rather than discarding the entire object.

```mermaid
flowchart LR
    Domain["Domain object"] --> Fields["Changed or inspected fields"]
    Fields --> Ignore{{"Ignored field?"}}
    Ignore -->|"Yes"| Drop["Exclude from audit representation"]
    Ignore -->|"No"| Mask{{"Masked field?"}}
    Mask -->|"Yes"| Protect["Keep field identity, protect value"]
    Mask -->|"No"| Keep["Retain ordinary audit value"]
```

## Credential-View Auditing

Credential handling follows a separate flow because viewing credentials is itself an auditable action.

```mermaid
flowchart TD
    Request["Credential request"] --> Filter["Credential field predicate"]
    Filter --> Sent["ToolCredentialParts.sent"]
    Sent --> Present["Keep populated permitted fields"]
    Present --> Any{{"Any fields present?"}}
    Any -->|"No"| NoEntry["Create no audit entry"]
    Any -->|"Yes"| View["ToolCredentialParts.views"]
    View --> Details["Build successful TOOL_CREDENTIALS_VIEW entry"]
    Details --> Names["Store field names only"]
```

### `sent(...)`

`sent(ToolCredentials credentials, Predicate<String> asked)` behaves as follows:

1. A null credentials object produces an empty list.
2. The predicate is evaluated for `username`, `password`, and `apiKey/key`.
3. A field is included only when it was requested and its value contains text.
4. The API-key credential is reported as the logical field name `apiKey`, not as its nested path.
5. Credential values are never returned by this method.

The method therefore supports partial credential responses. A caller can provide a predicate that permits only the fields requested by a particular operation.

### `views(...)`

`views(List<IntegratedTool> tools)` iterates over integrated tools and calls `sent` with a predicate that accepts every supported credential field. For each tool with one or more populated fields, it creates an `AuditEntry` with:

- Action: `TOOL_CREDENTIALS_VIEW`.
- Outcome: `AuditOutcome.SUCCESS`.
- Target ID: the integrated tool ID.
- Details: a map containing `fields`, whose value is the list of field names returned.

Tools with no populated credentials produce no entry. This avoids recording misleading credential-view events when there was nothing to disclose.

## Component Interaction

```mermaid
classDiagram
    class AuditTargetProvider {
        <<interface>>
        +targets() List~AuditTarget~
    }
    class OssAuditTargets {
        +targets() List~AuditTarget~
        +ticketName(Ticket) String
        -timeEntryName(TimeEntry) String
    }
    class ToolCredentialParts {
        <<utility>>
        +views(List~IntegratedTool~) List~AuditEntry~
        +sent(ToolCredentials, Predicate~String~) List~String~
    }
    class AuditTarget
    class AuditEntry
    class IntegratedTool
    class ToolCredentials

    OssAuditTargets ..|> AuditTargetProvider
    AuditTargetProvider ..> AuditTarget : supplies
    OssAuditTargets ..> AuditTarget : configures
    ToolCredentialParts ..> IntegratedTool : reads
    ToolCredentialParts ..> ToolCredentials : inspects
    ToolCredentialParts ..> AuditEntry : creates
```

## Integration and Extension Points

### Adding a Target Definition

A new target definition should be added to the list returned by `OssAuditTargets.targets()` when the domain object needs standard audit identification or field protection. The definition should specify:

1. The correct `AuditTargetType`.
2. The concrete domain class.
3. A stable display-name function.
4. Identifier and ownership context extractors when the object exposes them.
5. Volatile fields to ignore.
6. Secrets and sensitive payloads to mask.

If a product needs a separate catalog rather than modifying the OpenFrame catalog, it can provide another `AuditTargetProvider` implementation through the Spring application context. The broader audit configuration determines how providers are discovered and combined.

### Extending Credential Field Reporting

If integrated-tool credentials gain a new supported field, `ToolCredentialParts.sent(...)` must be updated so that the field is both predicate-filterable and reported by logical name. The corresponding `views(...)` behavior will then include it automatically when populated.

## Operational and Security Considerations

- Treat the target catalog as security-sensitive configuration because it defines which values can appear in audit output.
- Prefer masking for secrets and sensitive content rather than relying on callers to omit them.
- Add volatile fields to ignored sets when they produce non-meaningful audit churn.
- Preserve stable display names and identifiers so audit history remains searchable and understandable.
- Keep credential audit details limited to field names. Do not add raw credential values to `AuditEntry` details.
- When adding nested sensitive fields, use the repository's established dotted-path form, such as `envVars.value`.

## Source Components

The module is implemented by these repository files:

- `openframe-audit/src/main/java/com/openframe/audit/targets/AuditTargetProvider.java`
- `openframe-audit/src/main/java/com/openframe/audit/targets/OssAuditTargets.java`
- `openframe-audit/src/main/java/com/openframe/audit/targets/ToolCredentialParts.java`

The module is published as part of `com.openframe.oss:openframe-audit` version `7.3.41` in the repository's current ecosystem metadata.
