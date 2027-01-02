# Ui People Phone Photo

## Purpose

The Ui People Phone Photo module provides a small set of reusable React presentation primitives for people, phone mockups, phone-number entry, and animated photo walls. It belongs to the `frontend-core` library and is designed for dense product interfaces, responsive forms, marketing surfaces, and device-oriented previews.

The module is intentionally presentation-focused. It does not own person records, phone-number persistence, image storage, or notification data. Callers supply values and callbacks, while the components standardize layout, loading behavior, validation feedback, responsive image sizing, and motion.

## Module Contents

| Component or type | Responsibility |
|---|---|
| `PersonCellProps` | Contract for a single-person or multi-person table cell. The same file also exports the `PersonCell` and `PeopleCell` implementations and related person data shape. |
| `PhoneFrameProps` | Contract for a decorative lock-screen phone frame with optional fixed or locale-aware date and time. |
| `PhoneInputProps` | Contract for country selection, formatted phone entry, debounced validation, and validation-state reporting. |
| `PhotoWallImage` | Image input shape, including URL, alternative text, and optional intrinsic dimensions. |
| `PhotoWallProps` | Contract for an orientation-aware, vertically scrolling photo wall. |

The source files are:

- [`people-cell.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/people-cell.tsx)
- [`phone-frame.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/phone-frame.tsx)
- [`phone-input.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/phone-input.tsx)
- [`photo-wall.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/photo-wall.tsx)

## Architecture Overview

The module contains three related presentation areas. People rendering and phone input are interactive or data-dense controls; the phone frame and photo wall are visual composition primitives.

```mermaid
flowchart TD
    Consumer["Feature Consumer"] --> People["People Presentation"]
    Consumer --> PhoneInput["Phone Input"]
    Consumer --> PhoneFrame["Phone Frame"]
    Consumer --> PhotoWall["Photo Wall"]

    People --> SharedUi["Shared UI Primitives"]
    PhoneInput --> CountryData["Country Phone Utilities"]
    PhoneInput --> SharedUi
    PhoneFrame --> DeviceVisuals["Device Wallpaper and Glyphs"]
    PhotoWall --> ImageSizing["Image Sizing and Image Loader"]
    PhotoWall --> Marquee["Marquee Wall"]
    PhotoWall --> SharedUi

    SharedUi["Shared UI Primitives"] --> Loading["Loading Scope and Skeletons"]
```

## People Presentation

### Single-Person Cells

`PersonCell` renders a consistent two-line row composed of a square avatar, a primary name, and an optional secondary line. It is suitable for tables and dense lists where rows must retain a predictable height.

Important behavior includes:

- `name` falls back to `fallbackName`, which defaults to `Unassigned`.
- `avatarUrl` is passed to `SquareAvatar`; the displayed name is also used as the avatar fallback and alternative text.
- `secondary` may be text or a React node. Text is truncated, while a component can occupy the secondary line without being coerced into a string.
- Empty secondary text is represented by a centered dot, while an omitted secondary value preserves the row rhythm with an empty line.
- `size` selects either a compact table treatment or a larger card treatment.
- `lines: 1` hides the secondary line and exposes it through a tooltip when it exists.
- `onClick` changes the whole cell into a transparent button and applies an accent underline to the name. `actionTitle` supplies the button tooltip.
- A loading scope or `loading` value replaces the content with an avatar-and-text skeleton that keeps the same dimensions.

The component uses `TruncateText`, `FloatingTooltip`, `SquareAvatar`, `Button`, `AvatarStack`, and the shared loading scope. These dependencies keep typography, focus behavior, tooltips, and skeletons consistent with the rest of the UI library.

### Multiple-Person Cells

`PeopleCell` adapts the same contract for a list of people:

- Zero people render a `PersonCell` using the configured fallback name.
- One person delegates to `PersonCell`, preserving that component's avatar, secondary-line, and line-count behavior.
- Multiple people render a fixed two-position `AvatarStack` beside first names joined with an ampersand.
- A tooltip contains the full names in list order.
- The visible name string is supplemented by a screen-reader-only full-name string, while the decorative avatar stack is hidden from assistive technology to avoid duplicate announcements.
- The multi-person presentation is limited to two avatar positions so names align consistently across rows, regardless of list length.

The list's optional `key` is a stable render key for avatar-stack reconciliation; it is not used as a display identifier.

## Phone Input

`PhoneInput` combines a country selector with a telephone input. It receives the selected country and phone value as controlled props and reports changes through callbacks.

