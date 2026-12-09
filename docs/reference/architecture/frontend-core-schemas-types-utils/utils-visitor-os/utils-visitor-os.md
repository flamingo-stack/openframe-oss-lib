# Utils Visitor Os

The Utils Visitor Os module provides the single source of truth for identifying a visitor's operating system and adapting OpenFrame frontend behavior to that system. It centralizes platform detection, desktop-install targeting, keyboard shortcut labels, and pre-paint desktop-variant selection.

The module is part of the `openframe-frontend-core` frontend library and is implemented in `src/utils/visitor-os.ts`. Its core public type is `VisitorOsHints`.

## Purpose And Scope

Utils Visitor Os solves four related problems:

- Detecting a visitor's operating system from User-Agent Client Hints and User-Agent text.
- Distinguishing desktop systems from mobile and tablet systems.
- Rendering platform-appropriate keyboard shortcut hints.
- Selecting a desktop-specific document attribute before the first paint, preventing a visible platform-variant flash and hydration mismatch.

The module also establishes a boundary for platform detection: consumers should use its exported functions instead of reading `navigator.platform` or parsing User-Agent values independently.

## Module Position

The module is a small, dependency-free utility within the frontend core library. It is consumed by browser and server-rendered paths that need the same operating-system decision, including download targeting, shortcut hints, and early page styling.

```mermaid
flowchart LR
    Browser["Browser Runtime"] -->|"navigator.userAgentData.platform and maxTouchPoints"| Detect["detectVisitorOs"]
    Request["Server Request"] -->|"User-Agent and Sec-CH-UA-Platform"| Detect
    Detect --> Desktop["desktopOsOf and detectDesktopOs"]
    Detect --> Shortcuts["usesCommandKey and shortcutLabel"]
    Browser --> Paint["desktopOsBeforePaintScript"]
    Paint --> Document["Document Desktop Attribute"]
    Desktop --> Downloads["Desktop Installer Selection"]
    Shortcuts --> Hints["Keyboard Shortcut Hints"]
```

## Operating-System Model

`VisitorOs` is the complete classification used by the module:

| Value | Meaning | Desktop Installation Target |
| --- | --- | --- |
| `mac` | macOS desktop | Yes |
| `windows` | Windows desktop | Yes |
| `linux` | Linux desktop, including Chrome OS mappings | Yes |
| `ios` | iPhone, iPad, or iPod | No |
| `android` | Android phone or tablet | No |
| `null` | No supported system could be identified | No |

The `DESKTOP_OSES` constant contains `mac`, `windows`, and `linux`. `DesktopOs` is derived from that constant, so desktop-only consumers can use a narrower type than the general visitor classification.

## Detection Inputs

### Client Hints Platform

The detector reads `VisitorOsHints.platform` first. In a browser this corresponds to `navigator.userAgentData.platform`; on the server it can represent the `Sec-CH-UA-Platform` request header.

Client Hint values are normalized by removing double quotes, trimming whitespace, and converting to lowercase. The following values are mapped:

| Client Hint Value | Result |
| --- | --- |
| `macOS` | `mac` |
| `Windows` | `windows` |
| `Linux` | `linux` |
| `Chrome OS` | `linux` |
| `Chromium OS` | `linux` |
| `Android` | `android` |
| `iOS` | `ios` |

Client Hints are preferred because User-Agent strings may be frozen by browsers. Safari and Firefox may omit the hint, so User-Agent detection remains the fallback.

### User-Agent Fallback

When no recognized platform hint is available, `detectVisitorOs` checks the User-Agent in a deliberate order:

1. `iPhone`, `iPad`, or `iPod` becomes `ios`.
2. `Android` becomes `android`.
3. `Windows NT`, `Win64`, or `Win32` becomes `windows`.
4. `Macintosh` or `Mac OS X` becomes `mac`.
5. `Linux`, `X11`, or `CrOS` becomes `linux`.
6. An empty or unrecognized value becomes `null`.

Mobile checks precede desktop checks because Android User-Agent strings commonly contain `Linux`.

### Touch-Point Correction

An iPad may request the desktop site and identify itself as a Macintosh. The detector therefore applies this correction after either a Client Hint or User-Agent classification:

- A detected `mac` with more than one touch point becomes `ios`.
- A detected `mac` with zero, one, or unavailable touch points remains `mac`.

This correction is available in the browser. The server generally lacks the touch-point signal and can consequently classify an iPad as `mac` when only the request User-Agent is available.

