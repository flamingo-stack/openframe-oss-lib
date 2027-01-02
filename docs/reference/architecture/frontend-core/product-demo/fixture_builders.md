# Fixture Builders

The Fixture Builders module supplies deterministic, product-shaped data for the OpenFrame product demo. It converts the shared demo cast into view models for cloud tenants, devices, knowledge-base content, logs, policies, remote sessions, and scripts. These fixtures let demo screens render a coherent operational story without requiring live backend data.

The module is part of the Frontend Core product-demo area. It works alongside [Product Demo](product-demo.md) and the shared identity and device model documented in [Cast and Identity](cast_and_identity.md).

## Purpose and Scope

Fixture Builders are presentation fixtures, not persistence or API clients. Their responsibilities are to:

- Build stable rows and view props expected by feature components.
- Reuse the shared `DemoCast` so organizations, people, and devices retain consistent identities across screens.
- Provide realistic states, timestamps, counts, filters, statuses, and selected records.
- Produce connected demo narratives, such as a device appearing in the device list, logs, remote session, and script history.
- Keep derived values aligned with production feature helpers where those helpers are available, such as policy summaries and log severity variants.

The module does not fetch data, mutate a server, execute scripts, establish remote sessions, or apply policy changes. Action handlers in fixtures are intentionally inert where a screen requires an action callback.

## Module Contents

| Fixture | Builder | Main Demo Story |
|---|---|---|
| Cloud Tenants | `buildCloudTenantsFixture` | Six customer directories across Microsoft 365 and Google Workspace |
| Devices | `buildDevicesFixture`, `buildWindowsDevicesFixture` | A managed fleet with connectivity, operating-system, organization, and notification facets |
| Knowledge | `buildKnowledgeFixture` | A published new-hire laptop runbook |
| Logs | `buildLogsFixture` | Sign-in events, filters, a selected event, and its device details |
| Policies | `POLICIES_FIXTURE` | Fleet-wide security policies with one failing disk-encryption policy |
| Remote Session | `buildRemoteSessionFixture` | A technician helping a user restore front-desk printing |
| Scripts | `buildScriptsFixture` | A nightly PowerShell cleanup script, its schedule, and execution history |

## Architecture Overview

```mermaid
flowchart TD
    DemoCast["Demo Cast"] --> Shared["Fixture Shared Utilities"]
    DemoCast --> Cloud["Cloud Tenants Fixture"]
    DemoCast --> Devices["Devices Fixture"]
    DemoCast --> Knowledge["Knowledge Fixture"]
    DemoCast --> Logs["Logs Fixture"]
    DemoCast --> Remote["Remote Session Fixture"]
    DemoCast --> Scripts["Scripts Fixture"]
    Shared --> Cloud
    Shared --> Devices
    Shared --> Logs
    Shared --> Remote
    Shared --> Scripts
    PolicyHelpers["Policy Feature Helpers"] --> Policies["Policies Fixture"]
    FeatureTypes["Feature View Types"] --> Cloud
    FeatureTypes --> Devices
    FeatureTypes --> Knowledge
    FeatureTypes --> Logs
    FeatureTypes --> Policies
    FeatureTypes --> Remote
    FeatureTypes --> Scripts
    Cloud --> DemoScreens["Product Demo Screens"]
    Devices --> DemoScreens
    Knowledge --> DemoScreens
    Logs --> DemoScreens
    Policies --> DemoScreens
    Remote --> DemoScreens
    Scripts --> DemoScreens
```

The dependency direction is intentionally one-way: fixture builders depend on shared demo identity, time helpers, and feature contracts; screens consume the resulting objects. The fixture layer does not depend on screen state or network services.

## Shared Identity And Time Model

Every builder that needs cross-screen identity accepts a `DemoCast`. The cast supplies:

- Organizations, including display names, domains, logos, and an associated user.
- Technicians, including names, initials, and avatars.
- Devices addressed by stable `DemoDeviceKey` values, with hostnames, operating systems, and organizations.
- The current demo time and relative-time helpers used by the product-demo story.

