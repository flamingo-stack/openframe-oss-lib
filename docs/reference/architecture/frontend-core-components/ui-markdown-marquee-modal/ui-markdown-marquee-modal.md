# Ui Markdown Marquee Modal

The Ui Markdown Marquee Modal module groups reusable frontend primitives for authored Markdown, streamed chat content, animated content walls, modal dismissal safety, and adjacent presentation surfaces. Its center of gravity is the unified Markdown pipeline: editors produce Markdown, renderers sanitize and transform it, and visual surfaces present dynamic content without sacrificing accessibility or layout stability.

## Purpose and Scope

The module provides five related capabilities:

- **Markdown authoring:** `MarkdownEditor` supplies a dynamically loaded editor with live preview, toolbar commands, link editing, uploads, paste-to-upload behavior, resizing, and loading skeletons.
- **Markdown rendering:** `MarkdownEngine` is the single parsing path used by simple and rich compositions. It handles GFM, line breaks, raw HTML, sanitization, safe URLs, heading anchors, Mermaid fences, code highlighting, media policy, skeletons, and streaming.
- **Rich content composition:** `RichMarkdownRenderer` adds shortcode expansion, media embeds, internal documentation-link resolution, and authored-content media support without duplicating the engine.
- **Motion and presentation:** `MarqueeWall`, `PhotoWall`, `NotificationStack`, and `PhoneFrame` support looping content, responsive photo layouts, lock-screen demonstrations, and reduced-motion behavior.
- **Modal and surrounding UI support:** guarded close flows, legacy modal primitives, overlay-open coordination, QR presentation, action menus, loaders, badges, people cells, phone input, numbered steps, and product-screen framing provide the surrounding interaction patterns.

The detailed Markdown rendering documentation is available in [Markdown Rendering](markdown-rendering.md).

## Architecture Overview

```mermaid
flowchart LR
    Author["Markdown Editor"] --> Source["Markdown Source"]
    Source --> Simple["Simple Markdown Renderer"]
    Source --> Rich["Rich Markdown Renderer"]
    Simple --> Engine["Unified Markdown Engine"]
    Rich --> Engine
    Engine --> Sanitize["Sanitize and URL Policy"]
    Engine --> Components["Base Component Renderers"]
    Engine --> Stream["Streaming Block Renderer"]
    Components --> Output["Safe Rendered Content"]
    Sanitize --> Output
    Stream --> Output
    Output --> Visual["UI and Content Surfaces"]
    Visual --> Marquee["Marquee and Photo Walls"]
    Visual --> Modal["Modal and Overlay Flows"]
```

## Component Relationships

```mermaid
flowchart TD
    MarkdownEditor["Markdown Editor"] --> LinkCommand["Link Command and Dialog"]
    MarkdownEditor --> Uploads["File Upload and Paste Handling"]
    MarkdownEditor --> Preview["Live Preview"]
    Preview --> MarkdownEngine["Markdown Engine"]
    MarkdownEngine --> BaseComponents["Standard Leaf and Block Components"]
    MarkdownEngine --> Safety["Raw HTML and Media Safety"]
    MarkdownEngine --> HeadingIds["Stable Heading IDs"]
    MarkdownEngine --> Streaming["Atomic Streaming Blocks"]
    RichRenderer["Rich Markdown Renderer"] --> MarkdownEngine
    RichRenderer --> EmbedOverrides["Embed Overrides"]
    MarqueeWall["Marquee Wall"] --> MarqueeEngine["Shared Marquee Engine"]
    PhotoWall["Photo Wall"] --> MarqueeWall
    ModalGuard["Guarded Close"] --> Confirm["Promise-Based Confirmation"]
    OverlayRegistry["Overlay Open Registry"] --> Surface["Surface Motion Coordination"]
```

## Markdown Authoring

### Markdown Editor

`MarkdownEditor` is a client-only wrapper around `@uiw/react-md-editor`, loaded without server rendering. Its public contract is controlled by `MarkdownEditorProps`:

- `value` and `onChange` make the editor controlled.
- `height` and `minHeight` control the initial and minimum dimensions.
- `placeholder`, `disabled`, and `className` integrate it into forms.
- `renderPreview` can replace the vendor preview with application content.
- `onUploadFile` enables the upload toolbar command and image paste handling.
- `onFileUploaded` observes the inserted public URL after a successful upload.

Uploads are inserted at the current textarea selection. Images become Markdown image syntax; other supported files become links. Failed uploads remain inside the editor flow and report status below the editor instead of rejecting into an uncaught UI error.

The editor injects its CSS once per mounted instance, aligns vendor colors with ODS tokens, preserves dropdown overflow, and keeps the resize handle usable. Dynamic import and Suspense fallbacks use a height-aware field skeleton so loading does not move the surrounding form.

### Link Editing

The shared link command replaces the vendor link command and supports both new and existing links. It detects Markdown and HTML links at the caret, seeds selected text into the dialog, and writes the result through the editor text API as one undoable edit.

