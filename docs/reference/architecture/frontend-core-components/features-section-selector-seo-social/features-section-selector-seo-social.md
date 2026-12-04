# Features Section Selector Seo Social

## Overview

The Features Section Selector Seo Social module is a small set of reusable React and TypeScript building blocks from the OpenFrame frontend component library. It groups four related concerns:

- Selecting one section from a set of navigable options.
- Rendering selectable options with consistent field styling.
- Editing search-engine metadata and Open Graph media with a live preview.
- Managing configurable social profile links and their visibility.

The module is presentation-focused. Parent screens own persistence, API calls, routing, upload endpoints, and domain-specific validation. The components expose controlled props and callbacks so they can be embedded in content editors, administration forms, and other feature workflows.

## Package Context

The components are located under `openframe-frontend-core/src/components/features` and are published as part of the frontend component library artifact `@flamingo-stack/openframe-frontend-core`. The module uses shared controls and utilities from the same library, including buttons, fields, inputs, badges, image shims, social-icon resolution, media-type constants, and SEO length constants.

At runtime, the module is client-side React code. The selector and editor maintain small pieces of ephemeral UI state locally, while the actual selected section, metadata values, links, and uploaded URLs remain controlled by their callers.

## Architecture Overview

```mermaid
flowchart LR
    Consumer["Feature Screen or Content Editor"] --> Selector["SectionSelector"]
    Consumer --> Choice["SelectButton"]
    Consumer --> Seo["SEOEditorPreview"]
    Consumer --> Social["SocialLinksManager"]
    Selector --> Button["Shared Button and StatusBadge"]
    Choice --> FieldUi["Shared Button, Tag, and Image"]
    Seo --> SeoUi["Shared Field, Input, Textarea, Image, and AI Badges"]
    Social --> SocialUi["Shared Select, Input, Button, and Social Icons"]
    Seo --> Constants["SEO and Media Utilities"]
    Social --> PlatformUtils["Social Platform Normalization"]
```

Each component has a narrow responsibility:

| Component | Primary responsibility | State ownership |
| --- | --- | --- |
| `SectionSelector` | Navigate between one active section and expose keyboard-accessible tabs | Active section is controlled; scroll position is local |
| `SelectButton` | Present one selectable option with optional icon, image, description, tag, and selected state | Selection is controlled by the parent |
| `SEOEditorPreview` | Edit SEO fields, upload or remove an Open Graph image, and render fallback-aware preview data | Field values are controlled; upload and image-error state is local |
| `SocialLinksManager` | Add, edit, remove, and classify social profile links | Link collection is controlled; row operations are local transformations |

## Component Interaction Model

```mermaid
sequenceDiagram
    participant Parent as "Parent Form"
    participant Selector as "SectionSelector"
    participant Seo as "SEOEditorPreview"
    participant Social as "SocialLinksManager"
    participant Upload as "Upload Endpoint"

    Parent->>Selector: Provide sections and activeSection
    Selector->>Parent: onSectionChange(sectionId)
    Parent->>Seo: Provide SEO values and source content
    Seo->>Parent: Field change callback
    Parent->>Seo: Provide upload handler
    Seo->>Upload: Upload selected image
    Upload-->>Seo: Return image URL
    Seo->>Parent: onOgImageUrlChange(url)
    Parent->>Social: Provide links and platform definitions
    Social->>Parent: onChange(updatedLinks)
```

## Section Selection

### Section Item Model

`SectionItem` describes one selectable section. It requires a stable `id` and visible `title`, and can optionally provide a subtitle, description, number, disabled state, leading icon, status badge, and positional screenshots. The screenshots metadata is part of the public model for consumers that associate section choices with visual examples, although the selector itself does not render those screenshots.

`SectionSelectorProps` accepts:

- `sections`: the complete ordered list.
- `activeSection`: the currently selected section identifier.
- `onSectionChange`: the callback used for mouse, keyboard, and programmatic selection.
- `disabled`: a global disabled switch.
- `layout`: `vertical` or `wrap`.
- `buttonWidth`: `auto`, `full`, or `responsive`.
- `minHeight`, `className`, `buttonClassName`, and `activeButtonClassName` for layout and styling customization.
- `showDescription` to control descriptions in the vertical presentation.

### Responsive Behavior

The default `vertical` layout changes behavior by viewport size. Below the large breakpoint, it becomes a horizontally scrollable, non-wrapping strip of compact tabs. At the large breakpoint, it becomes a vertical side list with fuller cards and optional descriptions. The `wrap` layout remains a wrapping set of options and displays titles plus optional subtitles.

