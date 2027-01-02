# Clickup Tasks Manager

The Clickup Tasks Manager is a client-side React feature component for editing a list of ClickUp roadmap-task references. It stores each reference as a compact task-link object, delegates collection editing to `ArrayEntryManager`, and reports the complete updated list to its host through an `onChange` callback.

Source: [Clickup Tasks Manager source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/clickup-tasks-manager.tsx)

## Purpose and Scope

Clickup Tasks Manager provides the presentation and configuration layer for a repeatable ClickUp task-link field. It is responsible for:

- Rendering a titled list editor for linked ClickUp tasks.
- Representing a task by its ClickUp task ID.
- Providing an add-task affordance and an empty-state message.
- Passing optional row-label rendering to the underlying list editor.
- Forwarding list changes to the owning form or feature.

It does not fetch ClickUp task metadata, validate task IDs, persist data, reorder items itself, or call a ClickUp API. A host can use `renderLabel` to hydrate a bare task ID with a title or status from a separate mirror or data source.

## Module Context

The component is part of the frontend feature-component library, within the capability-and-cards area. Its direct implementation is intentionally small: domain-specific labels and the task-ID field name are configured here, while generic repeated-entry behavior is supplied by `ArrayEntryManager`.

```mermaid
flowchart LR
    HostForm["Host form or feature"] -->|"tasks and onChange"| Manager["Clickup Tasks Manager"]
    Manager -->|"configured items editor"| ArrayEntry["ArrayEntryManager"]
    ArrayEntry -->|"updated ClickUpTaskLink list"| Manager
    Manager -->|"onChange(updated list)"| HostForm
    HostForm -->|"optional row label"| LabelRenderer["renderLabel"]
    LabelRenderer --> ArrayEntry
```

## Public Data Model

### ClickUpTaskLink

`ClickUpTaskLink` is the persisted or transport-oriented shape for one linked task:

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `clickup_task_id` | `string` | Yes | The ClickUp task identifier. The component treats it as a bare ID, not as a URL or a hydrated task object. |
| `display_order` | `number` | No | An optional ordering value retained in the item model. The component does not calculate or normalize it directly. |

The field name uses `clickup_task_id` because that is the key supplied to `ArrayEntryManager` through `fieldKey`.

### ClickUpTasksManagerProps

The component accepts the following props:

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `tasks` | `ClickUpTaskLink[]` | None | The current controlled list of task links. |
| `onChange` | `(tasks: ClickUpTaskLink[]) => void` | None | Callback receiving the next list after an edit. |
| `title` | `ReactNode` | `ClickUp Roadmap Tasks` | Heading content for the editor. A `ReactNode` allows badges or other composed content, not only plain text. |
| `className` | `string` | Empty string | Additional styling class names forwarded to the list editor. |
| `renderLabel` | `(item: ClickUpTaskLink, index: number) => ReactNode` | Undefined | Optional per-row label renderer forwarded to `ArrayEntryManager`. |

`ClickUpTasksManagerProps` is declared in the module without an `export` modifier. It defines the component contract inside the implementation module; consumers generally interact with the inferred component props through the exported component.

## Component Architecture

The implementation has three layers:

1. **Clickup Tasks Manager** supplies ClickUp-specific configuration.
2. **ArrayEntryManager** supplies generic repeated-item editing behavior.
3. **Host state** owns the authoritative `tasks` array and decides how to persist or synchronize updates.

```mermaid
classDiagram
    class ClickUpTaskLink {
        +string clickup_task_id
        +number display_order
    }
    class ClickUpTasksManager {
        +ClickUpTaskLink[] tasks
        +onChange(tasks)
        +ReactNode title
        +string className
        +renderLabel(item, index)
    }
    class ArrayEntryManager {
        +ReactNode title
        +items
        +onChange
        +string fieldKey
        +string placeholder
        +string emptyMessage
        +string addButtonText
        +ReactNode icon
        +string className
        +renderLabel
    }
    ClickUpTasksManager --> ClickUpTaskLink : edits
    ClickUpTasksManager --> ArrayEntryManager : configures
```

## Rendering Configuration

Clickup Tasks Manager renders `ArrayEntryManager` with these fixed values:

| Configuration | Value | Effect |
| --- | --- | --- |
| `fieldKey` | `clickup_task_id` | Identifies the editable task-ID field in each row. |
| `placeholder` | `Task ID (e.g., 86cq2uabk)` | Guides entry of a ClickUp task ID. |
| `emptyMessage` | `No ClickUp tasks linked. Click "Add Task" to link roadmap items.` | Explains the empty state and the next action. |
| `addButtonText` | `Add Task` | Labels the add-row action. |
| `icon` | `Lightbulb` with `h-5 w-5 text-ods-text-secondary` | Gives the manager a roadmap-oriented visual marker. |
| `className` | Caller-provided value | Allows the host to add layout or styling classes. |
| `renderLabel` | Caller-provided callback | Allows task rows to display hydrated metadata. |

