# Super User Banner View

The Super User Banner View module renders the persistent tenant-context strip shown when a super user is viewing data belonging to a tenant other than the super tenant associated with the session. It is a presentational React component: the host decides whether the banner should be mounted and supplies the tenant and optional environment names.

The component is implemented in the OpenFrame frontend core library and composes the shared `AnnouncementBarView`, loading primitives, an alert icon, and a critical `Tag`. It does not fetch data, change the active tenant, or emit actions.

Source: [Super User Banner View implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/super-user-banner-view.tsx)

## Purpose and Scope

Super User Banner View communicates two facts at a glance:

- The current session has super-user access.
- The page is displaying the named tenant's data rather than the super tenant's own data.

An optional environment chip identifies the environment, such as a production environment. The component intentionally leaves tenant selection and session authorization to its host. Its responsibility is to make the current viewing context persistent, prominent, and visually distinct from ordinary announcements.

## Architecture Overview

The module is a thin visual skin over the shared announcement-bar layout. This preserves the announcement bar's slot layout, one-line truncation, and touch-width behavior while adding the super-user-specific visual treatment.

```mermaid
flowchart LR
    Host["Host Page"] -->|"tenantName, environmentLabel, loading"| Banner["Super User Banner View"]
    Scope["Loading Scope"] -->|"loading state"| Banner
    Banner -->|"layout and slots"| Announcement["Announcement Bar View"]
    Banner -->|"start adornment"| Alert["Alert Triangle Icon"]
    Banner -->|"loading tenant text"| Skeleton["Text Line Skeleton"]
    Banner -->|"environment adornment"| Chip["Critical Tag"]
    Announcement -->|"rendered strip"| Page["Current Tenant Page"]
```

### Component Boundary

`SuperUserBannerView` is a client component and exports one public interface, `SuperUserBannerViewProps`, plus the component function itself. The implementation has no internal state and no side effects. The only derived value is the effective loading flag:

```typescript
const loading = useLoadingScope() || !!loadingProp;
```

This means a loading scope can activate the skeleton even when the explicit `loading` prop is false or omitted. An explicit truthy `loading` prop also activates the skeleton.

## Props Contract

### `SuperUserBannerViewProps`

| Prop | Type | Required | Description |
| --- | --- | --- | --- |
| `tenantName` | `string` | Yes | Name of the tenant whose data is currently on screen. It must represent the current host tenant, not the super tenant associated with the session. |
| `environmentLabel` | `string` | No | Optional trailing environment label. When omitted, no environment chip is rendered. |
| `loading` | `boolean` | No | Explicitly marks the tenant name as loading. The strip remains visible while the tenant name is replaced by a line skeleton. |
| `className` | `string` | No | Additional classes merged into the outer announcement-bar class list. |

The component does not define a default tenant name or environment label. The host should provide a meaningful `tenantName` whenever `loading` is false.

## Rendered Structure

The rendered hierarchy is assembled through `AnnouncementBarView`:

1. The outer bar receives a non-shrinking layout, an error-colored bottom border, an error-secondary background, and primary text color.
2. The content area receives spacing, vertical padding, and left padding.
3. The start slot contains `AlertTriangleIcon`, sized to `size-6`, with error color and `aria-hidden` set to `true`.
4. The title slot contains a paragraph with `text-h4`, truncation, and constrained width.
5. The title begins with the error-colored text `Super user access: `.
6. The tenant name is either rendered as text or replaced with an inline `TextLineSkeleton`.
7. The end slot contains a critical `Tag` when `environmentLabel` is present.

```mermaid
flowchart TD
    Banner["Super User Banner View"] --> Bar["Announcement Bar View"]
    Bar --> Start["Start Slot"]
    Bar --> Title["Title Slot"]
    Bar --> EndSlot["End Slot"]
    Start --> Icon["Alert Triangle Icon"]
    Title --> Prefix["Super User Access Prefix"]
    Title --> Tenant["Tenant Name or Loading Skeleton"]
    EndSlot --> Environment["Environment Tag when Label Exists"]
```

## Visual Behavior

