# Strip Card

The Strip Card module provides a reusable React card for information panels with a distinct header strip and body area. It standardizes the card frame, spacing, typography, density variants, optional leading content, captions, and loading-state behavior across the OpenFrame frontend.

The module is implemented in [`openframe-frontend-core/src/components/ui/strip-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/strip-card.tsx) and exports the public `StripCardProps` contract and the `StripCard` component.

## Purpose and Responsibilities

Strip Card is intended for cards whose header identifies the content below it. Its responsibilities are to:

- Render a consistent bordered, rounded card frame.
- Place an optional lead element before the title, such as an icon or step number.
- Render a title with a selectable semantic element.
- Render an optional quieter caption below the title.
- Provide `default` and `roomy` spacing densities.
- Render caller-provided content in a flexible body region.
- Replace the header with skeleton content while the surrounding loading scope is active and the title is not yet available.
- Preserve the caller's body content during loading while making that content inert.

Strip Card does not own the loading behavior of body components. Instead, it delegates body skeleton rendering to its children and only supplies the frame and header skeleton.

## Module Placement

Strip Card is a child of the frontend UI component hierarchy, under the sticky, store, and strip-related UI group. It is a presentation component with no direct data-fetching, routing, persistence, or network responsibilities.

```mermaid
flowchart TD
    FrontendCore["Frontend Core"] --> UiComponents["UI Components"]
    UiComponents --> StickyGroup["Sticky, Store, and Strip UI"]
    StickyGroup --> StripCard["Strip Card"]
    StripCard --> LoadingScope["Loading Scope Context"]
    StripCard --> Skeleton["Text Line Skeleton"]
    StripCard --> ClassNames["Class Name Utility"]
```

## Public API

### Strip Card Props

`StripCardProps` defines the inputs accepted by `StripCard`.

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `lead` | `ReactNode` | None | Content rendered before the title at the leading side of the header. Intended for an icon, marker, or step number. |
| `title` | `ReactNode` | Required | Header title content. When it is falsy inside an active loading scope, the component renders the card skeleton instead. |
| `caption` | `ReactNode` | None | A quieter line rendered below the title. The loaded card renders it only when the value is truthy. |
| `titleAs` | `'h3' \| 'h4' \| 'p'` | `'h3'` | The semantic element used for the title. |
| `density` | `'default' \| 'roomy'` | `'default'` | Selects the compact or larger header and body insets. |
| `children` | `ReactNode` | None | Content rendered in the card body. |
| `className` | `string` | None | Additional classes applied to the outer card frame. |
| `bodyClassName` | `string` | None | Additional classes applied to the body container. |

The component accepts arbitrary React nodes for `lead`, `title`, `caption`, and `children`, allowing callers to compose icons, formatted text, controls, lists, and other UI components without coupling Strip Card to a specific content model.

## Rendered Structure

A loaded card has one outer frame, a header, and a body. The header contains the optional lead and a text stack. The body expands to consume available vertical space because the frame and body use full-height and flex layout classes.

```mermaid
flowchart TD
    Frame["Card Frame"] --> Header["Header Strip"]
    Frame --> Body["Body Region"]
    Header --> Lead["Optional Lead"]
    Header --> TextStack["Header Text Stack"]
    TextStack --> Title["Title Element"]
    TextStack --> Caption["Optional Caption"]
    Body --> Content["Caller Content"]
```

The frame uses the following visual and layout characteristics:

- Full available height with `flex` column layout.
- Minimum-width protection through `min-w-0`.
- Hidden overflow to keep content within the rounded frame.
- Medium radius, border, and card background tokens.
- A bottom border on the header to create the strip separation.
- A page-background token for the body.
- Flexible body growth through `flex-1`.

## Rendering Behavior

The component first converts `density` into a boolean named `roomy`. That value controls both header padding and body spacing.

```mermaid
flowchart TD
    Render["Render Strip Card"] --> Density["Resolve Density"]
    Density --> Scope["Read Loading Scope"]
    Scope --> LoadingCheck{{"Loading Scope Active and Title Falsy?"}}
    LoadingCheck -->|"Yes"| SkeletonCard["Render Strip Card Skeleton"]
    LoadingCheck -->|"No"| LoadedCard["Render Loaded Card"]
    SkeletonCard --> SkeletonHeader["Skeleton Header"]
    SkeletonCard --> InertBody["Inert Caller Body"]
    LoadedCard --> HeaderRender["Render Lead, Title, and Caption"]
    LoadedCard --> BodyRender["Render Active Caller Body"]
```

### Loaded State

When the loading condition is not met, `StripCard` renders:

1. The outer frame with any supplied `className`.
2. The header with default or roomy padding.
3. The lead, when `lead` is truthy.
4. The title using the element selected by `titleAs`.
5. The caption when `caption` is truthy.
6. The body with default or roomy spacing and any supplied `bodyClassName`.
7. The caller's `children` inside the body.

The title receives the component's heading typography classes regardless of whether its semantic element is `h3`, `h4`, or `p`. The `titleAs` option therefore changes document semantics without changing the visual title treatment.

### Loading State

Strip Card reads the surrounding loading state through `useLoadingScope()`. It switches to `StripCardSkeleton` only when both conditions are true:

- The component is inside an active loading scope.
- `title` is falsy.

The skeleton keeps the same frame, header spacing, lead, and body spacing as the eventual card. It renders:

- A heading-sized text skeleton occupying three quarters of the text width.
- An optional caption-sized text skeleton occupying half of the text width when a caption prop was supplied.
- The original `children` in the body with the `inert` attribute.

This design allows body components to render their own skeletons while preventing interaction with body content during the card's read phase. The header is marked `aria-hidden` because its placeholder content is decorative while loading.

```mermaid
sequenceDiagram
    participant Parent as Loading Scope Provider
    participant Card as Strip Card
    participant Scope as Loading Scope Hook
    participant Skeleton as Card Skeleton
    participant Body as Caller Body

    Parent->>Card: Render with title unavailable
    Card->>Scope: Read loading state
    Scope-->>Card: Loading scope is active
    Card->>Skeleton: Render matching frame and header
    Skeleton->>Body: Render children with inert body
    Skeleton-->>Card: Heading and caption placeholders
```

## Density Variants

The `density` prop changes the inset and gap scale in both the header and body.

| Density | Header | Body |
| --- | --- | --- |
| `default` | Medium system padding | Medium gap, horizontal medium padding, medium top padding, and large bottom padding |
| `roomy` | Large system padding | Large gap and large padding on all sides |

The `roomy` variant is specifically suited to cards whose header contains both a title and a caption or to layouts that need more visual breathing room. Because the same density choice is applied to both regions, the card maintains a coherent rhythm.

## Layout and Styling Contract

The implementation centralizes repeated layout decisions in private constants and helpers:

- `FRAME_CLASS` defines the shared outer frame.
- `HEAD_CLASS` defines header alignment, gap, and divider behavior.
- `HEAD_TEXT_CLASS` defines the flexible text column.
- `LEAD_CLASS` prevents the lead from shrinking and centers it.
- `headPadding` selects header padding from the density.
- `bodyClass` combines the body layout, background, gap, and density-specific padding.

The `cn` utility merges the component defaults with caller overrides. Consequently, `className` and `bodyClassName` can extend or conditionally override the base styling without duplicating the card implementation.

The component uses design tokens rather than fixed color values for the frame, border, background, text, and spacing. The relevant token families include:

- `ods-card` for the card surface.
- `ods-bg` for the body surface.
- `ods-border` for the frame and header divider.
- `ods-text-primary` for the title.
- `ods-text-secondary` for the caption.
- `spacing-system-m` and `spacing-system-l` for density-aware spacing.

## Accessibility and Semantics

Strip Card provides several accessibility-related behaviors, while callers remain responsible for the semantics of their child content:

- The title defaults to an `h3`, supporting a natural heading hierarchy when used within a section.
- `titleAs` allows a caller to select `h4` or `p` when the surrounding document structure requires it.
- The skeleton header uses `aria-hidden` so placeholder bars are not announced as meaningful content.
- The loading body is marked `inert`, preventing interaction and focus within the placeholder state.
- The title is not automatically linked to the body, and the component does not add an ARIA label or region role. Callers should add surrounding semantics when the card represents a landmark, interactive control, or named region.

## Typical Usage

A standard card can provide a lead icon, a title, a caption, and body content. The following example illustrates the public API without depending on a specific icon or data source.

```tsx
<StripCard
  lead={<StatusIcon />}
  title="Device health"
  caption="Latest checks and reported conditions"
>
  <DeviceHealthSummary />
</StripCard>
```

A roomy card is appropriate when the header carries supporting context.

```tsx
<StripCard
  title="Installation progress"
  caption="The current stage for this device"
  density="roomy"
  titleAs="h4"
>
  <ProgressDetails />
</StripCard>
```

A caller can provide additional body classes when the default flex-and-gap layout needs local adjustment.

```tsx
<StripCard
  title="Recent activity"
  bodyClassName="overflow-auto"
  className="max-w-xl"
>
  <ActivityList />
</StripCard>
```

## Loading Integration

The component is designed to be placed under the application's loading-scope provider. When the provider reports an active loading scope and the title has not been populated, the card automatically supplies its header skeleton.

```tsx
<LoadingScopeProvider loading>
  <StripCard title={undefined} caption="Loading details">
    <SummarySkeleton />
  </StripCard>
</LoadingScopeProvider>
```

In production usage, body children should be chosen deliberately for the loading phase. They remain mounted under the skeleton and are made inert, so child components can draw their own placeholders without exposing active controls prematurely.

## Data and Event Flow

Strip Card is intentionally stateless. It does not fetch data or emit events. Its data flow is one-way: props enter the component, the loading scope contributes contextual state, and the component produces a visual tree.

```mermaid
flowchart LR
    Props["Caller Props"] --> CardLogic["Strip Card Logic"]
    LoadingContext["Loading Scope Context"] --> CardLogic
    CardLogic --> DensityClasses["Density Classes"]
    CardLogic --> LoadedTree["Loaded Card Tree"]
    CardLogic --> SkeletonTree["Skeleton Card Tree"]
    DensityClasses --> LoadedTree
    DensityClasses --> SkeletonTree
    LoadedTree --> Browser["Rendered UI"]
    SkeletonTree --> Browser
```

There are no internal state transitions, callbacks, mutations, or side effects in the component. Re-rendering is driven by changed props or a changed loading-scope value.

## Extension and Maintenance Guidance

When modifying Strip Card:

- Keep loaded and skeleton states structurally aligned so layout does not shift unnecessarily.
- Apply density changes through `headPadding` and `bodyClass` rather than duplicating conditional class logic.
- Preserve the distinction between the card frame, header, and body so callers can safely override only the intended region.
- Keep loading behavior tied to the loading scope and missing title, since a supplied title indicates that the header is ready to display.
- Preserve the `inert` body behavior and `aria-hidden` skeleton header unless the loading accessibility contract is intentionally redesigned.
- Use design tokens for new spacing, colors, and typography rather than introducing component-specific fixed values.
- Consider semantic heading hierarchy when selecting `titleAs`; the visual style remains the same, but document structure changes.

## Boundaries and Non-Responsibilities

Strip Card does not:

- Manage card data or asynchronous requests.
- Decide how body content is laid out beyond its base flex column and gap configuration.
- Render a default loading skeleton for arbitrary body content.
- Provide click handling, selection state, menus, or actions.
- Add an accessibility label or region role automatically.
- Validate the content or type of `lead`, `title`, `caption`, or `children`.

These boundaries keep Strip Card reusable across dashboard panels, status summaries, setup steps, and other UI surfaces that need the same visual card treatment.