```mermaid
sequenceDiagram
    participant User
    participant Input as "Phone Input"
    participant Country as "Country Phone Utilities"
    participant Parent as "Form Owner"

    User->>Input: Select country or edit digits
    Input->>Parent: Report phone or country change
    Input->>Input: Debounce validation for 300 ms
    Input->>Country: Validate phone and country
    Country-->>Input: Valid or invalid result
    Input-->>Parent: Report validation state
    User->>Input: Blur field
    Input->>Country: Validate immediately
```

### Country Selection

The component calls `getCountryPhoneData()` once through `useMemo`, separating countries into priority and remaining groups. The selected option displays its flag and dial code. The full selector includes the country name and uses a scrollable menu sized for the available country list.

Changing the country invokes `onCountryChange`. If a phone value already exists, validation is scheduled again against the new country.

### Input and Validation

The input is controlled by `value` and accepts an empty string or characters matching digits, spaces, hyphens, and parentheses. Invalid characters are ignored rather than forwarded to the parent.

Validation behavior is deliberately staged:

1. Fewer than five digits do not start debounced validation.
2. An empty value clears the invalid state. This supports the default optional-phone placeholder.
3. Values with enough digits are validated after a 300 millisecond debounce.
4. Blur validates the current value immediately.
5. A country change revalidates an existing value after the debounce interval.
6. `onValidationChange` receives the inverse validity state as `isInvalid`.
7. A warning border is applied locally when the value is invalid.

The timeout is cleared on replacement and component unmount, preventing stale validation callbacks after the control leaves the page.

## Phone Frame

`PhoneFrame` is a fixed-size decorative lock-screen shell. It provides the device chrome around notification content supplied through `children`; it does not implement notification data or interaction.

The frame is rendered at 299 by 617 pixels by default and contains:

1. A status row with time, a central island, and status-bar glyphs.
2. A date line.
3. A large clock line.
4. A clipped notification region supplied by `children`.
5. Decorative flashlight and camera shortcuts.
6. A home indicator.

### Time and Hydration Behavior

When `dateLabel` and `timeLabel` are supplied, the frame is deterministic and suitable for screenshots, tests, and product demos. When omitted, the component derives the current date and time using the visitor's locale.

`useSyncExternalStore` subscribes to a one-second interval. The server snapshot returns an empty string because the server cannot know the visitor's local time. The date and clock containers retain their dimensions during hydration, preventing layout movement when client values appear.

The live clock is formatted with `Intl.DateTimeFormat` and intentionally omits an AM or PM suffix. The date contains the localized weekday, month, and day.

## Photo Wall

`PhotoWall` turns a list of image URLs into a continuously drifting, multi-column visual wall. It is responsible for measuring image orientation, arranging frames, requesting an appropriate image width, filling the viewport, and delegating motion to `MarqueeWall`.

```mermaid
flowchart TD
    Photos["Photo Wall Images"] --> Deduplicate["Deduplicate URLs"]
    Deduplicate --> Dimensions{{"Dimensions Known?"}}
    Dimensions -->|"Yes"| Classify["Classify Orientation"]
    Dimensions -->|"No"| Measure["Probe Natural Image Size"]
    Measure --> Classify
    Classify --> Arrange["Balance Columns"]
    Arrange --> Repeat["Repeat Until Wall Is Filled"]
    Repeat --> Render["Render Image Frames"]
    Render --> Motion["Marquee Motion and Fades"]
```

### Orientation and Frame Geometry

Images are classified from their natural width-to-height ratio:

- `tall` at or below a 0.9 ratio, rendered in a 4:5 frame.
- `wide` at or above a 1.2 ratio, rendered in a 16:10 frame.
- `square` between those thresholds, rendered in a 1:1 frame.

The exported `photoOrientation` helper returns `wide` when dimensions are missing or invalid. A failed browser probe is treated differently: that image is omitted from the final wall because it has no usable orientation.

`PhotoWallImage.width` and `PhotoWallImage.height` allow a server or host application to avoid browser measurement. When every image has dimensions and `sizes` is supplied, the wall can be laid out during the initial render and the image loader can use the host's responsive `srcset` behavior.

### Column Arrangement

The exported `arrangePhotoWall` helper is pure and receives items that already have an orientation. It:

- Creates at least one column.
- Buckets images by orientation.
- Takes images from the most populated orientation while avoiding the same orientation twice in a row when alternatives remain.
- Places each next image in the currently shortest column.
- Preserves input order within each orientation bucket.
- Removes empty columns from the result.