### Error Treatment

The component uses the design-system error palette to make the elevated viewing context conspicuous:

- `bg-ods-error-secondary` supplies the background.
- `border-b border-ods-error` creates the bottom rule.
- `text-ods-text-primary` supplies the default text color.
- The access prefix and alert icon use `text-ods-error`.
- The environment chip uses the `critical` tag variant.

The `className` prop is merged with the component's base classes through `cn`. Consumers can add host-specific classes, but should avoid overriding the contrast and persistent-strip behavior unless the surrounding design explicitly requires it.

### Truncation and Layout

The title paragraph is configured with `min-w-0`, `max-w-full`, and `truncate`, allowing the tenant name to remain on one line within the announcement-bar layout. The content area uses a gap and system spacing tokens rather than hard-coded margins for its primary spacing.

The banner has `shrink-0`, so it remains a fixed-height strip in a flex layout instead of compressing when the page content needs more room.

### Responsive Environment Chip

When an environment label is provided, its tag receives `uppercase max-md:hidden`:

- At medium widths and above, the chip appears at the end of the bar.
- Below the medium breakpoint, the chip is hidden so it does not consume the width needed by the tenant name.
- The tenant identity remains the priority on narrow screens.

```mermaid
flowchart TD
    Label["Environment Label Provided?"] -->|"No"| NoChip["Render No End Adornment"]
    Label -->|"Yes"| Width["Viewport at Medium Breakpoint?"]
    Width -->|"Yes"| ShowChip["Render Uppercase Critical Tag"]
    Width -->|"No"| HideChip["Hide Tag and Preserve Tenant Width"]
```

## Loading Behavior

The strip itself is static while tenant data is loading. Only the tenant name is represented as loading data; the access prefix, alert icon, background, border, and overall layout remain visible.

```mermaid
stateDiagram-v2
    [*] --> Ready
    [*] --> Loading
    Loading --> Loading: "Loading scope active or loading prop true"
    Loading --> Ready: "Effective loading becomes false"
    Ready --> Ready: "Tenant name changes"
```

When loading is effective, the title renders an inline skeleton with these characteristics:

- It is rendered as a `span` so it fits inside the title paragraph.
- It inherits the surrounding text treatment.
- It uses inline-flex alignment.
- It has a fixed width of `w-32`.
- It aligns to the text baseline with `align-bottom`.

Once loading is false, the skeleton is replaced by the supplied `tenantName`. The component does not retain or cache a previous tenant name.

## Data Flow

The host owns the identity and lifecycle data. The banner derives presentation state and passes slots to the shared bar.

```mermaid
sequenceDiagram
    participant Host as Host Page
    participant Scope as Loading Scope
    participant Banner as Super User Banner View
    participant Bar as Announcement Bar View
    participant User as User

    Host->>Banner: Provide tenant name and optional environment label
    Scope-->>Banner: Provide scoped loading state
    Banner->>Banner: Combine scoped loading with loading prop
    Banner->>Bar: Provide classes, icon, title, and optional tag
    Bar-->>User: Display tenant context strip
    Host->>Banner: Update props when tenant context changes
    Banner->>Bar: Re-render current presentation
```

## Interaction Model

Super User Banner View is intentionally non-interactive:

- It has no click handler.
- It has no navigation target.
- It does not expose callbacks in its props interface.
- It does not select a tenant or change authorization.
- It does not make network requests.

The host remains responsible for mounting the component only for a super-user session and for naming the tenant associated with the current page. A host that needs tenant switching, navigation, or an explanatory action must provide those behaviors outside this component.

## Accessibility Considerations

The component includes an alert icon for visual context and marks that icon as decorative with `aria-hidden="true"`. The semantic information is therefore carried by the visible text rather than by the icon's accessible name.

The tenant name and access prefix are rendered as text inside a paragraph. The environment label is rendered through the shared `Tag` component. Because the component does not create an interactive control, it does not require keyboard interaction or focus management.

When integrating it, verify that:

