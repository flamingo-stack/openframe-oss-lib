# Github Releases Manager

The Github Releases Manager is a client-side React component for editing an ordered list of GitHub release links. It provides a feature-specific configuration around the shared `ArrayEntryManager` component, including release-oriented labels, a URL placeholder, an empty state, an add action, and an external-link icon.

The module is part of the `@flamingo-stack/openframe-frontend-core` package and is located at `openframe-frontend-core/src/components/features/github-releases-manager.tsx`.

## Purpose and Scope

The Github Releases Manager is responsible for presenting and updating release-link entries. It does not fetch releases from GitHub, validate URLs, persist data, or call a GitHub API. Instead, it receives the current entries and an update callback from its parent and delegates list editing to `ArrayEntryManager`.

Each entry has the following shape:

- `github_release_url`: Required string containing the full GitHub release URL.
- `display_order`: Optional number that can represent the entry's ordering metadata.

The component keeps the data flow controlled by the parent. Any edit is reported through `onChange`; the manager itself does not maintain a separate release list state.

## Architecture Overview

```mermaid
flowchart LR
    Parent["Parent Configuration Form"] -->|"releases and onChange"| Manager["Github Releases Manager"]
    Manager -->|"configured props"| ArrayEntry["ArrayEntryManager"]
    ArrayEntry -->|"edited release list"| Manager
    Manager -->|"onChange(updated releases)"| Parent
    ArrayEntry -->|"user opens link"| GitHub["GitHub Release URL"]
```

The module has three relevant layers:

1. **Parent configuration form** — Owns the release list and decides how updates are stored or submitted.
2. **Github Releases Manager** — Supplies domain-specific configuration and the `GitHubReleaseLink` data contract.
3. **ArrayEntryManager** — Provides the reusable array-entry editing interface. Its implementation is outside the supplied component code, so this module documents only the contract visible at the integration point.

## Public Data Contract

### `GitHubReleaseLink`

`GitHubReleaseLink` is an exported TypeScript interface:

```typescript
export interface GitHubReleaseLink {
  github_release_url: string;
  display_order?: number;
}
```

The URL field is intentionally a string rather than a parsed URL object. Consumers should provide a complete release URL, such as a tag-specific URL:

```text
https://github.com/org/repo/releases/tag/v2.0.0
```

The optional `display_order` field is preserved as part of each entry's data shape. Ordering behavior is delegated to the shared array manager and the parent integration; this component does not sort or normalize entries itself.

### `GitHubReleasesManagerProps`

The component accepts the following props:

```typescript
interface GitHubReleasesManagerProps {
  releases: GitHubReleaseLink[];
  onChange: (releases: GitHubReleaseLink[]) => void;
  className?: string;
}
```

| Prop | Type | Required | Description |
| --- | --- | --- | --- |
| `releases` | `GitHubReleaseLink[]` | Yes | Current release-link entries displayed by the manager. |
| `onChange` | `(releases: GitHubReleaseLink[]) => void` | Yes | Callback invoked when the edited list changes. |
| `className` | `string` | No | Additional CSS class names passed to the shared manager. Defaults to an empty string. |

`GitHubReleasesManagerProps` is not exported from the supplied file. It is therefore primarily an implementation and type-checking contract for consumers in the same package rather than a separately published type surface.

## Component Configuration

The component renders `ArrayEntryManager` with the following fixed configuration:

| Configuration | Value | Role |
| --- | --- | --- |
| `title` | `GitHub Releases` | Names the editor section. |
| `items` | `releases` | Supplies the controlled list. |
| `onChange` | `onChange` | Propagates list changes to the parent. |
| `fieldKey` | `github_release_url` | Identifies the editable URL field on each entry. |
| `placeholder` | `https://github.com/org/repo/releases/tag/v2.0.0` | Shows the expected full release URL format. |
| `emptyMessage` | `No GitHub releases linked. Click "Add Release" to link releases.` | Explains the empty state and next action. |
| `addButtonText` | `Add Release` | Labels the entry-creation action. |
| `icon` | `ExternalLink` | Visually identifies external release links. |
| `className` | `className` | Passes through caller-provided styling. |

The `ExternalLink` icon comes from `lucide-react`. The component assigns it the classes `h-5 w-5 text-ods-text-secondary`, giving the icon a fixed size and secondary text color.

## Data Flow

The list follows a controlled-component pattern. The parent supplies the source of truth, while the shared array manager produces edited values.