The builders use stable identifiers derived from these identities rather than generating random values. This makes snapshots and visual demonstrations repeatable and allows a selected item on one screen to correspond to an item shown elsewhere.

```mermaid
sequenceDiagram
    participant Screen as Demo Screen
    participant Builder as Fixture Builder
    participant Cast as Demo Cast
    participant Shared as Shared Time Helpers
    Screen->>Builder: Request fixture with DemoCast
    Builder->>Cast: Resolve organization, technician, or device
    Builder->>Shared: Resolve demo-relative timestamps
    Builder-->>Screen: Return feature-shaped view data
```

## Cloud Tenants Fixture

`CloudTenantsFixture` contains:

- `rows`: six `TenantRow` records.
- `now`: the fixed reference clock for the Last Read display.

The private `tenant` helper derives the tenant identifier from the organization and provider, copies organization name, domain, and logo into the customer presentation object, and accepts access state, user count, and last-read time as scenario-specific values.

The scenario includes Microsoft 365 and Google Workspace tenants. Five tenants have `WRITE_ENABLED` access, while one Google Workspace tenant is `DISCONNECTED` and has a substantially older read time. This combination demonstrates both normal connected directories and a degraded integration state.

```mermaid
flowchart LR
    CastOrg["Organization From Cast"] --> TenantHelper["Tenant Helper"]
    Provider["Provider"] --> TenantHelper
    Access["Access State And Counts"] --> TenantHelper
    TenantHelper --> TenantRow["Tenant Row"]
    TenantRow --> TenantScreen["Cloud Tenants Screen"]
    DemoNow["Demo Clock"] --> TenantFixture["Cloud Tenants Fixture"]
    TenantFixture --> TenantScreen
```

## Devices Fixture

`DevicesFixture` provides:

- `devices`: rows shaped as `DeviceRow`.
- `deviceFilters`: server-like facet counts.
- `totalCount`: the number of rows represented by the fixture.

The private `device` helper maps a cast device into the screen contract. It preserves the machine identifier, hostname, operating system, organization information, managed status, connectivity state, and relative last-seen timestamp. A small notification map marks the reception desktop and one laptop as having unread notifications.

`buildDevicesFixture` maps the shared demo fleet and derives facets with `countBy`. Facets cover status, connectivity, device type, operating system, and organization. Organization facets also receive a human-readable label. Tag facets are intentionally empty, and `filteredCount` initially equals the complete fleet size.

`buildWindowsDevicesFixture` is a derived scenario. It first builds the complete fixture, filters rows to the operating system represented by `DEMO_FLEET_SEARCH_OS`, and updates only the filtered rows and count. The original facet values remain available, which mirrors a narrowed search result without inventing a second fleet.

```mermaid
flowchart TD
    Fleet["Demo Fleet"] --> DeviceMapper["Device Mapper"]
    CastDevice["Cast Device Identity"] --> DeviceMapper
    DeviceMapper --> Rows["Device Rows"]
    Rows --> Facets["Facet Counts"]
    Rows --> Total["Total Count"]
    Rows --> WindowsFilter["Windows Search Filter"]
    WindowsFilter --> WindowsFixture["Windows Devices Fixture"]
```

## Knowledge Fixture

`KnowledgeFixture` combines a compact article header with markdown content:

- `article` contains the title, tags, author, update label, and published status.
- `content` contains the stored article body as a string.

The builder uses the first cast organization as the client and the first cast technician as the author. The runbook explains new-hire laptop enrollment, disk encryption, standard applications, account creation, Wi-Fi, printers, and handoff. It references a cast device hostname in the printer step so the article is connected to the same demo environment as the device screens.

The content is intentionally markdown data, not rendered markup. The knowledge-base feature owns rendering and interaction.

## Logs Fixture

`LogsFixture` models the log table and its selected details drawer:

- `entries`: sign-in event rows.
- `facets`: severities, tool types, and organizations available to the table.
- `selected`: the first event, a sign-in from a new country.
- `selectedDetails`: the text shown in the details drawer.
- `selectedDevice`: the device card associated with the selected event.

