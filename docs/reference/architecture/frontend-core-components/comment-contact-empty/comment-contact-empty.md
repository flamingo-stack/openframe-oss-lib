# Comment Contact Empty

## Overview

The Comment Contact Empty module is a focused group of reusable React and TypeScript contracts for public-facing interaction surfaces in the OpenFrame frontend library. It brings together four related concerns:

- Comment cards and threaded discussions.
- A shared comment composer for new comments and replies.
- A configurable contact form for public contact and support-ticket flows.
- Empty, vendor-placeholder, and FAQ presentation primitives.

The module is implemented in the `openframe-frontend-core` package and exposes data shapes and component props that let host applications supply business rules, API calls, navigation, authorization, and surface-specific actions without duplicating presentation logic.

## Module Boundaries

The module contains nine documented core components across six source files:

| Source file | Public component or type | Responsibility |
| --- | --- | --- |
| `src/components/comment-card.tsx` | `CommentCardComment` | Shared comment data contract for vendor, design-document, and prompt surfaces. |
| `src/components/comment-composer.tsx` | `CommentComposerDraft` | Title and body values emitted by the composer. |
| `src/components/comment-composer.tsx` | `CommentComposerProps` | Configuration contract for creating comments or replies. |
| `src/components/comment-thread.tsx` | `ThreadComment` | Root comment plus its single-level replies. |
| `src/components/comment-thread.tsx` | `CommentThreadProps` | Thread rendering, reply, deletion, badges, and action integration. |
| `src/components/contact/contact-form.tsx` | `ContactFormProps` | Configuration contract for contact and ticket forms. |
| `src/components/empty-state.tsx` | `EmptyStateProps` | Empty-result content, navigation, filter reset, and CTA configuration. |
| `src/components/empty-vendor-icon.tsx` | `EmptyVendorIconProps` | Optional styling contract for the vendor placeholder icon. |
| `src/components/faq-accordion.tsx` | `FaqItem` | FAQ question-and-answer data contract. |

The module does not own backend persistence or domain authorization. Those behaviors enter through callbacks and props. This keeps the components usable across products and prevents vendor, ticket, or design-document rules from leaking into generic UI code.

## Architecture Overview

The components form a layered presentation model. Data contracts sit at the boundary, the comment primitives compose into threads, and host callbacks provide side effects.

```mermaid
flowchart TD
    Host["Host Surface"] --> Contracts["Data and Props Contracts"]
    Contracts --> Card["Comment Card"]
    Contracts --> Composer["Comment Composer"]
    Contracts --> Thread["Comment Thread"]
    Contracts --> Contact["Contact Form"]
    Contracts --> Empty["Empty State and FAQ"]
    Thread --> Card
    Thread --> Composer
    Contact --> Schema["Contact Schema and Form Hooks"]
    Card --> Loading["Loading Scope and Skeletons"]
    Thread --> Loading
    Contact --> Submission["Built-In or Custom Submission"]
    Empty --> Navigation["Router or Link CTA"]
```

## Comment Surface

### Comment Data Contract

`CommentCardComment` is the common shape rendered by `CommentCard`. Every comment has an identifier, body content, and creation timestamp. Optional fields support multiple surfaces without requiring separate comment models:

- `title` supports titled reviews.
- `type` and `importance` support surface-specific classifications such as pros, cons, or priority labels.
- `vendor` supplies product identity and navigation data.
- `user` supplies commenter identity, profile imagery, and optional MSP context.
- `canDelete` allows the caller to provide an authoritative deletion decision.

The deletion rule is deliberately caller-controlled when `canDelete` is present. If it is absent, the card falls back to the local authenticated user's ownership of the comment. The component therefore handles safe display behavior while leaving roles, DRI rules, and moderation policy to the host.

### Comment Card

`CommentCard` renders a responsive bordered card in either a loaded or loading state. Its main behaviors are:

- Leads with either the vendor or the commenter through `leadWith`.
- Formats activity time through the shared relative-time utility.
- Displays a compact three-line body for list views or the full body for thread reading through `fullBody`.
- Renders an optional title, footer, nested children, and delete action.
- Preserves card geometry between loaded and skeleton states.
- Uses a loading scope so a parent data-loading boundary can replace the card without changing the host layout.

The `footer` slot is used for badges, reply counts, and surface-specific actions. The `children` slot is used by threaded layouts for replies and an inline reply composer.

### Comment Composer

