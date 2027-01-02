# Share Bar

The Share Bar is a client-side frontend component for sharing the canonical address of a public page. It presents the social networks configured by the page host, a copy-link action, and an optional page feed link in one compact row.

The component is defined in [`openframe-frontend-core/src/components/features/share-bar.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/share-bar.tsx). It is intended for public content such as blog posts, security stories, and CVE pages.

## Purpose And Scope

The Share Bar provides a consistent sharing surface while keeping page-specific configuration outside the component. Its responsibilities are to:

- Render the supplied social networks through the shared `SocialIconRow` presentation component.
- Build a share URL from the current page address and the supplied title.
- Open network-specific share forms in a new tab.
- Copy the canonical page address to the clipboard.
- Optionally append the page's feed action to the row.
- Reserve its layout and make its controls inert while the surrounding loading scope is active.

The component deliberately shares only the page origin and pathname. Query parameters and hash fragments are excluded so campaign attribution, partner codes, and a reader's scroll position are not propagated to another person.

## Component Overview

`ShareBar` is a React client component. It receives page-sharing data through `ShareBarProps`, derives its action links during render, and delegates visual icon-row behavior to `SocialIconRow`.

```mermaid
flowchart LR
    Page["Public page"] --> ShareBar["Share Bar"]
    ShareBar --> PageShare["PageShare configuration"]
    ShareBar --> Address["Current origin and pathname"]
    ShareBar --> ShareUrl["Network share URL"]
    ShareBar --> Copy["Clipboard action"]
    ShareBar --> Feed["Optional feed link"]
    ShareBar --> IconRow["SocialIconRow"]
```

## Public API

### `ShareBarProps`

`ShareBarProps` extends the shared `PageShare` type and adds the following component-specific properties:

| Property | Type | Purpose |
| --- | --- | --- |
| `title` | `string` | The page title included in a network's shared message. |
| `className` | `string`, optional | Additional classes applied to the outer flex container. |
| `networks` | From `PageShare` | Network definitions used to construct share actions. Each definition supplies a platform, display name, and URL pattern. |
| `feed` | From `PageShare`, optional in behavior | An already-constructed feed link that is appended after the network and copy actions when present. |

The component consumes the following network fields from each entry in `networks`:

- `platform`: The platform identifier used by `SocialIconRow`.
- `name`: Human-readable network name used to create the accessible action label.
- `urlPattern`: The network-specific template passed to `shareFormUrl`.

The exact shape of `PageShare` and `SocialIconLink` remains owned by the shared social-platform utilities. The Share Bar only relies on the fields needed to construct the row.

## Rendering Structure

The rendered structure has three layers:

1. An outer `div` establishes a horizontal flex layout and applies caller-provided classes.
2. A responsive `Share` label is visible from the medium breakpoint onward.
3. `SocialIconRow` renders the compact set of network, copy, and optional feed links.

The row uses design-token-based spacing classes. The `compact` property is passed to `SocialIconRow` so the Share Bar remains suitable for embedding alongside page metadata or other actions.

```mermaid
flowchart TD
    Container["Outer flex container"] --> Label["Responsive Share label"]
    Container --> SocialIconRow["Compact SocialIconRow"]
    SocialIconRow --> NetworkLinks["Configured network links"]
    SocialIconRow --> CopyLink["Copy link"]
    SocialIconRow --> FeedLink["Optional feed link"]
```

## Canonical Address Selection

The `pageAddress` helper reads the browser location when a share action is clicked:

```typescript
const pageAddress = () => `${window.location.origin}${window.location.pathname}`;
```

This produces a URL with:

- The current origin, including the active protocol and host.
- The current pathname.

It intentionally omits:

- The query string, which may contain campaign tags or partner-specific identifiers.
- The hash, which may identify a location that is meaningful only to the current reader.

Because the helper reads `window` at action time rather than module-load time, a page that changes its address before the user clicks a control shares its latest origin and pathname.

## Action Construction

The `links` array is assembled in a stable user-facing order:

1. One action for every configured network.
2. The copy-link action.
3. The optional feed action, if `feed` is truthy.

Each network action creates a new-tab navigation callback. The callback calls `shareFormUrl` with the configured `urlPattern`, the canonical page address, and the page title. The resulting URL is passed to `executeNewTabNavigation` together with the chat runtime.

The copy action calls `useCopyToClipboard` with the same canonical address. Its configured success notification uses the title `Link copied` and an empty description.

```mermaid
sequenceDiagram
    participant Reader
    participant ShareBar
    participant Browser
    participant ShareForm
    participant Clipboard

    Reader->>ShareBar: Select a social network
    ShareBar->>Browser: Read current origin and pathname
    ShareBar->>ShareForm: Build URL from pattern, address, and title
    ShareBar->>Browser: Navigate to share form in a new tab

    Reader->>ShareBar: Select Copy link
    ShareBar->>Browser: Read current origin and pathname
    ShareBar->>Clipboard: Copy canonical address
    Clipboard-->>ShareBar: Copy result
    ShareBar-->>Reader: Show Link copied notification on success
```

## Social Network Sharing

Network definitions are supplied by the page host through `PageShare`. This keeps the component independent of a fixed list of social platforms and allows the host to control which networks appear.

For each definition, the Share Bar creates a `SocialIconLink` with:

- The configured platform identifier.
- An accessible label in the form `Share on {name}`.
- An `onClick` callback that builds and opens the platform's share form.

The network URL is not assembled by string concatenation in the component. `shareFormUrl` owns the URL-pattern expansion, while `executeNewTabNavigation` owns the navigation behavior and its integration with the chat runtime.

## Copy-Link Behavior

The copy action is represented as a synthetic link with the platform identifier `copy`. Its accessible label is `Copy link`.

`useCopyToClipboard` is initialized once for the component instance with a success notification configuration. When the action runs, the returned `copy` function receives the canonical address. The call is explicitly discarded with `void`, allowing the UI action to remain callback-shaped regardless of whether the clipboard helper returns a promise.

The Share Bar does not expose clipboard state, error state, or a custom fallback. Those concerns remain encapsulated by `useCopyToClipboard`.

## Optional Feed Action

When `feed` is provided, it is appended to the generated links with:

```typescript
...(feed ? [feed] : [])
```

This preserves the supplied feed link as-is and places it after the share and copy actions. When no feed is supplied, no placeholder or disabled feed control is rendered.

## Loading-Scope Behavior

The component integrates with `useLoadingScope` to coordinate with a parent loading state. While `loading` is true:

- The entire bar remains rendered, preserving its occupied space.
- The outer container receives `inert`.
- The outer container receives `aria-hidden`.
- The controls cannot be used during the loading period.

When loading ends, both attributes are omitted by passing `undefined`, and the same controls become available without rebuilding the page layout.

```mermaid
stateDiagram-v2
    state "Interactive" as Interactive
    state "Loading scope active" as Loading
    [*] --> Interactive
    Interactive --> Loading: loading becomes true
    Loading --> Interactive: loading becomes false
    Interactive: Controls available
    Loading: Controls inert
    Loading: Bar remains visible
```

The loading state is intentionally applied to the whole bar rather than to individual links. This avoids allowing a reader to activate a partially available set of page-owned controls while the surrounding page is still loading.

## Accessibility And Responsive Behavior

The component contributes several accessibility behaviors:

- Network labels are generated as explicit action labels, such as `Share on LinkedIn`.
- The copy action has the explicit label `Copy link`.
- A loading bar is hidden from assistive technology through `aria-hidden` and made inert through the corresponding DOM attribute.
- The text label is hidden on smaller viewports, while the icon row remains available through its link labels.

The visible `Share` text is supplementary to the icon actions; it is not the only description of what each control does.

## Dependency Roles

The Share Bar is a small composition layer. Its imports have the following roles:

| Dependency | Role in the Share Bar |
| --- | --- |
| `useChatRuntime` | Supplies runtime context required by new-tab navigation. |
| `useCopyToClipboard` | Encapsulates clipboard interaction and success feedback. |
| `cn` | Merges the base layout classes with an optional caller class. |
| `PageShare` | Supplies page-level network and feed configuration. |
| `shareFormUrl` | Expands a configured network URL pattern with the page address and title. |
| `SocialIconLink` | Defines the link objects consumed by the icon row. |
| `executeNewTabNavigation` | Performs share-form navigation in a new tab. |
| `SocialIconRow` | Renders compact platform icons and their actions. |
| `useLoadingScope` | Coordinates inert rendering with a parent loading state. |

These dependencies separate concerns cleanly: the Share Bar decides what actions belong in the row, while shared hooks, utilities, and presentation components decide how those actions are executed or displayed.

## End-To-End Interaction Flow

```mermaid
flowchart TD
    Input["Page supplies title, networks, and optional feed"] --> Render["Share Bar renders"]
    Render --> Build["Build SocialIconLink array"]
    Build --> NetworkAction["Create network callbacks"]
    Build --> CopyAction["Create copy callback"]
    Build --> FeedAction{{"Feed supplied?"}}
    FeedAction -->|"Yes"| AppendFeed["Append feed link"]
    FeedAction -->|"No"| RenderRow["Render share row"]
    AppendFeed --> RenderRow
    NetworkAction --> RenderRow
    CopyAction --> RenderRow
    RenderRow --> Choice{{"Reader chooses action"}}
    Choice -->|"Network"| NetworkFlow["Build share form and open new tab"]
    Choice -->|"Copy"| CopyFlow["Copy canonical page address"]
    Choice -->|"Feed"| FeedFlow["Activate supplied feed link"]
```

## Integration Guidance

A page integrating the Share Bar should:

1. Provide the page title intended for a shared message.
2. Provide only the social networks that should be exposed for that page or host.
3. Supply URL patterns compatible with `shareFormUrl`.
4. Provide a feed link only when the page has a published feed action.
5. Render the component within the appropriate loading scope when the page's controls should be temporarily disabled.
6. Pass a `className` only for layout adjustments owned by the containing page.

The component does not fetch configuration, inspect route metadata, or decide which social networks are valid. Those decisions belong to the caller and the shared `PageShare` configuration.

## Operational And Maintenance Notes

- Keep canonical-address logic aligned with the privacy and attribution boundary: query parameters and hashes must remain excluded unless the product contract changes explicitly.
- Preserve the order of generated actions unless the surrounding design or accessibility contract changes.
- If a new action is added, give it a platform identifier and an explicit accessible label so `SocialIconRow` can render it consistently.
- Changes to `PageShare`, `SocialIconLink`, or `shareFormUrl` should be reviewed together with this component because they define the data contract used to build the row.
- Changes to navigation or clipboard hooks should be validated for both browser interaction and loading-scope behavior.

## Summary

The Share Bar is a focused presentation and orchestration component for public-page sharing. It converts host-provided network configuration into accessible compact actions, derives a clean canonical address at click time, delegates platform navigation and clipboard behavior to shared utilities, and remains layout-stable while its parent loading scope is active.