The `entry` helper creates a `UiLogEntry` and delegates severity-to-visual mapping to `logSeverityVariant`, keeping the fixture consistent with feature behavior. `displayTime` formats timestamps with a fixed US locale and UTC zone so visual output does not drift with the browser environment.

Some events deliberately have no device. The `system` helper represents this with the API’s literal `null` name and the organization name. This exercises the table’s mapping of system events to the System label.

The selected event is tied to `laptop1`. Its details use the organization’s user and the device hostname, and its device card uses the same device identifier, organization, and recent last-seen time.

```mermaid
flowchart TD
    CastDevice["Cast Device"] --> SignIns["Sign-In Event Builder"]
    CastOrg["Cast Organization"] --> SignIns
    RelativeTime["Relative Demo Time"] --> DisplayTime["Fixed Date And Time Formatter"]
    DisplayTime --> SignIns
    SeverityHelper["Log Severity Variant Helper"] --> SignIns
    SignIns --> Entries["Log Entries"]
    Entries --> Table["Logs Table"]
    Entries --> Selected["Selected Entry"]
    Selected --> Drawer["Log Details Drawer"]
    CastDevice --> DeviceCard["Selected Device Card"]
```

## Policies Fixture

The policies fixture is exported as the constant `POLICIES_FIXTURE` and has three parts:

- `summary`: fleet-wide policy statistics.
- `rows`: table rows with status, severity, and inert action callbacks.
- `now`: the fixed demo clock used by updated displays.

`DemoPolicy` extends `PolicyHostCounts` with the identity and presentation fields needed to describe a policy. The private `policy` helper calculates passing hosts from a fleet size of 213 and a supplied failing-host count. Four policies are represented:

- Disk encryption is critical and fails on seven hosts.
- Firewall is critical and passes on every host.
- Screen lock is low severity and passes on every host.
- No local admins is low severity and passes on every host.

The fixture computes its summary with `computePolicySummary` and each table status with `getPolicyTableStatus`. This is important: summary cards and status cells are not manually duplicated values, so the demo follows the same derivation rules as the policy feature. The action callbacks are no-ops because the fixture demonstrates the screen rather than performing mutations.

```mermaid
flowchart LR
    PolicyDefinitions["Policy Definitions"] --> HostCounts["Passing And Failing Host Counts"]
    HostCounts --> SummaryHelper["Compute Policy Summary"]
    HostCounts --> StatusHelper["Get Policy Table Status"]
    SummaryHelper --> Summary["Policy Summary"]
    StatusHelper --> Rows["Policy Table Rows"]
    Summary --> PolicyScreen["Policies Screen"]
    Rows --> PolicyScreen
```

## Remote Session Fixture

`RemoteSessionFixture` separates a connected remote-session story into three contracts:

- `view`: device name, organization name, selected display, and menu groups.
- `chat`: technician identity and chronological messages.
- `desktop`: the printer, clock, and date visible on the simulated desktop.

The builder selects the front-desk device and the first technician from the cast. The organization’s associated user is the end user. Four messages show the user reporting an offline printer, the technician entering the session, the technician restarting the spooler, and the user confirming that printing works.

The `message` helper gives each message a stable identifier and a demo-relative `Date`. Display and action menu groups are empty because the fixture focuses on the active session and chat exchange rather than menu behavior.

```mermaid
sequenceDiagram
    participant User as End User
    participant Screen as Remote Session Screen
    participant Tech as Technician
    participant Desktop as Remote Desktop Fixture
    User->>Screen: Reports printer is offline
    Screen->>Tech: Displays session chat
    Tech->>Desktop: Restarts print spooler
    Tech->>Screen: Sends resolution message
    Screen-->>User: Displays test result
    User->>Screen: Confirms printing works
```

## Scripts Fixture

`ScriptsFixture` represents a script authoring and execution-history screen:

- `script`: name, shell type, source, provenance, and schedule.
- `executions`: newest-first execution history rows.
- `openExecutionId`: the execution whose output is initially open.

The `DemoScript` source is a PowerShell cleanup routine. It ignores individual cleanup errors, removes Windows temporary files and update-download files, reports the number of items and space freed, prints an exit code, and exits successfully. The script metadata states that Mingo authored it and that the first cast asker approved it. The schedule runs every day at 11:00 PM for 213 devices.