When the active section changes, the component finds the selected tab and adjusts only the selector's horizontal scroll position. It intentionally avoids `scrollIntoView`, which could scroll an ancestor page or embedded preview unexpectedly. The active tab is centered when the strip is wider than its viewport.

### Accessibility and Keyboard Navigation

The selector renders a WAI-ARIA `tablist`, and each internal section button has `role="tab"` and an `aria-selected` state. Disabled sections are excluded from keyboard navigation. Roving tabindex ensures that only the active enabled section, or the first enabled section when the requested active ID is unavailable, is reached by normal Tab navigation.

Keyboard behavior includes:

- Arrow Right and Arrow Down: move forward.
- Arrow Left and Arrow Up: move backward.
- Home: select the first enabled section.
- End: select the last enabled section.

After a keyboard selection, the component schedules focus on the newly selected tab with `requestAnimationFrame`. This keeps focus aligned with the controlled selection after the parent re-renders.

## Selectable Option Presentation

`SelectButtonProps` defines a single option field. It supports a title, optional description, selected and disabled states, an icon or fixed-size image, a tag, a tag variant, an `onClick` callback, and custom classes.

`SelectButton` is implemented with `React.forwardRef`, allowing a parent to focus the underlying button. It exposes `role="option"` and `aria-selected` rather than managing a selection collection itself. The selected state changes the icon and description accent colors and adds a check-circle indicator. Descriptions are hidden on smaller layouts and shown at the medium breakpoint, while titles remain truncated with the complete value available through the title attribute.

The image path uses the library's Next Image shim and a fixed logo-size constant. Images are marked unoptimized, making this component suitable for externally managed image URLs where the parent already controls the source.

## SEO Editor and Open Graph Preview

### Controlled SEO Fields

`SEOEditorPreviewProps` requires string values for the SEO title, SEO description, keywords, Open Graph image URL, source title, source summary, and featured image. Keeping these values as strings avoids undefined-state branching in consumers and makes the component suitable for form libraries and controlled editors.

The component emits independent callbacks for each editable value:

- `onSeoTitleChange`
- `onSeoDescriptionChange`
- `onSeoKeywordsChange`
- `onOgImageUrlChange`

An optional `onOgImageUpload` callback lets the parent supply the API-specific upload implementation. The editor only handles file selection, loading state, callback invocation, and writing the returned URL back through `onOgImageUrlChange`.

### Length Budgets and AI Metadata

The title and description use shared server-safe constants for maximum lengths. The editor displays a live character counter and marks over-limit values invalid. The input controls also receive `maxLength`, while the explicit length check still protects the UI when a value is populated programmatically.

Optional confidence scores add an AI-generated badge and a confidence badge to the corresponding field labels. The editor does not calculate confidence or generate content; those responsibilities remain with the parent or its service layer.

### Open Graph Image Lifecycle

The image area chooses an image in this order:

1. The explicit `ogImageUrl`.
2. The `featuredImage` fallback.
3. An empty upload state when neither is available.

When an image fails to load, local `imageError` state switches the editor and preview to their no-image states. If uploading is enabled, the user can replace an existing image or choose one from the empty drop-style area. The accepted file types come from the shared image media-type constant. Upload failures are logged and loading state is cleared, but the component deliberately leaves user-facing error presentation to the parent application.

The upload and description controls share a fixed 280-pixel desktop height so the two columns remain aligned. Removing an Open Graph image clears only the explicit URL; the featured image can then become the visible fallback.

### Live Social Preview

The preview card displays the effective title, description, and image rather than only explicitly saved fields:

- SEO title, otherwise the source title, otherwise `Untitled`.
- SEO description, otherwise the source summary, otherwise `No description`.
- Open Graph image, otherwise the featured image.

The domain defaults to `openmsp.ai` and can be overridden through `domain`. Fallback indicators identify which source values are currently being used, helping editors distinguish saved metadata from derived preview content.

```mermaid
flowchart TD
    Start["Render SEO Editor"] --> TitleCheck{{"SEO title present?"}}
    TitleCheck -->|"yes"| TitleExplicit["Use SEO title"]
    TitleCheck -->|"no"| TitleFallback["Use source title or Untitled"]
    DescCheck{{"SEO description present?"}} --> DescExplicit["Use SEO description"]
    DescCheck --> DescFallback["Use source summary or No description"]
    ImageCheck{{"OG image present?"}} --> ImageExplicit["Use OG image"]
    ImageCheck --> ImageFallback["Use featured image or no image"]
    TitleExplicit --> Preview["Render social preview"]
    TitleFallback --> Preview
    DescExplicit --> Preview
    DescFallback --> Preview
    ImageExplicit --> Preview
    ImageFallback --> Preview
```

