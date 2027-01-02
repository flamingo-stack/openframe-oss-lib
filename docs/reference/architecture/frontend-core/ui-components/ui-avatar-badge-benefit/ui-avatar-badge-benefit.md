# Ui Avatar Badge Benefit

## Purpose

The Ui Avatar Badge Benefit module is a cohesive set of reusable frontend presentation primitives in the `@flamingo-stack/openframe-frontend-core` package. It covers three common interface patterns:

- **People clusters:** overlapping avatars with stable sizing, overflow counts, accessible group names, tooltips, and loading states.
- **Status labels:** compact badges with visual variants and layout-preserving skeleton states.
- **Product benefits:** responsive benefit cards and concise benefit lists, including standardized free-trial terms.

The module is presentational. It does not fetch data, persist state, or perform navigation. Consumers provide people, labels, icons, trial metadata, and content; the components apply OpenFrame design tokens, responsive layout rules, accessibility attributes, and loading behavior.

## Package Context

The module is part of the frontend-core artifact:

- **Package:** `@flamingo-stack/openframe-frontend-core`
- **Artifact role:** shared React and TypeScript UI library
- **Primary source area:** `openframe-frontend-core/src/components/ui/`
- **Core source files:** `avatar-stack.tsx`, `badge.tsx`, `benefit-card.tsx`, and `benefit-list.tsx`

The components use shared utilities and primitives for class composition, avatar rendering, skeletons, loading scopes, typography holds, icon sizing, and trial-label generation.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Feature or page consumer"] --> Avatar["AvatarStack"]
    Consumer --> Badge["Badge"]
    Consumer --> Card["BenefitCard or BenefitCardGrid"]
    Consumer --> List["BenefitList"]
    Avatar --> AvatarData["AvatarStackPerson and AvatarStackProps"]
    Avatar --> Loading["Loading scope and skeleton primitives"]
    Avatar --> Square["SquareAvatar"]
    Badge --> Variants["Badge variants"]
    Badge --> Loading
    Card --> Border["Responsive border calculation"]
    List --> Trial["Trial terms and trialLabels"]
    List --> Loading
    Avatar --> Tokens["OpenFrame design tokens"]
    Badge --> Tokens
    Card --> Tokens
    List --> Tokens
```

All four source files share the same design-system boundary: callers select semantic inputs while the module owns spacing, typography, borders, overlap behavior, responsive breakpoints, and loading geometry.

## Component Responsibilities

### Avatar Stack

`AvatarStack` renders a facepile for a group of people. It accepts `AvatarStackPerson` records with a required display name, an optional avatar URL, and an optional stable key. A missing image is delegated to `SquareAvatar`, which can render the name fallback.

The component supports two display policies:

- **Maximum-face mode:** `max` controls the number of faces shown before the remaining people are represented by a `+N` circle. The default is three faces.
- **Fixed-slot mode:** `slots` reserves a stable number of positions. If the group exceeds the slot count, the component renders `slots - 1` faces and one overflow circle. This is intended for table columns and other aligned rows.

When the server supplies only a sample of people, `total` supplies the full group size. The overflow count is calculated from the larger of `total` and the sample length, so the count does not understate the group.

#### Avatar Stack Layout

Faces overlap according to the size bucket. The first face is placed above later faces with descending `z-index` values, keeping the primary person fully visible. The overflow circle uses the same overlap and surface-colored ring so it remains visually connected without merging into the preceding avatar.

Supported size buckets are `xs`, `sm`, `md`, and `lg`. The `xs` bucket is intended for dense metadata rows, while the larger buckets are suitable for general cards and panels. `ringClassName` should match the surface behind the stack; the ring separates adjacent images and is part of the visual recipe rather than a decorative extra.

#### Avatar Stack Accessibility And Loading

The rendered stack is a `group` with an accessible label composed from `label` and the known names. Unknown people are summarized as an additional count. Individual faces and the overflow circle receive titles by default; set `faceTooltips` to `false` when a containing control already explains the group.

Loading can be activated directly with `loading` or indirectly through the shared loading scope. The skeleton preserves the requested size and uses `slots ?? max` circles, which prevents the surrounding layout from shifting while people are read.

### Badge

`Badge` renders a compact semantic-looking label using one of five visual variants:

- `default`
- `secondary`
- `destructive`
- `outline`
- `success`

The component combines the selected variant with caller-supplied HTML attributes and an optional `className`. Its base treatment includes a pill shape, compact horizontal padding, semibold text, transition behavior, and focus-ring styles.

#### Badge Loading Behavior

A badge has two loading modes:

- `loading` explicitly displays the loading form.
- An active loading scope displays the loading form without requiring every consumer to pass a flag.

Without known content, the loading form is a compact skeleton with a representative width. When `holdsContent` is true and children are available, `TextHold` retains the content width while replacing the text appearance. This allows a page to preserve the final badge geometry even when its value is still being read.

### Benefit Card

`BenefitCard` presents an optional icon, a required title, and a required description. Its `variant` selects one of three visual compositions:

- **`default`:** card-surface background, responsive padding, and body typography.
- **`dark`:** transparent background, large heading treatment, tertiary description text, and a soft shadow.
- **`auth-figma`:** transparent background with a larger spacing and typography recipe for authentication-oriented layouts.

The component keeps the text column flexible with `min-w-0` and `flex-1`, allowing long content to remain within the card. Consumers can add a class override through `className`.

`BenefitCardGrid` wraps cards in a bordered, rounded container and supports two, three, or four columns. It changes layout at the module's content breakpoints:

- Two columns use a vertical stack that becomes a row.
- Three columns use one column, then two, then three.
- Four columns use one column, then two, then four.

Each child receives calculated divider classes from `benefitCardBorderClass`. The calculation accounts for the different row boundaries at each breakpoint, including incomplete final rows. This keeps internal dividers visible between cards while removing borders at the outer edges.

### Benefit List

`BenefitList` renders a wrapping unordered list of short benefit statements. A list item may provide an icon, a label, or a loading label containing named placeholders such as `{count}`. Placeholder segments are replaced with `TextHold` bars sized from `typical`, while the surrounding copy remains readable.

The list accepts two content sources:

- **Host-defined items:** supplied through `items`.
- **Trial terms:** generated from `trialDays` and a selected `terms` sequence.

The standard trial icon map includes no-card, cancel, length, and no-contract terms. The default trial sequence is cancel, length, and no-contract. The length term is omitted when the trial duration is unavailable. `itemsFirst` controls whether host-defined benefits precede generated terms, and `align` optionally centers the complete row.

An empty list returns no rendered output. This lets callers pass optional trial terms and optional custom benefits without adding an empty wrapper to the page.

## Data And Rendering Flows

### Avatar Rendering Flow

```mermaid
flowchart LR
    People["People sample"] --> Group["Compute group size"]
    Total["Optional total"] --> Group
    Group --> Policy{{"Fixed slots?"}}
    Policy -->|"Yes"| Slots["Reserve slots and calculate overflow"]
    Policy -->|"No"| Max["Apply max faces"]
    Slots --> Faces["Render visible faces"]
    Max --> Faces
    Faces --> Overflow{{"People remain?"}}
    Overflow -->|"Yes"| Count["Render +N circle"]
    Overflow -->|"No"| GroupLabel["Render accessible group"]
    Count --> GroupLabel