## Core API

### `VisitorOsHints`

```typescript
interface VisitorOsHints {
  platform?: string | null;
  maxTouchPoints?: number;
}
```

`platform` carries the normalized-or-raw Client Hint platform value. `maxTouchPoints` carries the browser's touch-point count and is used only to disambiguate a Macintosh User-Agent that may actually be an iPad.

### `detectVisitorOs`

```typescript
function detectVisitorOs(
  userAgent: string | null | undefined,
  hints: VisitorOsHints = {},
): VisitorOs | null;
```

Returns the most specific supported operating-system classification. Client Hints take precedence over User-Agent text. A missing User-Agent and missing or unknown hint produce `null`.

```typescript
const os = detectVisitorOs(request.headers.get('user-agent'), {
  platform: request.headers.get('sec-ch-ua-platform'),
});
```

### `desktopOsOf`

```typescript
function desktopOsOf(os: VisitorOs | null): DesktopOs | null;
```

Converts a general classification into a desktop-only classification. It returns the input for `mac`, `windows`, and `linux`, and returns `null` for `ios`, `android`, or an unknown value.

### `detectDesktopOs`

```typescript
function detectDesktopOs(
  userAgent: string | null | undefined,
  hints?: VisitorOsHints,
): DesktopOs | null;
```

Convenience composition of `detectVisitorOs` followed by `desktopOsOf`. Use it when a caller needs only the desktop installer target.

### `usesCommandKey`

```typescript
function usesCommandKey(os: VisitorOs | null): boolean;
```

Returns `true` for `mac` and `ios`, because Apple systems use the Command key in shortcut hints. It returns `false` for Windows, Linux, Android, and `null`.

### `shortcutLabel`

```typescript
function shortcutLabel(os: VisitorOs | null, key: string): string;
```

Formats a shortcut using the platform convention:

| Operating System | Example for `K` |
| --- | --- |
| `mac` or `ios` | `⌘K` |
| `windows`, `linux`, `android`, or `null` | `Ctrl K` |

The function does not normalize or validate the supplied key. The caller supplies the key text that should follow the modifier.

### `desktopOsBeforePaintScript`

```typescript
function desktopOsBeforePaintScript(attribute: string): string;
```

Returns an inline browser script that repeats the module's detection rule and, when the result is a desktop system, sets the supplied attribute name on the document root. The generated script:

- Reads `navigator.userAgentData.platform` first.
- Falls back to `navigator.userAgent`.
- Applies the iPad touch-point correction.
- Sets the attribute only for `mac`, `windows`, or `linux`.
- Leaves the attribute absent for mobile, tablet, unknown, or failed detection.
- Catches all runtime errors so platform detection cannot prevent page rendering.

The `attribute` argument is serialized into the generated script. Callers should provide a fixed attribute name controlled by the application rather than user input.

## Detection Flow

```mermaid
flowchart TD
    Start["Receive User-Agent and Optional Hints"] --> Hint["Normalize Client Hint Platform"]
    Hint --> KnownHint{{"Recognized Client Hint?"}}
    KnownHint -->|"Yes"| HintOs["Map Hint to Visitor OS"]
    KnownHint -->|"No"| UserAgent["Inspect User-Agent"]
    UserAgent --> MobileIos{{"iPhone, iPad, or iPod?"}}
    MobileIos -->|"Yes"| Ios["Classify as iOS"]
    MobileIos -->|"No"| Android{{"Android?"}}
    Android -->|"Yes"| AndroidOs["Classify as Android"]
    Android -->|"No"| Windows{{"Windows Token?"}}
    Windows -->|"Yes"| WindowsOs["Classify as Windows"]
    Windows -->|"No"| Mac{{"Macintosh or Mac OS X?"}}
    Mac -->|"Yes"| MacOs["Classify as Mac"]
    Mac -->|"No"| Linux{{"Linux, X11, or CrOS?"}}
    Linux -->|"Yes"| LinuxOs["Classify as Linux"]
    Linux -->|"No"| Unknown["Return null"]
    HintOs --> Touch["Apply Touch-Point Correction"]
    Ios --> Touch
    AndroidOs --> Touch
    WindowsOs --> Touch
    MacOs --> Touch
    LinuxOs --> Touch
    Touch --> Result["Return Visitor OS"]
```

## Pre-Paint Rendering Flow