## Social Link Management

### Data Model

`SocialLink` contains a platform identifier and profile URL, with optional username and visibility. Visibility defaults to `external` and can be set to `internal`; the component documents that internal links are rendered only on the company hub when enforced by the server.

`SocialPlatform` represents dynamic platform configuration. It includes an ID, internal name, display name, icon name, optional URL pattern and placeholder, and an enabled flag. Platform definitions are supplied by the caller. The default platform list is intentionally empty, encouraging applications to load authoritative platform data instead of relying on a hard-coded catalog.

### Row Operations

`SocialLinksManager` treats `links` as controlled state and sends immutable array updates through `onChange`:

- Add creates a blank link using the first configured platform, or `website` when no platform is available.
- Update changes a single field on one row.
- Remove filters a row out by index.
- Changing visibility writes `external` or `internal` to the link.

The platform selector uses the platform's display name while storing its configured name. The URL placeholder comes from the platform configuration and falls back to `Profile URL`.

### Icon Resolution and Interaction Details

For each row, the component prefers the database-provided `icon_name`, then falls back to the link platform value. It normalizes that key with the shared social-platform utility and resolves the icon through the shared social icon registry. Missing or unsupported icon keys render no icon without breaking the row.

The URL input prevents Enter from bubbling or submitting a surrounding form. The remove control uses the error styling token, and an empty collection presents a concise empty state before the full-width Add Social Link action.

## State and Integration Boundaries

```mermaid
flowchart LR
    FormState["Parent Controlled State"] --> SectionState["activeSection"]
    FormState --> SeoState["SEO strings and image URL"]
    FormState --> LinkState["Social link array"]
    SectionState --> Selector["SectionSelector"]
    Selector --> SectionCallback["onSectionChange"]
    SeoState --> SeoEditor["SEOEditorPreview"]
    SeoEditor --> SeoCallbacks["Field callbacks"]
    LinkState --> LinkManager["SocialLinksManager"]
    LinkManager --> LinkCallback["onChange"]
    SeoEditor --> UploadBoundary["Parent upload handler"]
    UploadBoundary --> UploadService["Application API"]
```

The integration boundary is deliberate:

- Components do not fetch section, platform, or content data.
- Components do not persist selections, metadata, or links.
- Upload authentication and endpoint construction stay outside the SEO editor.
- Server-side enforcement of social-link visibility remains outside the social link form.
- Shared constants and utilities provide consistency, but parent screens decide when and how values are saved.

## Usage Guidance

1. Use stable section IDs and keep `activeSection` synchronized with the parent state.
2. Provide at least one enabled section when keyboard navigation is expected.
3. Use `layout="vertical"` for side navigation that becomes a mobile strip, and `layout="wrap"` for compact option groups.
4. Keep SEO fields controlled and initialize every required value to an empty string.
5. Supply `onOgImageUpload` only when the parent can return a durable image URL.
6. Treat the SEO preview as a representation of effective fallback values, not as a guarantee of the final rendering behavior of every social network.
7. Supply platform definitions from the authoritative configuration source, including normalized icon names and placeholders.
8. Persist link visibility server-side and do not rely on the form's visibility selector as an authorization boundary.

## Limitations and Maintenance Notes

- `SectionItem.screenshots` is modeled for consumers but is not rendered by `SectionSelector`.
- The selector assumes the parent updates `activeSection` after `onSectionChange`; it does not maintain a second active-selection state.
- The SEO editor logs upload errors to the console instead of rendering an inline upload error.
- Image failure state is local and is not reset automatically when a different URL is supplied after a failure.
- `SocialLinksManager` does not itself validate URL syntax, platform URL patterns, duplicate links, or the `enabled` flag; those policies belong to the consuming form or server.
- The social link list uses array indexes as row keys, so callers should avoid depending on per-row local state inside this component.

## Source Components

The module is defined by these source files:

- `openframe-frontend-core/src/components/features/section-selector.tsx`
- `openframe-frontend-core/src/components/features/select-button.tsx`
- `openframe-frontend-core/src/components/features/seo-editor-preview.tsx`
- `openframe-frontend-core/src/components/features/social-links-manager.tsx`
