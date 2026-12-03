# Capability Explorer

The Capability Explorer presents host-supplied product jobs as a responsive, accessible capability surface. It is implemented by `CapabilityExplorer` and its contracts `CapabilityExplorerItem`, `CapabilityExampleParty`, `CapabilityExplorerLabels`, and `CapabilityExplorerProps`.

## Responsibilities

The component owns responsive presentation, selection semantics, keyboard navigation, examples, highlights, product-screen placement, and loading skeletons. The host owns data fetching, URL or hash state, anchors, labels, avatars, and the `renderScreen` callback.

```mermaid
flowchart LR
    Host["Host State and Content"] --> Explorer["Capability Explorer"]
    Explorer --> Wide["Desktop Tablist and Panel"]
    Explorer --> Compact["Mobile Snap Carousel"]
    Explorer --> Screen["Host Rendered Screen"]
    Explorer --> Skeleton["Responsive Skeleton"]
```

## Data Contracts

`CapabilityExplorerItem` contains a stable `id`, title, icon name, introduction, optional highlights, caption, badge, example, and footer. Only the first three highlights render. An example contains request and outcome strings plus optional requester and responder overrides.

`CapabilityExplorerLabels` supplies the capability-list label, requester and responder names and notes, and carousel control labels. `CapabilityExampleParty` supplies a name, note, and host-owned mark. `CapabilityExplorerProps` combines these contracts with controlled `activeId`, `onActiveChange`, and `renderScreen` behavior.

## Responsive Behavior

At the content-large breakpoint, the component renders a vertical tablist beside one fixed-height panel. Arrow Up, Arrow Down, Home, and End implement roving focus. The active tab controls a panel through `aria-controls` and `aria-labelledby`; `capabilityTabId(id)` deliberately appends `-tab` so host anchors can continue to use the capability ID.

Below that breakpoint, items render as equal-height snap-carousel cards. The screen callback receives `compact: true`; the desktop panel receives `compact: false`. An unknown breakpoint renders a skeleton first to avoid layout switching during measurement.

## Loading And Empty States

Loading comes from the explicit `loading` prop or the enclosing loading scope. The skeleton mirrors the desktop panel and compact card geometry, uses the requested `skeletonCount`, and avoids duplicate loading announcements when nested. An empty item list renders nothing.

## Integration Notes

- Keep item IDs stable and synchronize `activeId` in the host.
- Provide a screen renderer for every item.
- Supply localized labels and host-owned requester and responder marks.
- Provide host anchors separately; the explorer does not claim the item ID for navigation.

Source: [Capability Explorer implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/capability-explorer.tsx)