```mermaid
sequenceDiagram
    participant Parent as Parent Form
    participant Manager as Github Releases Manager
    participant Entries as ArrayEntryManager
    participant User as Editor
    Parent->>Manager: Pass releases and onChange
    Manager->>Entries: Pass items, fieldKey, labels, and callback
    Entries-->>User: Render release list editor
    User->>Entries: Add or edit release URL
    Entries->>Manager: Call callback with updated list
    Manager->>Parent: Call onChange(updated releases)
    Parent->>Manager: Re-render with updated releases
```

This flow means that the component does not need an internal synchronization effect. A parent that ignores `onChange` will leave the displayed list unchanged on the next render, while a parent that stores the new list can make the edit persistent within its own lifecycle.

## Rendering and Interaction Behavior

### Initial Rendering

On render, the manager passes the supplied `releases` array to `ArrayEntryManager`. An empty array is supported and is paired with the configured empty-state message. The component applies an empty string when `className` is omitted.

### Adding an Entry

The shared editor exposes an action labeled `Add Release`. The new entry is expected to use the configured field key, `github_release_url`. The resulting array is returned through the callback supplied by the parent.

### Editing an Entry

The URL field is identified by `github_release_url`. The placeholder communicates that a complete GitHub release URL is expected. The Github Releases Manager does not add client-side URL parsing or validation in the supplied implementation.

### Removing or Reordering Entries

The component delegates all array-entry operations to `ArrayEntryManager`. If the shared manager supports removal or reordering, those operations are represented as updated arrays delivered through `onChange`. The optional `display_order` field remains available for integrations that need explicit ordering metadata.

### Styling

The optional `className` prop is passed directly to the shared manager. The module does not define its own layout, spacing, or responsive behavior beyond the styling applied to the `ExternalLink` icon.

## Component Interaction Model

```mermaid
flowchart TD
    Start["Parent renders release configuration"] --> Props["Read releases and callback"]
    Props --> Render["Render configured array editor"]
    Render --> Decision{{"Are release entries present?"}}
    Decision -->|"Yes"| List["Display release entries"]
    Decision -->|"No"| Empty["Display empty message"]
    List --> Edit["User edits release list"]
    Empty --> Add["User selects Add Release"]
    Add --> Edit
    Edit --> Notify["Emit updated GitHubReleaseLink array"]
    Notify --> Store["Parent updates its source of truth"]
    Store --> Start
```

## Integration Example

A parent component can use the manager as a controlled field:

```tsx
import { useState } from 'react';
import {
  GitHubReleasesManager,
  type GitHubReleaseLink,
} from '@flamingo-stack/openframe-frontend-core';

export function ReleaseLinksField() {
  const [releases, setReleases] = useState<GitHubReleaseLink[]>([]);

  return (
    <GitHubReleasesManager
      releases={releases}
      onChange={setReleases}
      className="release-links"
    />
  );
}
```

The example keeps the list in local React state. An application form can instead connect `onChange` to form state, a reducer, or another persistence boundary.

## Validation and Persistence Boundaries

The supplied module establishes presentation metadata, not business validation. Consumers that require stronger guarantees should validate before persistence or submission, including:

- Whether the value is an absolute HTTPS URL.
- Whether the host is an approved GitHub host.
- Whether the path identifies a release or tag.
- Whether duplicate URLs are allowed.
- Whether `display_order` must be unique and contiguous.

The module also does not perform network access. Release availability, permissions, and URL reachability must be handled by the consuming application or its backend.

## Dependency Boundaries

The direct dependencies visible in the supplied file are:

- `lucide-react` for the `ExternalLink` icon.
- `./array-entry-manager` for the reusable list-entry editor.
- React client-component behavior through the `'use client'` directive.

The `'use client'` directive means this component is intended for a client-rendered React boundary. It can receive serializable release data and a callback from a client-side parent, but a server component cannot pass a function directly across a server-to-client boundary without an appropriate client wrapper.

## Accessibility and UX Considerations

The component supplies descriptive visible text for the section, empty state, and add action through `ArrayEntryManager`. The external-link icon is supplementary visual context and should remain paired with the text labels supplied by the shared editor. Accessibility details for individual controls, keyboard interaction, focus handling, and error presentation are owned by `ArrayEntryManager` and are not defined in the supplied Github Releases Manager file.

## Testing Considerations

Tests for integrations using this module should verify:

1. The current release list is passed to the manager.
2. `onChange` receives the updated array without being replaced by an internal state layer.
3. The empty state contains the configured add action text.
4. The URL field uses `github_release_url` and the documented release URL placeholder.
5. A caller-provided `className` is preserved.
6. Release data with and without `display_order` is accepted by TypeScript consumers.

Tests that target URL policy, persistence, or GitHub API behavior belong to the consuming application because those concerns are outside this module.

## Source Reference

The implementation is available in the repository source file: [Github Releases Manager source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/github-releases-manager.tsx).
