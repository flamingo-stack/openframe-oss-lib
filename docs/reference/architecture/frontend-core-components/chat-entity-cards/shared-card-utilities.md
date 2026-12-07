# Shared Card Utilities

Shared Card Utilities is a small presentation-support module in the OpenFrame frontend component library. It centralizes behaviors that are reused by chat entity cards: navigation target resolution, Open Graph placeholder selection, product-release card data derivation, roadmap voting controls, and task-type icon selection.

The module does not own data fetching or mutations. Instead, it converts runtime context and already-available entity data into predictable props for card components. This keeps individual cards focused on layout while preserving embedder overrides and safe navigation behavior.

## Module Scope

The module contains five public utility surfaces:

| Source | Public surface | Responsibility |
| --- | --- | --- |
| [`use-entity-card-link.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/use-entity-card-link.ts) | `useEntityCardLink`, `UseEntityCardLinkArgs`, `EntityCardLinkProps` | Resolves anchor `target` and `rel` attributes from explicit props or chat runtime navigation. |
| [`use-entity-card-placeholder.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/use-entity-card-placeholder.ts) | `useEntityCardPlaceholder`, `UseEntityCardPlaceholderArgs` | Selects an explicit or runtime-derived OG placeholder URL. |
| [`product-release-card-defaults.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/product-release-card-defaults.ts) | `defaultBuildProductReleaseCardProps`, `buildProductReleaseCardProps`, `ProductReleaseCardDerivedProps` | Converts release API rows into compact or rich card props. |
| [`roadmap-vote-button.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/roadmap-vote-button.tsx) | `RoadmapVoteButton`, `RoadmapVoteButtonProps` | Renders an accessible, loading-aware upvote or downvote button. |
| [`task-type-icon.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/task-type-icon.tsx) | `TaskTypeIcon`, `TaskTypeIconProps` | Maps ClickUp custom item IDs to task-type icons. |

## Architecture Overview

Shared Card Utilities sits between entity-card data or runtime context and reusable card presentation components. Hooks handle context-sensitive decisions, pure builders normalize API data, and visual primitives render interaction or identity cues.

```mermaid
flowchart LR
    EntityData["Entity Data"] --> ReleaseBuilder["Release Prop Builders"]
    ChatRuntime["Chat Runtime"] --> LinkHook["Entity Card Link Hook"]
    PlaceholderRuntime["OG Placeholder Hook"] --> PlaceholderHook["Entity Card Placeholder Hook"]
    ReleaseBuilder --> ReleaseCard["Product Release Card"]
    LinkHook --> EntityCard["Entity Card Anchor"]
    PlaceholderHook --> EntityCard["Entity Card Media"]
    VoteProps["Vote State and Handler"] --> VoteButton["Roadmap Vote Button"]
    TaskId["ClickUp Custom Item ID"] --> TaskIcon["Task Type Icon"]
    VoteButton --> RoadmapCard["Roadmap Card"]
    TaskIcon --> RoadmapCard
```

## Design Principles

### Explicit Overrides Take Precedence

Embedder-provided values are authoritative. The link hook skips runtime resolution when `target` or `rel` is supplied, and the placeholder hook treats even an explicit `null` as an intentional override. This supports chat dispatchers, tests, and hosts that already resolved presentation attributes.

### Runtime Decisions Stay Centralized

Navigation topology depends on the active chat runtime and target platform. `useEntityCardLink` delegates that decision to the runtime-backed navigation helpers instead of requiring every card caller to duplicate platform logic.

### Builders Match Card Variants

Product-release cards have different data requirements by size. The compact builder returns the fields read by the small card, while the rich builder supplies metadata used by the large catalog variant.

### Presentation Components Remain Data-Agnostic

`RoadmapVoteButton` receives its count, active state, disabled state, and click handler. `TaskTypeIcon` receives only a custom item ID. Neither component fetches data or performs domain mutations.

## Navigation Link Resolution

`useEntityCardLink` accepts an `href`, an optional target platform, and optional explicit anchor attributes. It returns a stable pair of `target` and `rel` values suitable for an entity-card link.

### Resolution Order

1. If `target` or `rel` is explicitly provided, return the explicit values.
2. If `target="_blank"` is provided without `rel`, derive a safe relationship value with `newTabRel`.
3. Otherwise, ask the chat runtime to resolve navigation with `navLinkTarget`.
4. Convert the resolved navigation decision into anchor attributes with `newTabAnchorAttrs`.
5. If no runtime is mounted, the shared navigation helpers provide the documented same-tab fallback: both returned values are `undefined`.

The explicit override rule is intentionally based on either prop being defined. Supplying only `rel` therefore also prevents a runtime target decision.

```mermaid
flowchart TD
    Start["useEntityCardLink called"] --> Explicit{{"Target or rel supplied?"}}
    Explicit -->|"Yes"| SafeRel{{"Target is _blank and rel is missing?"}}
    SafeRel -->|"Yes"| Pair["Pair target with safe rel"]
    SafeRel -->|"No"| ExplicitResult["Return explicit attributes"]
    Pair --> ExplicitResult
    Explicit -->|"No"| Runtime["Read chat runtime"]
    Runtime --> Resolve["Resolve navigation target"]
    Resolve --> Anchor["Build target and rel attributes"]
    Anchor --> RuntimeResult["Return derived attributes"]
```

### Security Behavior

When a caller requests a new tab without providing `rel`, the hook derives the safe relationship value through `newTabRel`. This closes the tabnabbing vector by preventing the new page from using `window.opener` to reach the parent page. Explicit caller values remain supported for compatibility.

### Example

```tsx
const link = useEntityCardLink({
  href: item.href,
  targetPlatform: item.platform,
});

return <a href={item.href} target={link.target} rel={link.rel}>{item.title}</a>;
```

## OG Placeholder Resolution

`useEntityCardPlaceholder` is a narrow adapter around the shared `useOgPlaceholderUrl` hook. It standardizes placeholder inputs for entity cards without duplicating URL construction.

Its inputs are:

- `title`: the entity label used in the placeholder.
- `placeholderUrl`: an optional explicit URL. Both a string and `null` are intentional overrides.
- `siteName`: optional supporting site label, defaulting to an empty string.
- `aspect`: either `wide` or `square`, defaulting to `wide`.

The returned value is either a URL or `null`.

```mermaid
flowchart TD
    PlaceholderStart["Placeholder hook called"] --> Derive["Derive URL from title, site name, and aspect"]
    PlaceholderStart --> Override{{"placeholderUrl is defined?"}}
    Override -->|"Yes, including null"| ExplicitPlaceholder["Return explicit value"]
    Override -->|"No"| DerivedPlaceholder["Return derived URL"]
    Derive --> DerivedPlaceholder
```

This design gives catalog-style cards a wide default while allowing compact inline cards to request a square image. It also ensures that dispatch and test code can disable placeholders explicitly by passing `null`.

## Product-Release Prop Builders

The release utilities provide two builders because compact chat cards and large catalog cards have different presentation contracts.

### Compact Builder

`defaultBuildProductReleaseCardProps` reads a permissive release-row shape and returns:

- `coverImage`
- `hasVideoCover`
- `formattedDate`

Cover selection is deliberately a compact-card heuristic:

1. If a main video or YouTube URL exists, prefer `main_video_thumbnail`.
2. Otherwise prefer `highlight_video_thumbnail` when available.
3. Fall back to `featured_image`, then `og_image_url`.
4. Return `null` when no candidate exists.

The video flag is true when `main_video_url` or `youtube_url` is present. Release dates are formatted with `formatReleaseDate`, which handles date-only values without the timezone shift caused by constructing a JavaScript `Date` directly from a `YYYY-MM-DD` string.

### Rich Builder

`buildProductReleaseCardProps` supplies the full `ProductReleaseCardDerivedProps` contract for the large variant:

- Cover and video metadata from `resolveReleaseCover`.
- A timezone-safe formatted release date.
- A validated release type from `major`, `minor`, `patch`, `beta`, or `alpha`.
- The release status when present.
- Badge color derived from the validated release type.
- A default view count of zero.
- A normalized author object when an author exists.
- Counts for features, fixes, improvements, and breaking changes.

Unknown release-type strings are represented as `undefined`, allowing the card to show its own placeholder rather than presenting an unsupported badge value.

```mermaid
flowchart TD
    ReleaseRow["Release API Row"] --> Compact["Compact Builder"]
    ReleaseRow --> Rich["Rich Builder"]
    Compact --> CompactFields["Cover, video flag, formatted date"]
    Rich --> Cover["Resolve cover"]
    Rich --> Type["Validate type and derive badge color"]
    Rich --> Counts["Count changelog arrays"]
    Rich --> Author["Normalize author"]
    Cover --> RichProps["Rich card props"]
    Type --> RichProps
    Counts --> RichProps
    Author --> RichProps
    CompactFields --> SmallCard["Small Product Release Card"]
    RichProps --> LargeCard["Large Product Release Card"]
```

### Builder Selection

The compact builder is appropriate for small chat cards and for embedders that do not provide a richer builder. The rich builder is the default for `ProductReleasesView`, where type, status, author, view count, and changelog cells are displayed. Hosts that need hub-specific cover behavior or additional metadata can provide their own builder through the surrounding view's extension point.

## Roadmap Vote Button

`RoadmapVoteButton` is a controlled presentation component. Its parent owns voting state and supplies `onClick`; the button only renders the current state.

### Props

| Prop | Meaning |
| --- | --- |
| `voteType` | Selects the up or down icon. |
| `count` | Current vote count. |
| `isActive` | Applies the active background treatment. |
| `onClick` | Parent-owned vote action. |
| `disabled` | Prevents interaction and applies disabled styling. |
| `showCount` | Hides the count when false. |
| `color` | Passes an icon color to the selected icon. |
| `className` | Adds caller-provided styling. |

The component uses the shared `Button`, icon, skeleton, class-name, and loading-scope primitives. Inside a loading scope, the button is removed from keyboard focus and accessibility announcement with `tabIndex: -1` and `aria-hidden`. The icon remains visible while only the count is replaced with a text-line skeleton. Outside a loading scope, the count is rendered normally.

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Active: isActive is true
    Ready --> Disabled: disabled is true
    Active --> Ready: isActive is false
    Ready --> Loading: loading scope starts
    Active --> Loading: loading scope starts
    Loading --> Ready: loading scope ends
    Disabled --> Ready: disabled is false
```

The button does not enforce vote exclusivity, call an API, or update the count. Those responsibilities belong to the parent card or voting hook.

## Task-Type Icon Mapping

`TaskTypeIcon` translates ClickUp `custom_item_id` values through the canonical `CUSTOM_ITEM_ID` map from the adjacent task-type utility. It then selects a Lucide icon using a switch statement.

Supported semantic mappings include:

| Task type | Icon |
| --- | --- |
| Bug | `Bug` |
| Request | `Inbox` |
| Feature | `Sparkles` |
| Story | `BookOpen` |
| Epic | `Trophy` |
| Component | `Component` |
| Initiative | `Flag` |
| Milestone | `Goal` |
| Subtask | `ListTodo` |
| Form | `FileText` |
| Recurring | `Repeat` |
| Plan and strategy | `Compass` |
| Task, unknown, or missing ID | `CheckSquare` |

The default branch is intentionally conservative: new or missing IDs still produce a meaningful task icon rather than a broken image or empty slot. The rendered icon is marked `aria-hidden="true"` because the surrounding card should provide the textual task context.

## Component Interaction

The following interaction model shows how a roadmap card can combine the module's independent primitives without coupling them together.

```mermaid
sequenceDiagram
    participant Card as Roadmap Card
    participant CardLink as Entity Card Link Hook
    participant ChatRuntime as Chat Runtime
    participant TaskIcon as Task Type Icon
    participant VoteButton as Roadmap Vote Button
    Card->>CardLink: Provide href and target platform
    CardLink->>ChatRuntime: Resolve navigation decision
    ChatRuntime-->>CardLink: Return same-tab or new-tab decision
    CardLink-->>Card: Return target and rel
    Card->>TaskIcon: Provide custom item ID
    TaskIcon-->>Card: Render task-type icon
    Card->>VoteButton: Provide count, active state, and handler
    VoteButton-->>Card: Invoke parent handler on click
```

## Data and Error Boundaries

Shared Card Utilities intentionally uses tolerant input handling:

- Release builders cast unknown rows to minimal local shapes and use nullish fallbacks.
- Missing release images result in `null`, not an invalid URL.
- Missing release dates result in an empty formatted string.
- Unknown release types result in `undefined` and an undefined badge color.
- Missing authors are represented as `undefined`.
- Missing or unknown ClickUp item IDs use the generic task icon.
- Missing chat runtime navigation falls back to same-tab attributes.
- Explicit `null` placeholder values disable derived placeholder generation.

These boundaries keep malformed or legacy API fields from breaking card rendering while leaving the final visual fallback to the consuming card.

## Performance Characteristics

`useEntityCardLink` memoizes its result using the explicit props, URL, target platform, and runtime as dependencies. The placeholder hook delegates derivation to the shared OG-placeholder hook, preserving the common URL-construction and memoization path. The prop builders and icon mapping are synchronous and do not perform network work.

## Integration Guidance

When adding a card that uses these utilities:

1. Use `useEntityCardLink` rather than calculating `target` and `rel` independently.
2. Pass explicit link attributes only when the caller is intentionally overriding runtime navigation.
3. Use `useEntityCardPlaceholder` for card media placeholders so `null` remains a supported opt-out.
4. Select the compact or rich release builder based on the card variant.
5. Keep vote mutations in the parent or a dedicated voting hook and pass a controlled handler to `RoadmapVoteButton`.
6. Pass the canonical ClickUp custom item ID to `TaskTypeIcon`; do not duplicate the ID-to-icon mapping in a card.
7. Preserve the fallback behavior for unknown data so cards remain renderable during API evolution.

## Source Dependencies

The module delegates specialized behavior to existing shared frontend primitives rather than reimplementing them:

- Chat runtime context supplies navigation decisions.
- Navigation helpers construct target and relationship attributes.
- OG-placeholder hooks build placeholder URLs.
- Date formatters handle release-date presentation.
- Release-cover and release-badge utilities normalize release media and type styling.
- ClickUp task-type utilities provide the canonical custom-item ID map.
- Shared UI primitives provide buttons, icons, loading scopes, skeletons, and class composition.

For implementation details, refer to the linked source files in [Module Scope](#module-scope).