`CommentComposer` is the shared input surface for root comments and replies. It owns title and body draft state and exposes a single asynchronous `onSubmit` callback.

Submission behavior is intentionally explicit:

1. The body must contain non-whitespace content.
2. A titled composer also requires a non-whitespace title.
3. Submission is disabled while `pending` is true.
4. The callback receives trimmed values as `CommentComposerDraft`.
5. Returning `false` preserves the draft, which lets failed requests keep user input.
6. Any other result clears the title and body.
7. Optional cancel and extra-control slots support reply cancellation and comment classification controls.

This contract keeps validation and draft retention consistent across all comment surfaces.

### Comment Thread

`CommentThread` renders root comments as full-body cards and replies as compact, indented cards. `ThreadComment` extends the shared comment shape with an optional `replies` array. The implementation intentionally supports one reply level rather than recursive nesting.

The thread delegates surface-specific behavior through props:

- `onReply` receives the root comment ID and reply body.
- `onDelete` handles deletion for roots and replies.
- `renderBadges` adds status or classification content.
- `renderActions` adds actions such as resolve, decline, or reopen.
- `leadWith` controls the root header while replies always lead with the commenter.
- `emptyLabel` supplies optional empty-thread copy.

When reply submission resolves to `false`, the inline composer remains open and retains its draft. A successful reply closes the composer. Loading uses a representative three-row skeleton and preserves the presence of reply, deletion, badge, and action affordances.

### Collapsible Comments Block

`CommentsBlock` is the collapsible container used around a thread and optional root composer. It displays a title and summary in its header, toggles the content with a chevron, and can reopen when `defaultOpen` changes to `true` after mount. This supports notification-driven expansion when new activity arrives while still allowing a reader to collapse the block afterward.

## Contact Form Surface

`ContactFormProps` configures the canonical `ContactForm` component. The form is designed to serve both public contact flows and support-ticket creation without forking the field layout or submission lifecycle.

### Form Configuration

The contract supports:

- Optional user and Reddit attribution identifiers.
- Custom help-category options.
- Legacy prefilled reason and message values.
- Authoritative `defaultValues` for hidden fields.
- Selective hiding of name, email, company size, referral source, help category, and message fields.
- An extra top field, such as a ticket subject, owned by the host.
- Optional attachment staging.
- Custom labels, title, subtitle, footer, border, padding, and button variants.
- Opt-in form rescue for partially completed forms.

Hidden required fields remain part of schema validation. Hosts must provide valid defaults when hiding required fields such as name, email, help category, or message. The component registers hidden inputs so React Hook Form includes those values in submission data.

### Submission Modes

The form always initializes the built-in contact submission hook, but chooses one of two execution paths at submit time:

- **Built-in path:** validates `ContactSchema`, adds attribution and humanity signals, invokes the contact submission hook, and lets that hook own its toast and redirect behavior.
- **Custom path:** validates the same schema, prepares attachments, and calls `onCustomSubmit`. The host owns the complete side-effect chain, which makes the path suitable for ticket creation.

Both paths complete rescue state, invoke `onSubmitSuccess`, reset form values, reset humanity signals, and clear staged attachments when appropriate. The form prevents submission while an active request is running or while enabled attachment uploads are still in flight.

### Security and Resilience

The component integrates a honeypot and timing-based humanity signals through `useHumanitySignals`. It also supports opt-in rescue persistence through `useRescuedForm`; only visible fields are tracked for rescue, so hidden prefilled values are not stored as visitor-entered content.

Validation failures are surfaced through field-level messages for visible fields. Failures involving hidden fields are logged to the console to make incorrect host defaults diagnosable. Submission exceptions are swallowed at the form boundary because the active built-in or custom flow owns its error notification.

## Empty and FAQ Presentation

### Empty State

`EmptyStateProps` defines a reusable result-empty surface for vendors, posts, search results, and generic lists. The component supplies default icon, title, and description content by `type`, while callers can override the title and description.

CTA behavior has two modes:

- `ctaHref` renders an SSR-safe link CTA and takes precedence over callback behavior.
- Without `ctaHref`, the component selects a smart callback based on the surface type and current path. It can reset only the filter parameters owned by the surface, preserve the URL hash, and use router replacement without scrolling.

A custom `ctaText` plus `onCtaClick` takes precedence within smart-CTA mode. An optional back button is rendered only when both `showBackButton` and `onGoBack` are supplied.

### Empty Vendor Icon

