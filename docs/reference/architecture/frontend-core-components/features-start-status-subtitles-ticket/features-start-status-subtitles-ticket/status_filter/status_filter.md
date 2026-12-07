# Status Filter

`StatusFilterComponent` is a controlled row of single-select filter buttons. It supports a built-in All option, disabled-but-visible values, optional counts, custom labels, and loading states that preserve the loaded row's geometry.

## Responsibilities

- Render the selected value with the accent button variant.
- Remove `all` from supplied options and render the All control once.
- Invoke `onStatusChange` with the selected value.
- Keep unavailable values visible through `disabledValues`.
- Use loading-scope and explicit loading signals to render inert skeletons.
- Preserve labels and wrapping while counts are pending.

## Source

[Status Filter Component Source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/status-filter-component.tsx)