- The supplied tenant name is understandable without relying on color.
- The error palette maintains sufficient contrast in the host theme.
- The hidden narrow-screen environment chip is not the only place where essential tenant identity is presented.
- The surrounding page does not hide or clip the persistent strip from assistive technology users.

## Dependencies

### Direct Module Dependencies

| Dependency | Role |
| --- | --- |
| `cn` utility | Merges the fixed class list with the optional `className` prop. |
| `AlertTriangleIcon` | Provides the non-interactive visual warning marker. |
| `TextLineSkeleton` | Represents the tenant name while it is loading. |
| `AnnouncementBarView` | Supplies the shared announcement-bar layout and slot behavior. |
| `useLoadingScope` | Supplies loading state from the surrounding loading scope. |
| `Tag` | Displays the optional environment label using the critical variant. |

These dependencies are imported from sibling areas of the frontend core library. Their detailed behavior is owned by those modules; this component only supplies their props and composes their output.

### Package Context

The component resides in the frontend core portion of OpenFrame OSS Library. The repository publishes the frontend core package as `@flamingo-stack/openframe-frontend-core`; the ecosystem metadata lists version `0.0.108` for the repository publication. Consumers should use the package's supported entry points rather than depending on an internal source path unless the package contract explicitly exposes it.

## Integration Guidance

A host should follow this pattern conceptually:

```tsx
<SuperUserBannerView
  tenantName={currentTenant.name}
  environmentLabel={environmentName}
  loading={isTenantNameLoading}
/>
```

The example assumes the host already has `currentTenant`, `environmentName`, and `isTenantNameLoading`; those values are not created by Super User Banner View. If loading state is already provided by a surrounding loading scope, the explicit `loading` prop can be omitted.

Recommended host responsibilities:

1. Determine whether the signed-in identity is a super user.
2. Determine which tenant's data the current page is displaying.
3. Pass that tenant's display name as `tenantName`.
4. Pass an environment label only when the host has a meaningful environment to name.
5. Mount the banner consistently over pages where the tenant context applies.

## Process Flow

```mermaid
flowchart TD
    Session["Super User Session"] --> Context["Host Resolves Current Tenant Context"]
    Context --> Mount["Host Mounts Banner"]
    Mount --> LoadingCheck["Effective Loading State"]
    LoadingCheck -->|"Active"| SkeletonView["Render Access Prefix and Tenant Skeleton"]
    LoadingCheck -->|"Inactive"| TenantView["Render Access Prefix and Tenant Name"]
    SkeletonView --> EnvironmentCheck["Evaluate Environment Label and Width"]
    TenantView --> EnvironmentCheck
    EnvironmentCheck -->|"Label and Medium Width"| ChipView["Render Critical Environment Tag"]
    EnvironmentCheck -->|"No Label or Narrow Width"| NoChipView["Omit End Tag"]
    ChipView --> Strip["Render Persistent Context Strip"]
    NoChipView --> Strip
```

## Testing Considerations

Tests for this module should focus on the observable contract rather than implementation details:

- Renders the `Super user access:` prefix and the supplied tenant name when not loading.
- Uses the loading skeleton instead of the tenant name when `loading` is true.
- Uses the loading skeleton when the surrounding loading scope reports loading.
- Renders no environment tag when `environmentLabel` is omitted.
- Passes the environment label to the critical tag when it is present.
- Preserves the supplied `className` alongside the base styling classes.
- Keeps the alert icon decorative through `aria-hidden`.
- Does not render interactive controls or invoke callbacks, because none are part of the public interface.

Responsive visual checks should also verify that the environment chip is hidden below the medium breakpoint while the tenant text remains available and truncates rather than forcing horizontal overflow.

## Operational Limitations

Super User Banner View is a context indicator, not an authorization boundary. Its presence does not grant super-user access, validate tenant membership, or prove that the displayed data belongs to the supplied tenant. Incorrect host props can produce a misleading banner, so authorization and tenant resolution must be enforced by the host and its data sources.

The component also does not provide an error or empty state for a missing tenant name. Hosts should keep the component in its loading state until the name is available, or avoid mounting it when there is no valid tenant context.