The module supports pages that are rendered identically for every visitor and use CSS to select the appropriate desktop variant. This avoids requiring server-rendered markup to differ by platform and keeps the first browser frame consistent with the eventual client result.

```mermaid
sequenceDiagram
    participant Server as Server Render
    participant Browser as Browser
    participant Script as Pre-Paint Script
    participant Document as Document Root
    participant CSS as Host CSS
    Server->>Browser: Send page with platform variants
    Browser->>Script: Execute before first paint
    Script->>Script: Detect Client Hint or User-Agent
    Script->>Script: Apply touch-point correction
    Script->>Document: Set desktop attribute for mac, windows, or linux
    Document->>CSS: Expose the matching desktop variant
    CSS-->>Browser: Render the selected variant
```

If detection fails, the script does not set the attribute. The host page is responsible for defining the no-system behavior in that case.

## Component Relationships

The implementation is intentionally self-contained:

```mermaid
classDiagram
    class VisitorOsHints {
        +string platform
        +number maxTouchPoints
    }
    class VisitorOs {
        <<union>>
        mac
        windows
        linux
        ios
        android
    }
    class DesktopOs {
        <<union>>
        mac
        windows
        linux
    }
    class DetectionFunctions {
        +detectVisitorOs()
        +desktopOsOf()
        +detectDesktopOs()
    }
    class ShortcutFunctions {
        +usesCommandKey()
        +shortcutLabel()
    }
    class PaintFunctions {
        +desktopOsBeforePaintScript()
    }
    DetectionFunctions --> VisitorOsHints
    DetectionFunctions --> VisitorOs
    DetectionFunctions --> DesktopOs
    ShortcutFunctions --> VisitorOs
    PaintFunctions --> VisitorOs
```

`HINT_PLATFORMS` is an internal mapping from Client Hint strings to `VisitorOs` values. `DESKTOP_OSES` is the exported runtime list used to define and recognize desktop systems.

## Typical Usage Patterns

### Server-Side Desktop Targeting

Use `detectDesktopOs` when selecting a desktop installer or other desktop-only content:

```typescript
const desktopOs = detectDesktopOs(userAgent, {
  platform: clientHintPlatform,
});

if (desktopOs === null) {
  // Show a general download choice or no desktop installer.
}
```

### Browser Shortcut Hints

Use the same detected value for keyboard guidance rather than inspecting browser globals in a component:

```typescript
const os = detectVisitorOs(navigator.userAgent, {
  platform: navigator.userAgentData?.platform,
  maxTouchPoints: navigator.maxTouchPoints,
});

const label = shortcutLabel(os, 'K');
```

### First-Paint Desktop Variant

A host page can inject the returned script before its first paint and use the chosen attribute in its CSS. The utility only determines and writes the attribute; it does not define CSS selectors or the page's fallback presentation.

## Invariants And Edge Cases

- Client Hint detection always takes precedence over User-Agent detection when the hint is recognized.
- Android is checked before Linux so Android User-Agent strings are not misclassified.
- iPad-like Macintosh values are converted to `ios` only when touch points exceed one.
- `desktopOsOf(null)` returns `null`.
- Mobile systems never produce a desktop installer target.
- Unknown platforms remain `null`; the module does not guess from arbitrary platform text.
- `usesCommandKey` treats iOS as an Apple shortcut environment even though iOS is not a desktop installation target.
- The pre-paint script is fail-safe: any exception leaves the document attribute unset.
- The pre-paint script deliberately sets no desktop attribute for phones, tablets, and unknown systems.

## Maintenance Guidance

Keep all platform-specific detection in this module. New consumers should call the exported functions instead of adding direct checks for `navigator.platform`, `navigator.userAgent`, or User-Agent Client Hint values. If a platform mapping changes, update the typed classification, the Client Hint mapping, the fallback order, and the pre-paint script behavior together so server detection, browser detection, shortcut labels, and first-paint rendering remain consistent.

The module's tests should preserve parity between `detectVisitorOs` and `desktopOsBeforePaintScript`, especially for Client Hint quoting, Android-versus-Linux ordering, and iPad-versus-Mac touch-point handling.

## Summary

Utils Visitor Os provides a consistent, server-safe and browser-safe operating-system abstraction for OpenFrame frontend features. Its API separates general visitor classification from desktop targeting, applies platform-specific shortcut conventions, and exposes a fail-safe pre-paint script so every consumer can follow one detection policy.