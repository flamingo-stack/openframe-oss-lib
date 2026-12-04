# Features Scripts

The Features Scripts module provides the reusable frontend building blocks for managing scripts, scheduling script runs, and presenting execution history in OpenFrame. It is part of the `openframe-frontend-core` package published by the OpenFrame OSS Library and is designed as a presentational layer: host pages supply data, form context, search behavior, navigation, and persistence while this module supplies consistent types, controls, tables, loading states, and responsive layouts.

The module source is under [`openframe-frontend-core/src/components/features/scripts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/scripts).

## Purpose and Scope

Features Scripts covers three related workflows:

- **Script library**: display scripts, their shell type, supported operating systems, author, actions, and navigation.
- **Script scheduling**: collect a schedule definition, choose and order scripts, configure timing and offline behavior, and present saved schedules.
- **Execution history**: display dispatched runs with status, timestamp, device, initiator, source, result, and a link to execution details.

The module does not own API calls, server-side filtering, persistence, route construction, or the parent page's form lifecycle. Those responsibilities remain with the host application through view-model rows, render slots, React Hook Form context, and callback props.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host page"] --> Types["Schedule form types"]
    Host --> Form["Schedule form fields"]
    Host --> Tables["Script and schedule tables"]
    Host --> Search["Script search render slot"]
    Types --> Form
    Search --> ScriptField["Schedule script search field"]
    Form --> Timing["Timing and interval controls"]
    Form --> Ordered["Ordered scheduled scripts"]
    Tables --> Library["Scripts table"]
    Tables --> Schedules["Schedules table"]
    Tables --> Executions["Execution history table"]
    Status["Execution status presentation"] --> Executions
    Shell["Shell badge"] --> Library
    Layout["Shared data table layout"] --> Tables
```

## Module Areas

### Schedule Form

The schedule form is composed from typed values, field groups, timing controls, script search, and an ordered script list. The form reads `ScheduleFormData` from React Hook Form context, allowing a host page to own validation and submission while the reusable fields maintain the interaction details. The form supports date-time and device-online triggers, account or device-local time references, recurrence, offline behavior, platform selection, script arguments, environment variables, and script ordering.

See [Schedule Form](features_scripts/schedule_form.md) for the detailed data model and interaction flow.

### Script and Schedule Tables

The table components adapt host-owned view models to the shared `DataTable` system. They support card and grid layouts, configurable columns, hidden columns, row links, optional row actions, responsive visibility, loading skeletons, empty states, and optional sub-rows for execution output.

See [Script Tables](features_scripts/script_tables.md) for the library, schedule, and execution-history table contracts.

### Status and Shell Presentation

`ScriptExecutionStatusPresentation` provides an exhaustive mapping from execution status to human-readable label, visual variant, and in-flight behavior. `ScriptShellBadge` resolves a shell identifier to its icon and label and has a loading representation for skeleton rows. These helpers keep table cells and host pages from duplicating presentation rules.

## Key Data Flow

```mermaid
sequenceDiagram
    participant Host as "Host page"
    participant Form as "Schedule form"
    participant Search as "Script search slot"
    participant List as "Ordered script list"
    participant Submit as "Host submit handler"

    Host->>Form: Provide React Hook Form context
    Form->>Search: Render search field props
    Search-->>Form: Return selected script row
    Form->>List: Seed or update script card
    List-->>Form: Return ordered script rows
    Form-->>Host: Keep ScheduleFormData current
    Host->>Submit: Validate and persist form values
```

## Design Invariants

- **The host owns data access.** Search is explicitly server-side or fixture-provided through `renderScriptSearch`; the reusable autocomplete does not filter its own options.
- **Schedule order is behavior.** The order of `scripts` is the execution order, and duplicate script identifiers are valid. Field-array keys therefore use stable field IDs rather than script IDs.
- **Form values preserve editing intent.** Empty interval inputs use `null`, stored cadence and start values are carried separately, and secret environment values can remain `null` because the server masks them.
- **Timing controls distinguish display state from parsed state.** The interval input preserves the raw text while focused, but updates the form with parsed values so Enter submission cannot save stale data.
- **Loading uses the real cells.** Tables create placeholder rows and render them through the same cells used for loaded data, preventing layout shifts and keeping skeletons representative.
- **Status handling is compile-time exhaustive.** Adding a backend status requires updating the presentation map rather than silently falling back to a generic tag.
- **Responsive layouts are data-driven.** Shared column definitions describe card widths, grid sizes, minimum sizes, visibility, filtering, sorting, and action-column behavior.

## Integration Guidance

A host integrating Features Scripts should:

1. Map API results into the row interfaces for scripts, schedules, and executions.
2. Provide stable `href` values when rows should navigate to detail pages.
3. Pass `isLoading` or use the shared loading scope while data is being fetched.
4. Keep search and persistence outside the reusable fields and connect them through callbacks and render slots.
5. Place schedule fields inside a React Hook Form provider typed with `ScheduleFormData`.
6. Treat validation and backend capability checks as host responsibilities, especially for timing combinations that the UI intentionally allows the API to reject.

## Published Package Context

Features Scripts is part of the `@flamingo-stack/openframe-frontend-core` package, published at version `0.0.108` by this repository. The package is consumed by OpenFrame frontend applications; its components are intended to be embedded rather than run as a standalone page.

## Source Navigation

The source files documented here are in the repository's `openframe-frontend-core/src/components/features/scripts` directory. The child documentation pages above are generated for the schedule-form and table portions of this module; no links are provided for unrelated modules whose files were not generated in this run.