The `Lightbulb` icon is imported from `lucide-react`. `ReactNode` is used for the title and row-label extension points, and the module is marked `'use client'`, so the component is intended for a client-rendered React boundary.

## State and Data Flow

The manager is controlled rather than stateful. It does not create a local copy of `tasks`; the caller owns the array and must provide the next value back through the `tasks` prop after handling `onChange`.

```mermaid
sequenceDiagram
    participant Host as Host form
    participant Manager as Clickup Tasks Manager
    participant Editor as ArrayEntryManager
    Host->>Manager: Render tasks
    Manager->>Editor: Pass tasks and ClickUp configuration
    Host->>Editor: User adds or edits a task row
    Editor-->>Manager: Produce updated item list
    Manager-->>Host: Call onChange(updated tasks)
    Host->>Manager: Re-render with updated tasks
```

The expected controlled-flow pattern is:

```tsx
const [tasks, setTasks] = useState<ClickUpTaskLink[]>([]);

<ClickUpTasksManager
  tasks={tasks}
  onChange={setTasks}
/>
```

The host may add persistence, validation, synchronization, or task metadata resolution around this flow. Those responsibilities are outside this module.

## Row Labels and Task Metadata

The stored item contains only the task ID and optional display order. When a host has a mirror containing task titles or statuses, it can supply `renderLabel` to render richer row content without changing the persisted shape.

```tsx
<ClickUpTasksManager
  tasks={tasks}
  onChange={setTasks}
  renderLabel={(task, index) => (
    <span>
      {index + 1}. {task.clickup_task_id}
    </span>
  )}
/>
```

The example demonstrates the callback contract. A production host can resolve the ID against data already in its state or cache. The manager itself does not perform that lookup.

## User Interaction Flow

```mermaid
flowchart TD
    Start["Manager renders"] --> HasTasks{{"Existing tasks?"}}
    HasTasks -->|"No"| Empty["Show empty message"]
    Empty --> Add["User selects Add Task"]
    HasTasks -->|"Yes"| Rows["Show task rows"]
    Rows --> Edit["User edits or manages a row"]
    Add --> Update["ArrayEntryManager creates updated list"]
    Edit --> Update
    Update --> Notify["Clickup Tasks Manager calls onChange"]
    Notify --> Host["Host updates controlled state"]
    Host --> Start
```

The exact row controls and mutation semantics are provided by `ArrayEntryManager`. This module only establishes the domain field key, copy, icon, and callback passthrough.

## Integration Guidance

### Controlled Usage

Always treat `tasks` as the source of truth. The host should pass the callback directly to its state setter or wrap it when it needs validation or persistence.

```tsx
function RoadmapEditor() {
  const [tasks, setTasks] = useState<ClickUpTaskLink[]>([
    { clickup_task_id: '86cq2uabk', display_order: 0 },
  ]);

  return (
    <ClickUpTasksManager
      tasks={tasks}
      onChange={(nextTasks) => {
        setTasks(nextTasks);
      }}
      title="Roadmap Tasks"
    />
  );
}
```

### Custom Presentation

Use `title` when the host needs a badge or composed heading, and use `className` when the manager must participate in a host-specific layout. These values are forwarded rather than interpreted by the manager.

### External Validation

Because the component accepts arbitrary strings for `clickup_task_id`, validation belongs in the host or in the shared entry editor. A host that requires non-empty, organization-specific, or server-confirmed IDs should validate before persisting the result.

## Behavioral Constraints

- The component is client-only because the module begins with `'use client'`.
- The task list is controlled by the caller; no internal task state is maintained here.
- The component stores IDs, not full ClickUp task records.
- `display_order` is part of the item shape but is not assigned or recalculated in this module.
- `renderLabel` is optional and is passed through unchanged, including the row index.
- The default title is `ClickUp Roadmap Tasks`.
- The empty state directs users to the `Add Task` action.
- No ClickUp credentials, network requests, URL construction, or API error handling appear in this implementation.

## Testing Considerations

Tests or host-level verification should cover:

1. Rendering with an empty task list and the configured empty-state copy.
2. Rendering with one or more task IDs.
3. Forwarding the default and custom title.
4. Forwarding `className` to the generic editor.
5. Calling `onChange` with the list produced by the underlying editor.
6. Invoking `renderLabel` with each task and its zero-based index.
7. Preserving optional `display_order` values when rows are passed through.
8. Confirming that the component does not attempt network access or task hydration by itself.

## Maintenance Notes

Changes to the generic editing behavior should be made in `ArrayEntryManager` rather than duplicated here. Changes to ClickUp-specific wording, the task field key, or roadmap icon belong in Clickup Tasks Manager. Any change to `ClickUpTaskLink` can affect persisted form data and consumers that depend on the `clickup_task_id` field, so it should be reviewed as a data-contract change.
