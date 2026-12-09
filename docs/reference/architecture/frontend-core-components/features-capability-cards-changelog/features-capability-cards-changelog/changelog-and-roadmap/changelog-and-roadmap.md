# Changelog And Roadmap

Changelog And Roadmap provides controlled editors for release-note entries and ClickUp roadmap task links. It covers `ChangelogManager`, `ChangelogSectionsManager`, `ClickUpTasksManager`, and their public contracts.

## Changelog Editing

`ChangelogManager` receives a `ChangelogEntry[]` and emits replacement arrays through `onChange`. It adds blank entries, expands new rows, edits titles and descriptions, removes entries, and maintains expanded-row indices after deletion. `expandAll` applies on mount and when enrichment adds entries. Optional `tagOptions` add a select and header badge; optional `showVisibilityToggle` manages public and internal visibility, treating missing visibility as public.

`ChangelogSectionsManager` composes four independent managers: Features Added, Bugs Fixed, Improvements, and Breaking Changes. Each category has its own array and callback, so the host remains responsible for persistence and release-model mapping.

```mermaid
flowchart TD
    Host["Release Editor"] --> Sections["Changelog Sections Manager"]
    Sections --> Features["Features Added"]
    Sections --> Bugs["Bugs Fixed"]
    Sections --> Improvements["Improvements"]
    Sections --> Breaking["Breaking Changes"]
    Features --> Manager["Controlled Changelog Manager"]
    Bugs --> Manager
    Improvements --> Manager
    Breaking --> Manager
    Manager --> Host
```

## Roadmap Tasks

`ClickUpTasksManager` adapts `ArrayEntryManager` for `ClickUpTaskLink`, which stores `clickup_task_id` and optional `display_order`. It supplies roadmap-specific labels, empty state, placeholder, and lightbulb icon. `renderLabel` lets the host show hydrated task title or status while retaining the bare ID as the persisted value.

## Boundaries And Integration

These components do not fetch or persist release data, call ClickUp, validate server-side rules, or perform enrichment. Treat them as controlled UI: update parent state in every callback and pass the resulting arrays back on the next render. Use stable tag values, keep task IDs in `clickup_task_id`, and preserve the separate callbacks when adding categories.

Source files: [changelog-manager.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/changelog-manager.tsx), [changelog-sections-manager.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/changelog-sections-manager.tsx), and [clickup-tasks-manager.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/clickup-tasks-manager.tsx).