```

The `people` array is the render sample. `total` affects the announced group size and overflow count but does not create placeholder faces for people that were not returned.

### Benefit List Flow

```mermaid
flowchart TD
    Input["BenefitList props"] --> Custom["Read custom items"]
    Input --> Terms{{"Trial terms provided?"}}
    Terms -->|"Yes"| Labels["Generate labels from trialDays"]
    Terms -->|"No"| Combine["Combine available items"]
    Labels --> Combine
    Custom --> Combine
    Combine --> Empty{{"Any benefits?"}}
    Empty -->|"No"| Nothing["Render nothing"]
    Empty -->|"Yes"| Order["Apply itemsFirst ordering"]
    Order --> Loading{{"Item loading?"}}
    Loading -->|"Yes"| Hold["Hold placeholder slots"]
    Loading -->|"No"| Text["Render label"]
    Hold --> Row["Wrap responsive benefit row"]
    Text --> Row
```

## Public Type Summary

| Type | Source | Purpose |
| --- | --- | --- |
| `AvatarStackPerson` | `avatar-stack.tsx` | Person name, optional avatar URL, and stable render key |
| `AvatarStackProps` | `avatar-stack.tsx` | Facepile data, sizing, overflow, accessibility, and loading options |
| `BadgeProps` | `badge.tsx` | Badge HTML attributes, variant, and loading options |
| `BenefitCardProps` | `benefit-card.tsx` | Icon, title, description, visual variant, and class override |
| `BenefitCardGridProps` | `benefit-card.tsx` | Card children, column count, and grid class override |
| `BenefitItem` | `benefit-list.tsx` | Icon, label, placeholder loading state, and typical placeholder value |
| `BenefitListProps` | `benefit-list.tsx` | Custom benefits, trial terms, ordering, alignment, and class override |

## Integration Guidance

### Choosing A Component

- Use `AvatarStack` for multiple people represented in a compact space. Prefer `slots` where adjacent rows must align.
- Use `Badge` for a short status or category label. Choose `holdsContent` when the final text width is known before the value arrives.
- Use `BenefitCard` for a title-and-description explanation, and wrap multiple cards in `BenefitCardGrid` to obtain consistent dividers.
- Use `BenefitList` for short conversion or trial claims near a call to action. Prefer generated trial terms when the copy should stay consistent across pages.

### Loading Consistency

The module supports both explicit loading props and the shared loading scope used by the surrounding UI system. Prefer the loading scope when a complete panel is loading together. Use explicit props when only one component or one benefit item is pending.

For placeholder content, choose `typical` values that approximate the eventual content width. This is especially important for `BenefitItem` labels with dynamic counts and for badges whose final values vary substantially.

### Accessibility And Content

Provide meaningful names for every avatar. Use stable `key` values when names can collide or be blank. Set a domain-specific `label` such as `Hosts` or `Reviewers` rather than relying on the default `Assignees` when the group has another meaning.

Keep benefit titles and labels concise. The list intentionally uses non-breaking label styling, so unusually long labels may require a consumer-level layout decision. When a parent already supplies a group-level explanation, disable avatar face tooltips to avoid duplicate hover announcements.

## Design Invariants

- Avatar overlap is paired with a surface-colored ring.
- The primary avatar remains on top of later avatars.
- Fixed-slot avatar stacks have width independent of the number of people returned.
- Overflow counts include people omitted from the visible sample when `total` is supplied.
- Loading forms preserve the geometry of the final component where content dimensions are known.
- Benefit-card divider logic follows the responsive row layout rather than assuming one fixed grid.
- Trial terms are ordered by caller input and omit unavailable duration data.
- Empty benefit collections produce no wrapper element.

## Maintenance Notes

The module is intentionally narrow and compositional. New behavior should generally be added as a prop or shared styling rule only when it applies to the existing presentation pattern. Data fetching, domain-specific permissions, routing, and persistence belong to the consuming feature rather than these components.

When changing responsive grid behavior, update and test `benefitCardBorderClass` separately from the visual card component. When changing avatar sizing or overlap, keep the avatar diameter, overlap amount, skeleton, overflow circle, and fixed-width calculation synchronized.