`EmptyVendorIconProps` is a small styling contract containing an optional `className`. `EmptyVendorIcon` renders a fixed vendor placeholder SVG with an embedded image pattern. The prop lets a host size or color-position the icon through its existing class system without changing the asset.

### FAQ Accordion

`FaqItem` models an FAQ entry with an identifier, question, and answer. `FaqAccordion` maintains an internal set of open item identifiers and supports initial open rows through `defaultOpenIds`.

The accordion provides:

- Mouse and keyboard activation for question rows.
- `aria-expanded` state on each interactive question.
- Stable per-item anchors generated by the shared FAQ anchor utility.
- Animated open and closed answer regions using grid rows and opacity.
- Mobile-safe word breaking for long URLs and tokens.
- Loading-scope and explicit loading support.
- Representative skeleton rows, with configurable `skeletonCount` and a default of twelve rows.

## Interaction and State Flow

```mermaid
sequenceDiagram
    participant Host as "Host Surface"
    participant Thread as "Comment Thread"
    participant Composer as "Comment Composer"
    participant API as "Host Submission Handler"
    participant Card as "Comment Card"

    Host->>Thread: Provide comments and callbacks
    Thread->>Card: Render root and reply cards
    Host->>Thread: Select Reply
    Thread->>Composer: Open inline composer
    Host->>Composer: Enter reply body
    Composer->>API: Submit trimmed draft
    API-->>Composer: Return success or false
    alt success
        Composer-->>Thread: Close composer
        Thread-->>Host: Refresh or append comment
    else failure
        Composer-->>Host: Keep draft visible
    end
```

## Loading Strategy

All comment and FAQ surfaces use skeletons that mirror the loaded geometry rather than showing generic spinners:

- `CommentCard` mirrors header, title, body, footer, and delete affordance dimensions.
- `CommentThread` draws a representative number of root rows and retains the shape of reply and action controls.
- `CommentsBlock` keeps its real title while replacing its summary with a skeleton bar.
- `FaqAccordion` keeps its bordered row layout and chevrons while replacing questions with text-line skeletons.

The loading scope is a cross-cutting input. Hosts can wrap a surface in a loading scope and allow each component to render its own structurally accurate placeholder.

## Integration Guidance

### Supplying Domain Behavior

Keep domain behavior in the host surface:

- Fetch and mutate comments outside these components.
- Compute authorization and pass `canDelete` when ownership alone is insufficient.
- Implement `onReply`, `onDelete`, and `onCustomSubmit` with the host's API client.
- Use `renderBadges` and `renderActions` for domain-specific controls.
- Supply valid defaults for hidden contact fields.

### Preserving Drafts on Failure

Return `false` from `CommentComposerProps.onSubmit` or `CommentThreadProps.onReply` when a request fails and the draft should remain visible. Do not clear the draft in the host callback before returning. For contact forms, throw or reject from `onCustomSubmit` after the host has shown its error feedback; the form catches the error and leaves the current form values available.

### Navigation and CTA Safety

Prefer `ctaHref` for static or server-rendered empty-state navigation. Use callback CTAs when the action must inspect or selectively update the current query string. The built-in empty-state reset behavior removes only known filter keys and preserves unrelated query parameters and hash anchors.

## Published Library Context

The module is part of the published npm artifact `@flamingo-stack/openframe-frontend-core`, version `0.0.108` in the repository ecosystem metadata. The artifact is consumed by OpenFrame frontend applications, which provide the host-level routing, authentication, API integration, and domain configuration.

The surrounding library also publishes a broad set of chat, ticket, schema, and UI primitives used by this module. The contact form reuses chat attachment primitives, while comment and FAQ surfaces reuse shared buttons, skeletons, loading scopes, authentication, navigation, and formatting utilities.

## Design Principles

1. **One surface, one reusable contract:** Comments, replies, contact requests, and FAQs use shared primitives rather than host-specific clones.
2. **Props own variability:** Vendor context, authorization, labels, actions, and submission destinations are inputs.
3. **Failed writes do not erase user work:** Explicit `false` results preserve comment drafts, and form errors remain inside the form boundary.
4. **Loading states preserve layout:** Skeletons use the same structural dimensions as loaded content.
5. **SSR-safe navigation:** Explicit link CTAs avoid client-path inspection, while smart CTAs are isolated to client-side behavior.
6. **Accessible interaction:** Buttons, labels, keyboard FAQ controls, aria state, and disabled pending states are part of the shared implementation.