The balancing score uses the reciprocal of each frame ratio, allowing portrait frames to contribute more height than wide frames. The result reduces visible gaps and avoids long runs of identical shapes.

### Measurement and Image Loading

If dimensions are not supplied, the component creates browser image probes and waits for all probes or a four-second timeout. Unresolved images default to `wide` after the timeout so the wall does not remain blank indefinitely. The probe effect cancels event handlers and its timer during cleanup.

The wall observes its own size with `ResizeObserver`. The measured column width is converted through `photoWallRequestWidth`, which clamps device pixel density to a maximum of two and chooses the next width from the shared image-size ladder. No resized image is requested while the wall has no measurable width.

Duplicate URLs are reduced to their first occurrence. The wall then renders each image as a filled, object-cover frame. The first two frames in each column are eager-loaded, and the first frame in the first column receives high fetch priority.

### Motion, Repetition, and Accessibility

Each column is a vertical `MarqueeWall`. Adjacent columns reverse direction, and alternating columns run 15 percent faster so their frames do not remain aligned. The wall uses top and bottom fades and a fixed inter-frame gap. A column is repeated until it reaches at least 1.25 times the wall height, with a maximum of eight repeats.

The wall root is `aria-hidden` because it is decorative. Image alternative text is still passed to the image component for the underlying rendered images, but callers should treat the wall as non-essential visual content and provide any meaningful message elsewhere.

## Loading and Empty States

All four primitives are designed to compose with the shared loading scope:

- `PersonCell` and `PeopleCell` use the person skeleton when the scope is active.
- `PhotoWall` shows orientation-shaped skeleton frames while data or dimensions are pending.
- `PhoneFrame` has no internal loading state because its content is decorative chrome and its children control notification loading.
- `PhoneInput` remains controlled by its caller; callers should use its `disabled` prop and surrounding form loading treatment when necessary.

An empty `PhotoWall` returns no DOM when it is not loading. If it is loading, it still renders placeholder columns so the page can reserve visual space.

## Integration Guidance

### Controlled Values

Treat `PhoneInput` as a controlled form field. Update both `value` and `countryCode` in response to its callbacks. Use `onValidationChange` to coordinate form submission or display a field-level message; the component only supplies the visual warning border.

### Stable Layout

For tables, keep `PersonCell` at its default `lines: 2` unless the surrounding table intentionally uses single-line rows. For a `PhotoWall`, provide `className` with an explicit height and provide `sizes` plus intrinsic dimensions when the host already knows them. This gives the server enough information to avoid a measurement-first layout.

### Deterministic Previews

Pass fixed `dateLabel` and `timeLabel` to `PhoneFrame` for visual regression tests, documentation screenshots, and product demonstrations. Leave them unset only when a visitor-local live lock screen is desired.

## Public Helper Contracts

| Helper | Behavior |
|---|---|
| `photoWallRequestWidth(columnWidth, pixelDensity)` | Converts a column's CSS width and device density into a shared image-size ladder value, clamping density between one and two. |
| `photoOrientation(naturalWidth, naturalHeight)` | Maps natural dimensions to `tall`, `wide`, or `square`; invalid dimensions return `wide`. |
| `arrangePhotoWall(photos, columnCount)` | Purely distributes oriented photos across balanced columns while alternating orientations where possible. |

These helpers are useful for unit tests and for hosts that need to reason about photo-wall layout without rendering the full component.

## Operational Considerations

- `PersonCell` and `PeopleCell` depend on the shared loading scope, so an ancestor loading provider can switch cells to skeletons without changing every call site.
- Phone validation is client-side and should not replace server-side normalization or validation before persistence.
- `PhoneFrame` uses visitor locale APIs, so fixed labels are preferred anywhere reproducibility matters.
- Photo probing, `ResizeObserver`, and live time updates are client-side behaviors. The components are marked for client rendering.
- Photo-wall motion is delegated to the shared marquee implementation, which is responsible for reduced-motion behavior and off-screen pausing.
- Failed photo loads are excluded after measurement; callers should provide a meaningful fallback outside the decorative wall if every image can fail.

## Summary

Ui People Phone Photo standardizes several recurring visual patterns in OpenFrame's frontend library: readable people cells, country-aware phone entry, deterministic or locale-aware phone mockups, and performance-conscious animated photo walls. Its components keep data ownership in the caller while centralizing visual rhythm, loading behavior, accessibility decisions, image sizing, and client-side timing.