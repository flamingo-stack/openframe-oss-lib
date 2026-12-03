# Ticket Status Config List

`TicketStatusConfigList` is a generic reorderable list for ticket-status and similar configuration rows. It composes the shared sortable list, desktop drag and keyboard affordances, touch move buttons, row rendering, and loading skeletons.

## Responsibilities

- Require only an `id` on each generic item.
- Delegate row presentation to `renderRow`.
- Provide drag-handle props, active-drag state, and touch move controls.
- Emit source and destination indexes through `onReorder`.
- Render inert sortable skeleton rows when loading with no items.
- Preserve existing rows during incremental loading.

Consumers should pass `getItemLabel` when row names are available so touch controls and live regions can announce meaningful labels.

## Source

[Ticket Status Config List Source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/ticket-status-config-list/ticket-status-config-list.tsx)