The dialog edits:

- Link text.
- URL.
- Search-engine relationship: Follow, Nofollow, Sponsored, or UGC.
- Removal of an existing link.

Empty URLs cannot be submitted. The state is re-seeded when the modal opens for a different selection while the dialog remains mounted.

## Markdown Rendering Pipeline

`MarkdownEngine` is the single rendering pipeline for chat, documentation, knowledge-base, legal, release, and administrative content. Its processing order is intentionally load-bearing:

1. Optional composition preprocessing.
2. Streaming-tail fence completion when streaming is enabled.
3. Escaping of unknown HTML tags before parsing.
4. GFM and line-break remark plugins, plus caller plugins.
5. Raw HTML parsing.
6. Allow-list sanitization.
7. Defense-in-depth unsafe-content stripping.
8. Bare-fence labeling and conditional syntax highlighting.
9. Safe URL transformation.
10. Base renderers with caller overrides applied last.

```mermaid
sequenceDiagram
    participant Caller
    participant Engine as "Markdown Engine"
    participant Prepass as "Preprocess and Escape"
    participant Unified as "Remark and Rehype"
    participant Renderers as "Component Renderers"
    Caller->>Engine: Provide content and composition options
    Engine->>Prepass: Normalize source and complete stream tail
    Prepass->>Unified: Pass protected Markdown
    Unified->>Unified: Parse GFM, raw HTML, and sanitized HAST
    Unified->>Renderers: Render headings, links, media, tables, and code
    Renderers-->>Caller: Safe React content or loading skeleton
```

### Safety Model

The sanitizer is shared by all engine consumers. It combines an effective tag allowlist with attribute filtering and a second unsafe-content pass. The pipeline removes or neutralizes:

- Event-handler attributes.
- JavaScript and data URL schemes.
- `iframe` source documents.
- Dangerous media origins when remote media is disabled.
- CSS positioning and resource-loading declarations.
- Untrusted classes that could apply application layout utilities.
- Script-like, plugin, metadata, and embedded-document elements.

Unknown tags are escaped before `rehype-raw` so prose emitted by a model cannot accidentally become a React element. Raw-text tags such as `textarea`, `iframe`, and `title` receive additional handling so an unclosed opener cannot swallow the rest of the document.

Simple rendering intentionally does not expose remote-media or extra-HTML widening. Rich rendering opts into authored-content tags such as video, source, and iframe, and allows remote media because published content needs those capabilities.

### Headings, Links, and Media

Heading IDs are computed from the processed source and looked up by source line rather than generated during render. This keeps IDs stable under React Strict Mode, memoized streaming blocks, duplicate headings, and backend-provided section IDs.

Base links support:

- Broken-link badges.
- Internal documentation navigation and optional server-side resolution.
- Same-page anchors that account for the sticky header.
- Record links through the record-aware URL transform.
- Preserved authored SEO relationship values with safe external-link behavior.

Images are authenticated where appropriate, constrained to an inline size cap, and suppressed until a usable source exists. When untrusted content references an external image, video, or diagram, `ExternalMediaNotice` explains the blocked origin instead of loading it.

### Simple And Rich Compositions

`SimpleMarkdownRenderer` is a type-narrowed alias of the memoized engine. It preserves the chat-safe surface and allows callers to add remark plugins or component overrides without widening the sanitizer.

`RichMarkdownRenderer` owns the authored-content policy. It provides a runtime for embed endpoints and image transforms, processes shortcodes, supplies rich embed overrides, resolves internal documentation links through a validated fetch response, and uses article typography. Rich overrides support YouTube, Reddit, Twitter or X, LinkedIn, Figma, Claude, Open Graph previews, raw video, raw iframe, and Markdown image surfaces.

## Streaming Behavior

Streaming rendering splits content only at boundaries that can be proven safe. Completed atomic blocks may be memoized; the trailing block is always live. Reference definitions, footnotes, list-sensitive content, and uncertain raw HTML remain non-memoizable.

The engine:

- Completes only unterminated fenced code blocks.
- Preserves fence marker type and length.
- Avoids auto-closing ambiguous emphasis and links.
- Uses line offsets so block-local parser positions resolve against document-wide heading IDs.
- Performs one authoritative whole-document parse when streaming ends.
- Uses an aria-live wrapper to announce coherent additions rather than every token.

This design favors structural correctness over maximum cache reuse and allows late reference definitions, footnotes, and list numbering to settle correctly.

## Marquee And Visual Surfaces

### Marquee Wall

`MarqueeWall` renders one primary track and, only when content overflows, a clone track driven by the shared marquee engine. It supports horizontal or vertical movement, reverse direction, edge fades, pause-on-hover, reduced-motion fallback, viewport gating, and optional pointer or wheel drag scrolling.

The structural and runtime gates are separate:

- Structural mounting depends on animated mode, available overflow, and reduced-motion preference.
- Runtime movement depends on `animate`, viewport visibility, autoplay state, hover, and drag suppression.

