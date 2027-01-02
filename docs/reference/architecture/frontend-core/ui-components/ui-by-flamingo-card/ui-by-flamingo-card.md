# Ui By Flamingo Card

The Ui By Flamingo Card module is a small, reusable frontend composition for presenting a Flamingo attribution byline alongside a product or application surface. It combines the `ByFlamingo` attribution component with the shared `Card` container primitive and its supporting layout components.

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. It is intentionally presentation-focused: it does not fetch data, own application state, or perform navigation directly. Instead, it consumes shared branding, platform URL, navigation-link, typography, icon, and class-name utilities supplied by the frontend core package.

## Purpose and Scope

The Ui By Flamingo Card module addresses two related UI concerns:

- **Attribution:** `ByFlamingo` renders a consistent Flamingo mark and brand-name byline for product lockups and application sign-in footers.
- **Surface composition:** `Card` provides a bordered, themed container with selectable surface variants, optional accent treatment, and configurable semantic element support.

The module is best understood as a UI building block rather than a business-domain feature. Consumers compose it with page-specific content, while the module preserves shared visual, accessibility, branding, and interaction conventions.

## Architecture Overview

```mermaid
flowchart LR
    Consumer["Frontend Consumer"] --> ByFlamingo["ByFlamingo Attribution"]
    Consumer --> Card["Card Surface"]
    ByFlamingo --> Brand["Brand Identity"]
    ByFlamingo --> Platform["Platform URL Resolver"]
    ByFlamingo --> Nav["Site Navigation Link Context"]
    ByFlamingo --> Typography["Span Typography"]
    ByFlamingo --> Mark["Flamingo Mark Icon"]
    Card --> Classes["Class Name Utility"]
    ByFlamingo --> Classes
```

The two components are complementary but independent. `ByFlamingo` establishes attribution semantics and responsive presentation, while `Card` establishes a reusable content surface. A consumer can use either one alone or place the attribution inside a card layout.

## Component Inventory