The execution scenario contains:

- One currently running scheduled execution.
- One scheduled execution that failed because the agent timed out after 90 seconds.
- Several successful scheduled executions with realistic cleanup output.
- One successful execution dispatched by the AI assistant as the conversation’s device test.

`onDemoDay` constructs table timestamps from the local calendar day and explicit hours and minutes. This makes the schedule appear at the same calendar time across time zones. Each execution is enriched with the cast device hostname, organization, and approver identity. The open execution is the successful third row, so its output includes the amount of space freed.

```mermaid
flowchart TD
    ScriptSource["PowerShell Source"] --> ScriptDefinition["Demo Script"]
    Approval["Cast Approver"] --> ScriptDefinition
    Schedule["Nightly Schedule"] --> RunList["Execution Scenarios"]
    ScriptDefinition --> RunList
    CastDevices["Cast Devices"] --> ExecutionRows["Execution Table Rows"]
    RunList --> ExecutionRows
    ExecutionRows --> History["Execution History"]
    History --> OpenRun["Open Execution Output"]
```

## Data Flow And Consistency Rules

The fixtures form a shared scenario rather than seven unrelated data sets. Important consistency rules are:

1. Resolve identities through `DemoCast` instead of copying organization or device names into individual builders.
2. Derive identifiers from stable cast identities and scenario keys.
3. Use shared relative-time helpers for screens that describe recent activity.
4. Use fixed locale and time-zone formatting where a fixture supplies already-rendered labels.
5. Keep feature contracts authoritative. Fixture objects should satisfy imported feature types instead of creating parallel shapes.
6. Compute derived counts and statuses from source rows when a production helper exists.
7. Keep mutation callbacks inert unless a demo explicitly needs interaction behavior.
8. Preserve selected-item relationships: selected logs, device cards, remote sessions, script executions, and knowledge content should point to the same cast entities used elsewhere.

## Process Flow

```mermaid
flowchart TD
    Start["Product Demo Starts"] --> CastReady["Create Shared Demo Cast"]
    CastReady --> Build["Build Requested Fixture"]
    Build --> Resolve["Resolve Cast Identities"]
    Resolve --> Derive["Derive Counts Statuses And Labels"]
    Derive --> Contract["Return Feature-Shaped Data"]
    Contract --> Render["Render Demo Screen"]
    Render --> EndState["Display Stable Scenario"]
```

## Extension Guidance

When adding a fixture or scenario:

- Define the exported interface near the builder so the screen contract is explicit.
- Prefer a small private constructor for repeated row shapes.
- Add stable identifiers and use cast keys for any entity that appears in another fixture.
- Keep dates deterministic through the shared demo clock rather than calling the system clock directly.
- Return the smallest feature contract needed by the screen, using `Pick` where the feature supports it.
- Reuse feature derivation helpers for summaries, statuses, and presentation variants.
- Include at least one normal state and one meaningful edge state when the screen needs to demonstrate both.
- Keep fixture-only constants and helpers private unless another product-demo module truly needs them.

## Testing And Maintenance Considerations

The fixtures are especially suitable for snapshot, visual, and contract tests because their identifiers, dates, counts, and textual output are deterministic. Changes to a feature contract should be reflected in the corresponding fixture type imports first; TypeScript then exposes mismatches at build time.

When changing a shared cast identity, review every fixture that derives names, IDs, organization labels, or device cards from it. When changing demo time behavior, review all relative timestamps, formatted table values, selected details, and schedule rows. When changing policy helper semantics or log severity mapping, retain the fixture’s delegation to those helpers so demos and production presentation rules remain aligned.

## Boundaries

Fixture Builders intentionally do not cover:

- Backend persistence, repository operations, or API transport.
- Authentication and authorization decisions.
- Real tenant synchronization.
- Actual device command execution or remote desktop control.
- Script scheduling, dispatch, timeout handling, or output collection.
- Policy evaluation on real hosts.

Those behaviors belong to the corresponding platform and service modules. Fixture Builders provide the deterministic presentation inputs that allow the product demo to communicate those workflows clearly.