This separation lets a paused wall freeze in place without snapping back to its origin. `MarqueeSyncController` elects one driver among paired walls and fans out positions to every member. `MarqueeTrackOffset`, `getMarqueeTrackOffset`, and clone-twin helpers support FLIP morph correction across remounts.

### Photo Wall

`PhotoWall` builds vertical marquee columns from a plain image list. It measures natural orientation, classifies images as tall, wide, or square, distributes them among the shortest columns, repeats columns until they exceed the viewport, and alternates neighboring direction and speed. Loading placeholders hold the layout until dimensions are known; failed images are omitted.

### Notification Stack And Phone Frame

`NotificationStack` presents newest-first notifications, keeps a configurable number expanded, then folds older entries one at a time. Framer Motion transitions are disabled or reduced when the user prefers reduced motion.

`PhoneFrame` provides a decorative lock-screen composition with localized date and time, notification content, status-bar glyphs, shortcuts, and a home indicator. Server rendering leaves time fields empty in a stable box to avoid hydration mismatch.

## Modal And Overlay Support

### Guarded Close

`useConfirm` implements a promise-based confirmation dialog using the shared modal system. It handles concurrent requests, resolves pending confirmation as false on unmount, and prevents a second request from overwriting an active one.

`useGuardedClose` applies that confirmation only when a form is dirty. The returned close handler should be connected to every dismissal path, including the modal close callback and Cancel button. `UnsavedChangesChip` provides the persistent status signal.

### Modal Primitives

The legacy `Modal` family remains available for compact dialogs and confirmation flows, but is deprecated in favor of `ModalV2`, which owns sizing, focus trapping, Escape stacking, and keyboard-inset behavior. The legacy modal still portals to `document.body`, locks page scrolling through React Aria, closes on Escape, and renders its content, header, body, and footer with stable flex and overflow rules.

### Overlay Open Registry

`OverlayOpenRegistryProvider` maintains a surface-scoped count of open menus and popovers. Consumers call `useReportOverlayOpen` for each overlay. The surface receives callbacks only on transitions between zero and nonzero overlays, allowing streaming or auto-scroll surfaces to stop moving the ground while an anchored menu remains open.

## Supporting UI Primitives

The module tree also includes reusable presentation contracts that commonly surround Markdown, modal, and visual surfaces:

- `MobileAppQr` renders server-provided QR artwork and URL metadata with an accessible label.
- `MoreActionsMenu` provides a deprecated ellipsis menu supporting buttons, links, disabled items, danger styling, controlled state, and custom triggers.
- `PageLoader` and its compact form provide ODS-branded full-page and inline loading states.
- `PaletteBadge` maps validated palette keys to standard status badges and rejects arbitrary colors.
- `PersonCell` and `PeopleCell` standardize avatar, name, secondary text, tooltip, and loading behavior in dense lists.
- `PhoneInput` combines country selection with debounced, country-aware phone validation.
- `NumberedStep` and `StepNumber` provide current-state styling and loading skeletons for procedural content.
- `ProductScreenFrame` displays an inert product UI as a responsive marketing image, scaling from a design width while keeping portal and collision boundaries inside the frame.

## Accessibility And Resilience

The module consistently treats accessibility and failure behavior as part of the component contracts:

- Reduced-motion preferences disable or simplify marquee and notification animation.
- Loading skeletons preserve the dimensions of editors, Markdown bodies, people cells, steps, photos, and product screens.
- Cloned marquee content is hidden from assistive technology and its focusable descendants are suppressed.
- Modal confirmation resolves safely when its host disappears.
- External media is explained rather than silently omitted or loaded without consent.
- Decorative phone, photo, and product-screen surfaces expose appropriate hidden or labeled behavior.
- Streaming announcements are grouped into coherent additions.

## Integration Guidance

1. Use `MarkdownEditor` for controlled authoring and provide `onUploadFile` only when the host can return a public URL.
2. Use `SimpleMarkdownRenderer` for chat-safe content and `RichMarkdownRenderer` for authored content requiring embeds or remote media.
3. Extend rendering through engine plugins and overrides rather than creating a second Markdown parser or sanitizer.
4. Keep `content`, plugins, and override objects stable where possible so memoization can prevent unnecessary reparses.
5. Use `MarqueeWall` for looping content and `PhotoWall` when image orientation should drive layout; do not create a second transform loop.
6. Use guarded close for every dirty modal dismissal path.
7. Register anchored overlays with the nearest overlay registry when the surrounding surface auto-scrolls or streams.
8. Verify reduced-motion and no-JavaScript loading states when adding new visual surfaces.

## Public Artifacts

The repository publishes the frontend package as `@flamingo-stack/openframe-frontend-core` version `0.0.108`. The OpenFrame OSS Frontend consumes the package through the pinned package preview URL recorded by the repository ecosystem graph. Changes to exported types or component behavior can therefore affect another repository and should be treated as cross-repository API changes.
