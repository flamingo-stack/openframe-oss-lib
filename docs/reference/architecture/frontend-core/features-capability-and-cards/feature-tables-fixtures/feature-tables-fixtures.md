# Feature Tables Fixtures

The Feature Tables Fixtures module provides deterministic React fixtures for the feature tables used by the OpenFrame frontend. It supplies representative loaded, loading, and empty states for policy, script, knowledge-base, log, tenant, and device views. The fixtures are shared by markup tests and grid-layout tests so both test suites render the same table inputs.

Source: [`feature-tables.fixtures.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/feature-tables.fixtures.tsx)

## Purpose and Scope

Feature Tables Fixtures is a test-support module rather than a production data layer. Its responsibilities are to:

- Define stable, realistic rows for each supported feature table.
- Define props for the states that each table exposes.
- Keep dates, times, callbacks, links, and browser APIs deterministic in tests.
- Convert every fixture state into a renderable `ReactElement` through `FEATURE_TABLE_CASES`.
- Provide a jsdom-safe `IntersectionObserver` replacement for components with infinite-scroll footers.

The module intentionally keeps the fixture data close to the table props. This makes snapshots and layout assertions exercise the same configurations while avoiding network calls, wall-clock variation, and environment-dependent behavior.

## Architecture Overview

```mermaid
flowchart TD
    FixtureData["Stable table rows and constants"] --> TableProps["Typed table state props"]
    BrowserShim["IdleIntersectionObserver"] --> TestEnvironment["jsdom test environment"]
    TableProps --> FeatureCases["FEATURE_TABLE_CASES"]
    FeatureCases --> RenderTests["Markup and snapshot tests"]
    FeatureCases --> LayoutTests["Grid layout tests"]
    TableProps --> FeatureTables["Feature table components"]
    FeatureTables --> RenderTests
    FeatureTables --> LayoutTests
```

## Core Components

### `FeatureTableCase`

`FeatureTableCase` is the common render-test record:

- `name`: a human-readable table and state label, such as `PoliciesTable, loaded`.
- `element`: the table component rendered with one fixture state as a `ReactElement`.

The interface separates test-case identity from the rendered element. Consumers can iterate over the complete case list without knowing the individual table prop types.

### `IdleIntersectionObserver`

`IdleIntersectionObserver` is a minimal class-shaped browser API substitute for jsdom. Infinite-scroll table footers may construct an `IntersectionObserver`, but jsdom does not provide the API. This implementation:

- Accepts `observe`, `unobserve`, and `disconnect` calls without side effects.
- Returns an empty array from `takeRecords`.
- Never reports a sentinel as visible, so fixture rendering cannot trigger additional pages.

The observer is deliberately idle. It supports component initialization without simulating pagination or introducing asynchronous behavior into snapshots.

### `FIXTURE_SKELETON_ROWS`

`FIXTURE_SKELETON_ROWS` is set to `2` and is reused by loading states. A shared value keeps loading snapshots consistent across tables and makes the intended skeleton size explicit.

### `FeatureTableCase[]`

`FEATURE_TABLE_CASES` is the aggregate test matrix. It maps each state object to a rendered component and prefixes the state with the component name. The matrix covers nine table variants and their available states:

| Table | Available states |
| --- | --- |
| `PoliciesTable` | loaded, loading, empty |
| `ScriptsTable` | loaded, loading, empty |
| `ScriptSchedulesTable` | loaded, loading, empty |
| `ScriptExecutionsTable` | loaded, loading, empty |
| `KnowledgeBaseTableBody` | loaded, loading, empty |
| `LogsTableView` | loaded, loading, empty |
| `TenantsTableView` in multi-customer mode | loaded, empty |
| `SingleCustomerTenantsTableView` | loaded, empty |
| `DeviceSelector` | loaded, loading, empty |

The aggregate intentionally uses each table's own prop type through the `satisfies` checks on the state collections. This catches fixture drift when a table contract changes while preserving the narrow, useful row types inside the fixture data.

## Fixture Data Model

The module builds typed row collections before composing table props. Each collection includes both normal and edge-oriented values so the rendered tables cover common cell shapes.

### Policy Fixtures

`POLICIES` contains two policies:

- A critical, failing policy for disk encryption with Windows and macOS platforms, a severity label, and a device-count note.
- A low-severity, passing firewall policy with no platform restriction.

The loaded state enables platform display, row links, and a sticky header. The loading state uses two skeleton rows. The empty state supplies `No policies found.` to verify explicit empty messaging.

### Script Fixtures

`SCRIPTS` covers:

- A PowerShell script authored by a named user.
- A Bash script with no author and support for macOS and Linux.

The table is rendered with a sticky header in the loaded and loading states. A right-side count of `2 scripts` verifies auxiliary header content.

### Script Schedule Fixtures

`SCHEDULES` includes two scheduling modes:

- A daily cleanup with a formatted start date and time, supported on Windows and Linux, and targeted at fourteen devices.
- An on-connect inventory trigger for macOS with no scheduled time, no repeat value, and zero devices.

This pair exercises both a scheduled execution and an event-triggered schedule.

### Script Execution Fixtures

`EXECUTIONS` contains a successful manual execution and a failed AI-assisted execution. The failed row includes a `NO_ACK` failure reason but no result, while the successful row includes a result string.

The loaded props provide `renderSubRow`, which renders a result in a `pre` element only when the row has a result. This verifies conditional detail-row rendering without requiring a separate result fixture.

### Knowledge Base Fixtures

`KNOWLEDGE_BASE_ITEMS` mixes:

- A folder named `Onboarding`.
- A draft article named `Reset a password`, with a summary and an `identity` tag.

The loaded state supplies a route resolver, a total count, a sticky-header offset, and a footer slot. Loading and empty states retain the route resolver so the component receives a stable prop contract in every state.

### Log Fixtures

`LOGS` contains an informational Fleet event and an error from Tactical. The rows exercise:

- Status badges with different visual variants.
- Tool-source metadata.
- A device with and without an organization.
- Descriptions with and without details.

The loaded state enables filtering, facets, pagination, and route generation. The empty state uses the search term `nothing`, which verifies the no-results message while preserving the table header. This differs from the no-search onboarding path.

### Tenant Fixtures

Two tenant collections represent the two supported tenant views.

The multi-customer collection includes a Microsoft 365 tenant with two customers, user and license counts, and write access, plus a disconnected Google Workspace tenant with no customers. The single-customer collection uses the same providers but models one customer per tenant.

Both loaded states use:

- A deterministic `now` value of `2026-11-11T12:00:00Z`.
- Stable tenant route generation.
- A total count of two.
- A next-page flag and no-op load-more callback.
- A sticky-header offset.

Their empty states use a search term so the filtered-empty rendering path is covered.

### Device Fixtures

`DEVICES` includes an online desktop and an offline laptop. Both are managed, have distinct machine IDs, and have no nickname. The `DeviceSelector` states also verify selection-mode radio behavior, loading skeletons, and the absence of devices.

## State Construction

Each table fixture is an object with named state entries. The object is checked against the corresponding component prop type using TypeScript's `satisfies` operator.

```typescript
const SCRIPTS_TABLE = {
  loaded: { rows: SCRIPTS, stickyHeader: true },
  loading: { rows: [], isLoading: true, skeletonRows: FIXTURE_SKELETON_ROWS },
  empty: { rows: [] },
} satisfies Record<string, ScriptsTableProps>;
```

This pattern has three benefits:

1. State names remain available for test-case labels.
2. TypeScript validates every state against the table's public props.
3. The original object shape can be expanded into renderable cases without a second registry.

## Case Generation Flow

```mermaid
sequenceDiagram
    participant Test as Test suite
    participant Cases as FEATURE_TABLE_CASES
    participant Props as State fixture map
    participant Table as Feature table component
    participant Observer as IdleIntersectionObserver

    Test->>Cases: Iterate over test cases
    Cases->>Props: Read state name and typed props
    Cases->>Table: Render component with props
    Table->>Observer: Initialize infinite-scroll observation when needed
    Observer-->>Table: Remain idle
    Table-->>Test: Provide deterministic markup
```

The module creates cases eagerly when the module is evaluated. `Object.entries` preserves each state key and allows every table to use the same construction rule. The table component itself remains responsible for interpreting loading, empty, pagination, and row-rendering behavior.

## Determinism and Test Isolation

The fixtures avoid sources of nondeterminism:

- Dates are fixed through `NOW` and literal timestamp strings.
- The tenant tables receive `NOW` instead of reading the current clock.
- Event callbacks such as filtering and pagination use `noop`.
- Route functions derive paths only from stable row IDs.
- No fixture performs I/O or depends on a remote service.
- `IdleIntersectionObserver` prevents infinite-scroll work during rendering.

The result is a repeatable DOM for snapshots and layout tests, independent of the machine's time zone, current date, network state, or browser implementation.

## Dependency Relationships

Feature Tables Fixtures imports the table components and their row or prop types from neighboring feature areas inside `frontend-core`:

```mermaid
flowchart LR
    Fixtures["Feature Tables Fixtures"] --> Policy["PoliciesTable"]
    Fixtures --> Scripts["ScriptsTable"]
    Fixtures --> Schedules["ScriptSchedulesTable"]
    Fixtures --> Executions["ScriptExecutionsTable"]
    Fixtures --> Knowledge["KnowledgeBaseTableBody"]
    Fixtures --> Logs["LogsTableView"]
    Fixtures --> Tenants["TenantsTableView"]
    Fixtures --> SingleTenants["SingleCustomerTenantsTableView"]
    Fixtures --> Devices["DeviceSelector"]
    Fixtures --> React["ReactElement type"]
```

The module does not define table rendering, filtering, pagination, or layout behavior. It supplies the inputs that make those behaviors testable. Changes to a table's row or props interface should therefore be reflected here immediately; the `satisfies` checks are intended to expose incompatible changes during compilation.

## Usage in Tests

A test can consume the aggregate matrix and use the case name as the snapshot or parameterized-test label:

```typescript
for (const testCase of FEATURE_TABLE_CASES) {
  render(testCase.element);
  expect(testCase.element).toBeDefined();
}
```

In practice, the test harness can render the element into the DOM and assert its markup or grid behavior. The fixture module does not prescribe the assertion library or test runner; it only standardizes the input matrix.

## Maintenance Guidelines

When extending the module:

1. Add or update the typed row collection before changing the state map.
2. Include representative values for both populated and optional fields.
3. Keep loading states empty except for loading metadata and skeleton configuration.
4. Use stable IDs and route functions derived from those IDs.
5. Use fixed timestamps and pass explicit `now` values where a component supports them.
6. Keep callbacks side-effect free unless a test specifically needs a callback interaction.
7. Add the state map to `FEATURE_TABLE_CASES` so markup and layout tests receive it.
8. Preserve the `satisfies` check so prop-contract changes fail at compile time.

## Summary

Feature Tables Fixtures is the shared deterministic test boundary for frontend feature tables. Its typed row data, state-specific prop maps, browser shim, and aggregate case list let multiple test suites validate the same table configurations. The module covers populated, loading, empty, filtered-empty, paginated, linked, and conditional-detail scenarios without relying on time, browser APIs, or external services.