| Component | Source | Responsibility |
| --- | --- | --- |
| `ByFlamingo` | [`by-flamingo.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/by-flamingo.tsx) | Renders the lead text, Flamingo mark, and text-based brand name, optionally linked to the Flamingo platform. |
| `Card` | [`card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/card.tsx) | Renders a bordered, themed surface with configurable variant, accent border, semantic element, and forwarded ref. |
| `CardHeader` | [`card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/card.tsx) | Provides standard card header spacing and vertical layout. |
| `CardTitle` | [`card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/card.tsx) | Provides the standard card title typography hook. |
| `CardDescription` | [`card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/card.tsx) | Provides muted description styling. |
| `CardContent` | [`card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/card.tsx) | Provides standard content padding. |
| `CardFooter` | [`card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/card.tsx) | Provides aligned footer layout and standard footer padding. |

`CardHorizontal` is also defined in the same source file as a specialized horizontal category surface. It is included in the source module but is separate from the `Card` compound component family because it owns a fixed icon, title, and description layout.

## ByFlamingo Attribution

### Rendering Model

`ByFlamingo` renders an inline, non-wrapping byline containing:

1. A configurable lead phrase, defaulting to `by`.
2. The generated Flamingo mark icon.
3. The current `BRAND_NAME` value as text.

The brand name is deliberately rendered as text rather than as artwork. This means a branding rename or wordmark-font change can propagate through the shared identity and typography systems without requiring new image assets.

When `linked` is enabled, the mark and brand name are passed to the site-navigation link renderer returned by `useSiteNavLink`. The link targets the Flamingo platform URL returned by `getPlatformUrl('flamingo')`, is marked external, and identifies Flamingo as the target platform. The component also applies the shared navigation focus class and hover treatment.

### Presentation Modes

The `size` prop selects one of two predefined visual profiles:

| Size | Intended placement | Text tone | Mark behavior |
| --- | --- | --- | --- |
| `caption` | Beside a product name in a lockup | Muted | Small pink mark using the default icon color. |
| `footer` | Beneath an application sign-in form | Secondary | Small current-color mark, with a larger mark from the medium breakpoint unless `compact` is enabled. |

The `compact` prop only affects the responsive mark sizing of the `footer` profile. It does not change the lead text, wordmark typography, link behavior, or spacing profile.

### ByFlamingo Data Flow

```mermaid
flowchart TD
    Props["ByFlamingo Props"] --> Profile["Select Caption or Footer Profile"]
    Profile --> MarkConfig["Resolve Mark Size and Color"]
    Props --> Lead["Render Lead Text"]
    BrandIdentity["BRAND_NAME"] --> BrandText["Render Brand Name as Text"]
    Props --> LinkChoice{{"Linked?"}}
    LinkChoice -->|"No"| InlineBrand["Render Mark and Name Inline"]
    LinkChoice -->|"Yes"| PlatformUrl["Resolve Flamingo Platform URL"]
    PlatformUrl --> NavLink["Render Through Site Navigation Link"]
    InlineBrand --> Byline["Inline Non-Wrapping Byline"]
    NavLink --> Byline
    Lead --> Byline
    BrandText --> Byline
```

### ByFlamingo Props

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `lead` | `string` | `by` | Text rendered before the Flamingo mark. Sign-in surfaces can use `Powered by`. |
| `size` | `caption \| footer` | `caption` | Chooses the placement-specific visual profile. |
| `compact` | `boolean` | `false` | Keeps a footer mark small at every width. |
| `linked` | `boolean` | `false` | Wraps the mark and brand name in the configured external Flamingo site link. |
| `className` | `string` | — | Adds consumer-specific classes to the outer byline. |

The link is intentionally opt-in. This supports contexts such as phone-app sign-in screens or store applications where the byline should identify the brand without navigating to a marketing site.

## Card Surface

### Variants

`Card` always applies a border and selects the border color explicitly. This avoids inheriting an unintended `currentColor` outline on dark or themed surfaces.

| Variant | Surface treatment | Intended use |
| --- | --- | --- |
| `default` | Rounded large radius, card background, foreground color, and small shadow | Raised content cards. |
| `panel` | Smaller radius, flat ODS card surface, and primary text | Page sections, call-to-action bands, booking folds, or quote tiles. |
| `fact` | Overflow clipping, rounded large radius, flat ODS card surface, and primary text | Static fact or source cards that do not represent a link target. |

The `accent` prop changes the border token from `border-ods-border` to `border-ods-accent`. It does not change the surface variant or add interaction behavior.

### Compound Layout Components

The card file exposes a small compound layout API:

- `CardHeader` uses a vertical flex layout, standard spacing, and full header padding.
- `CardTitle` applies the `text-h2` typography hook.
- `CardDescription` applies muted foreground styling and `text-h6` sizing.
- `CardContent` applies full horizontal and bottom padding while removing top padding so it follows naturally after a header.
- `CardFooter` applies horizontal alignment with full horizontal and bottom padding while removing top padding.

Each layout component accepts ordinary HTML attributes and merges consumer classes through `cn`, allowing local composition without duplicating the base spacing rules.

### Card Props

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `variant` | `default \| panel \| fact` | `default` | Selects the surface treatment. |
| `accent` | `boolean` | `false` | Uses the accent border token instead of the standard border token. |
| `as` | `ElementType` | `div` | Changes the rendered semantic or structural element. |
| `className` | `string` | — | Extends the computed class list. |
| Other HTML attributes | `HTMLAttributes<HTMLDivElement>` | — | Passed through to the rendered card element. |

`Card` uses `forwardRef`, so consumers can measure, focus, observe, or otherwise integrate the rendered surface with DOM-oriented behavior without adding a wrapper.

## CardHorizontal

`CardHorizontal` is a fixed-purpose horizontal category tile. It accepts an icon, title, description, optional classes, and a `borderLeft` flag. Its layout:

- Uses a row-oriented flex container with centered content.
- Preserves the icon at a fixed size.
- Allows the text column to shrink through `min-w-0`.
- Increases gap and padding at the `content-md` breakpoint.
- Adds a left border by default, controlled by `borderLeft`.

It is useful for homepage category sections where the content shape is known in advance. It is not a general replacement for `Card`, because its props require a string title and description and its layout is intentionally opinionated.

## Composition Flow

```mermaid
sequenceDiagram
    participant Consumer as "UI Consumer"
    participant Card as "Card"
    participant Byline as "ByFlamingo"
    participant Context as "Site Navigation Context"
    participant URL as "Platform URL Resolver"

    Consumer->>Card: Render themed surface
    Consumer->>Byline: Provide attribution options
    Byline->>Byline: Select caption or footer profile
    alt linked attribution
        Byline->>Context: Request configured navigation link
        Byline->>URL: Resolve Flamingo platform URL
        URL-->>Byline: Return external destination
        Context-->>Byline: Return link renderer
    else unlinked attribution
        Byline->>Byline: Keep mark and brand name inline
    end
    Byline-->>Consumer: Render attribution byline
    Card-->>Consumer: Render composed content surface
```

## Accessibility and Interaction Considerations

- The Flamingo mark is rendered with `aria-hidden="true"` because the adjacent brand name supplies the meaningful text.
- The byline uses `whitespace-nowrap` so the lead, mark, and brand name remain a single visual unit.
- Linked attribution uses the shared navigation focus class rather than inventing a local focus style.
- The linked and unlinked modes are explicit. Consumers should avoid placing a linked `ByFlamingo` inside another interactive element.
- `Card` itself does not imply link semantics, keyboard behavior, or hover behavior. Use an appropriate interactive component when the card opens a record or performs an action.
- The `as` prop can improve document structure when a card represents an aside or list item, but consumers remain responsible for choosing valid semantics.

## Styling and Theming

The module relies on shared design tokens and utilities rather than hard-coded colors:

- `cn` merges base and consumer class names.
- `tone` values are delegated to the shared `Span` typography component.
- ODS card, border, accent, and text tokens provide theme-aware surfaces.
- `FlamingoMarkIcon` supplies the logo mark, while `BRAND_NAME` supplies the visible wordmark text.
- Responsive sizing is expressed through the existing breakpoint utility classes.

Consequently, consumers should prefer the public props and design tokens over replacing internal classes. Direct class overrides are appropriate for layout integration, but changing the brand mark, link destination, or attribution structure should be handled by the component API and shared identity utilities.

## Integration Guidance

A typical composition places product content and attribution inside a card while keeping the card itself non-interactive:

```tsx
<Card variant="panel" accent>
  <CardHeader>
    <CardTitle>Product Access</CardTitle>
    <CardDescription>Sign in to continue to the application.</CardDescription>
  </CardHeader>
  <CardContent>
    <ByFlamingo lead="Powered by" size="footer" compact />
  </CardContent>
</Card>
```

For a product lockup, use the smaller caption profile and enable linking only when the surrounding application permits navigation to the Flamingo site:

```tsx
<ByFlamingo size="caption" linked />
```

These examples describe the public component contracts shown by the source files. Authentication, routing policy, and application-specific content remain outside this module.

## Boundaries and Dependencies

The module has no direct persistence, network request, or domain-service dependency. Its runtime dependencies are UI infrastructure provided by the frontend core package:

- Site navigation link context for host-aware link rendering.
- Platform-domain resolution for the Flamingo destination.
- Shared class-name merging.
- Platform identity for the canonical brand name.
- Generated Flamingo mark icon.
- Shared navigation focus styles.
- Shared typography primitives.

This separation keeps attribution and card rendering deterministic and makes the module safe to reuse across product pages, sign-in surfaces, and other frontend packages consuming the published frontend core artifact.

## Source and Distribution

The implementation is maintained in the OpenFrame OSS Library repository under the `openframe-frontend-core` package:

- [`by-flamingo.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/by-flamingo.tsx)
- [`card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/card.tsx)

The repository publishes `@flamingo-stack/openframe-frontend-core` as the distribution artifact containing this UI module.
