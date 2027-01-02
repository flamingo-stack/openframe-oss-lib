# Icons And Visuals

The Icons And Visuals sub-module resolves generated and Lucide icons by name without importing every icon into the page bundle. It also supplies platform marks, brand/design fallbacks, and the curated slash-command picker options.

```mermaid
flowchart LR
    name["Icon Name or Reference"] --> lookup["Name Set Lookup"]
    lookup --> generated["Generated Icon Loader"]
    lookup --> lucide["Lucide Loader"]
    generated --> cache["Shared Cache"]
    lucide --> cache
    cache --> component["Stable Icon Component"]
```

`IconRef` is serializable data describing a generated export or Lucide name plus size and mark colors. `iconOf` memoizes resolved references, `NamedIcon` renders data-driven icons, and `PlatformMark` applies the platform mark convention with a house-mark fallback. `resolveIcon` always returns a design or brand fallback; `findIcon` can return null.

Server-rendered SVG is preserved during hydration. Browser-only loads render a fixed-size placeholder, deduplicate in-flight requests, notify subscribers on completion, and retry failed icon loads after a delay. `ICON_OPTIONS` is a curated picker list, not the complete icon catalog.

## Related Generated Reference

See [Icons And Visuals Reference](../../icons_and_visuals.md).
