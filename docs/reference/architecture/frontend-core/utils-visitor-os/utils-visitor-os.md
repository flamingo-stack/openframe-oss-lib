# Utils Visitor Os

The Utils Visitor Os module provides the single, server-safe operating-system detection rule used by the OpenFrame frontend. It normalizes Client Hints and User-Agent signals into a small operating-system vocabulary, distinguishes desktop systems from mobile systems, and formats platform-aware keyboard shortcut hints.

The module also generates a compact inline script for selecting the correct desktop variant before the first browser paint. This prevents a platform-specific download or shortcut hint from visibly changing after hydration.

## Purpose and Scope

Utils Visitor Os centralizes platform detection for consumers that need to:

- Select a desktop installer for macOS, Windows, or Linux.
- Display the correct modifier key in shortcut hints.
- Separate an iPad requesting a desktop site from a Macintosh.
- Perform the same detection on the server and in the browser.
- Apply a desktop operating-system attribute before the first paint.

The module does not identify arbitrary devices, browser brands, or operating-system versions. Its output is intentionally limited to five systems: `mac`, `windows`, `linux`, `ios`, and `android`.

## Architectural Role

Utils Visitor Os is a leaf utility in the frontend core library. It has no declared runtime dependency on other OpenFrame modules and does not access browser globals during ordinary server-side detection. Browser-specific access is confined to the generated pre-paint script and to the caller that supplies browser signals.

```mermaid
flowchart LR
    ServerRequest["Server Request"] --> ServerSignals["User-Agent and Client Hint"]
    BrowserRuntime["Browser Runtime"] --> BrowserSignals["User-Agent, Client Hint, and Touch Points"]
    ServerSignals --> Detector["detectVisitorOs"]
    BrowserSignals --> Detector
    Detector --> VisitorOs["VisitorOs"]
    VisitorOs --> DesktopFilter["desktopOsOf"]
    VisitorOs --> ShortcutFormatter["usesCommandKey and shortcutLabel"]
    BrowserRuntime --> PaintScript["desktopOsBeforePaintScript"]
    PaintScript --> DocumentAttribute["Document Desktop Attribute"]
```

## Public API

### VisitorOs

`VisitorOs` is the normalized operating-system union:

- `mac` — macOS or a Macintosh-like platform.
- `windows` — Windows.
- `linux` — Linux, Chrome OS, or Chromium OS.
- `ios` — iPhone, iPad, or iPod.
- `android` — Android phones and tablets.

Detection returns `null` when no supported system can be identified.

### DESKTOP_OSES

`DESKTOP_OSES` is the readonly list of systems supported by the desktop application installer:

```typescript
const DESKTOP_OSES = ['mac', 'windows', 'linux'] as const;
```

`DesktopOs` is derived from this list, so installer-facing code can accept only desktop values rather than the complete `VisitorOs` union.

### VisitorOsHints

`VisitorOsHints` contains optional signals supplied by the caller:

| Property | Meaning |
| --- | --- |
| `platform` | The platform value from `navigator.userAgentData.platform` or the `Sec-CH-UA-Platform` request header. Quotation marks are accepted because Chromium commonly quotes the header value. |
| `maxTouchPoints` | The browser's touch-point count. Values greater than one are used to classify a Macintosh-reported iPad as iOS. |

Both properties are optional. A server normally supplies `platform` when the request contains the Client Hint, while a browser caller can supply both values.

### detectVisitorOs

`detectVisitorOs(userAgent, hints)` returns a `VisitorOs` or `null`.

The resolution order is:

1. Normalize `hints.platform` by removing quotation marks, trimming whitespace, and lowercasing it.
2. Map the normalized Client Hint platform through the internal platform table.
3. If no hint identifies a system, inspect the User-Agent.
4. Apply the touch-point correction when the result is `mac`.
5. Return `null` if neither input identifies a supported system.

Recognized Client Hint values are:

| Client Hint value | Normalized result |
| --- | --- |
| `macos` | `mac` |
| `windows` | `windows` |
| `linux` | `linux` |
| `chrome os` | `linux` |
| `chromium os` | `linux` |
| `android` | `android` |
| `ios` | `ios` |

The User-Agent fallback checks mobile systems before desktop-like systems. This ordering is important because Android User-Agent strings also contain `Linux`.

```mermaid
flowchart TD
    Start["Receive User-Agent and Hints"] --> Hint["Normalize Client Hint Platform"]
    Hint --> HintMatch{{"Known Hint?"}}
    HintMatch -->|"Yes"| HintOs["Use Hint Operating System"]
    HintMatch -->|"No"| UserAgent["Inspect User-Agent"]
    UserAgent --> MobileFirst["Check iPhone, iPad, iPod, and Android"]
    MobileFirst --> DesktopFallback["Check Windows, Macintosh, and Linux"]
    DesktopFallback --> Unknown{{"Supported System?"}}
    HintOs --> TouchCheck["Check Touch Points for Macintosh Result"]
    Unknown -->|"Yes"| TouchCheck
    Unknown -->|"No"| NullResult["Return null"]
    TouchCheck --> IpadCheck{{"mac and More Than One Touch Point?"}}
    IpadCheck -->|"Yes"| IosResult["Return ios"]
    IpadCheck -->|"No"| OsResult["Return Detected Operating System"]
```

### desktopOsOf

`desktopOsOf(os)` narrows a detected operating system to `DesktopOs | null`.

It returns the value only for `mac`, `windows`, and `linux`. It returns `null` for `ios`, `android`, or an unknown value. This function is the boundary between general visitor detection and desktop-installer selection.

### detectDesktopOs

`detectDesktopOs(userAgent, hints)` composes `detectVisitorOs` and `desktopOsOf` for callers that only need a desktop result. It returns a desktop operating system or `null` without exposing the intermediate mobile classification.

### usesCommandKey

`usesCommandKey(os)` returns `true` for `mac` and `ios`, and `false` for every other value, including `null`.

This treats Apple mobile systems as using the Command modifier for shortcut presentation, while Windows, Linux, Android, and unknown systems use the Control presentation.

### shortcutLabel

`shortcutLabel(os, key)` formats a shortcut using the platform modifier:

- Apple systems: `⌘` followed immediately by the supplied key.
- All other systems: `Ctrl ` followed by the supplied key.

The function does not validate or transform `key`; the caller supplies the key text.

### desktopOsBeforePaintScript

`desktopOsBeforePaintScript(attribute)` returns a self-contained JavaScript string. The host can place the returned string in a pre-paint inline-script position to set a desktop operating-system attribute on the document element.

The generated script:

1. Reads `window.navigator.userAgentData.platform` when available.
2. Falls back to `window.navigator.userAgent`.
3. Applies the same platform mapping and mobile-first checks as `detectVisitorOs`.
4. Uses `navigator.maxTouchPoints` to separate an iPad from a Macintosh.
5. Sets the supplied document attribute only for `mac`, `windows`, or `linux`.
6. Suppresses all exceptions so a detection failure leaves the document unmarked.

The `attribute` argument is serialized with `JSON.stringify`, as is the platform mapping. This avoids interpolating raw caller strings into the generated script.

## Detection Flows

### Server-Side Detection

The server can call `detectVisitorOs` or `detectDesktopOs` with the request User-Agent and, when available, the `Sec-CH-UA-Platform` value. The server does not have a touch-point signal, so an iPad that presents itself as a Macintosh may be classified as `mac` during server rendering. Browser-side detection can correct that classification after receiving `maxTouchPoints`.

```mermaid
sequenceDiagram
    participant Request as "Server Request"
    participant Detector as "Utils Visitor Os"
    participant Consumer as "Server Consumer"
    Request->>Detector: "User-Agent and Sec-CH-UA-Platform"
    Detector->>Detector: "Resolve Client Hint first"
    Detector->>Detector: "Fall back to User-Agent"
    Detector-->>Consumer: "VisitorOs or DesktopOs"
    Consumer-->>Request: "Render installer or platform hint"
```

### Browser-Side Detection

A browser-facing hook or component can read the browser signals and pass them to the pure detection functions. The utility itself does not call `navigator` in `detectVisitorOs`, which keeps the function deterministic and usable during server rendering and tests.

```mermaid
sequenceDiagram
    participant Browser as "Browser Runtime"
    participant Caller as "Browser Caller"
    participant Detector as "Utils Visitor Os"
    participant UI as "UI Consumer"
    Browser->>Caller: "Read platform and maxTouchPoints"
    Caller->>Detector: "detectVisitorOs(userAgent, hints)"
    Detector-->>Caller: "Normalized VisitorOs"
    Caller->>UI: "Select installer or shortcut label"
```

### Before-Paint Desktop Selection

A page that renders all desktop variants can call `desktopOsBeforePaintScript` and use the resulting attribute as a CSS selector boundary. The server can therefore produce cacheable markup without embedding a per-visitor desktop choice, while the browser chooses the correct variant before the first paint.

```mermaid
flowchart TD
    RenderedPage["Server-Rendered Page"] --> InlineScript["Run Pre-Paint Detection Script"]
    InlineScript --> DetectSignals["Read Browser Signals"]
    DetectSignals --> DesktopResult{{"Desktop System Detected?"}}
    DesktopResult -->|"Yes"| SetAttribute["Set Document Desktop Attribute"]
    DesktopResult -->|"No"| Unmarked["Leave Document Unmarked"]
    SetAttribute --> CssChoice["Host CSS Shows Matching Variant"]
    Unmarked --> DefaultChoice["Host Shows No-System Variant"]
```

## Platform Decision Rules

### Client Hints Take Precedence

When a recognized Client Hint is present, it is used before the User-Agent. This follows the module's compatibility strategy: browsers are increasingly freezing User-Agent strings while retaining a more accurate platform hint. Safari and Firefox commonly omit the hint, so the User-Agent fallback remains required.

### Mobile Systems Are Checked First

The User-Agent fallback checks iPhone, iPad, iPod, and Android before Windows, Macintosh, and Linux. Android must be recognized before Linux because Android User-Agent strings frequently include `Linux`.

### iPad Correction

An iPad requesting a desktop site can report a Macintosh platform. If the detected result is `mac` and `maxTouchPoints` is greater than one, the module changes the result to `ios`. The same correction is applied after Client Hint detection and User-Agent detection.

The server cannot apply this correction without a touch-point signal. Consumers should therefore expect a possible server-to-browser refinement for this edge case.

### Unknown Systems

An empty User-Agent and an unrecognized platform hint produce `null`. The pre-paint script handles the same situation by leaving the document attribute absent, allowing the host to display its no-system variant.

## Integration Guidance

Use `detectDesktopOs` when the consumer needs only an installer target. Use `detectVisitorOs` when the consumer must distinguish mobile systems or choose a keyboard modifier. Use `desktopOsOf` when a general visitor result has already been computed.

All platform checks should be routed through this module. Consumers should not independently inspect `navigator.platform`, User-Agent strings, or Client Hint values. Centralization keeps server detection, browser detection, shortcut labels, installer selection, and pre-paint behavior aligned.

A typical integration sequence is:

1. Collect the request or browser signals.
2. Pass them to the appropriate detection function.
3. Use `desktopOsOf` for desktop-only features.
4. Use `shortcutLabel` for visible shortcut text.
5. Use `desktopOsBeforePaintScript` when a page needs a platform-specific desktop variant without a hydration mismatch.

## Safety and Rendering Characteristics

- **Pure detection:** `detectVisitorOs`, `desktopOsOf`, `detectDesktopOs`, `usesCommandKey`, and `shortcutLabel` do not read global browser state.
- **Server-safe inputs:** Missing User-Agent and missing hints are supported.
- **Deterministic normalization:** Client Hint values are trimmed, lowercased, and dequoted before lookup.
- **Exception containment:** The generated pre-paint script catches failures and leaves the document unchanged.
- **Hydration-aware behavior:** The pre-paint script is intended for pages that render all desktop variants and let the host's CSS select the marked one.
- **Narrow output vocabulary:** Consumers can exhaustively handle the supported operating systems.

## Testing Considerations

Tests for this module should verify both the pure functions and parity with the generated script's rules. Important cases include:

- Each recognized Client Hint platform, including quoted values.
- Client Hint precedence over a conflicting User-Agent.
- iPhone, iPad, iPod, and Android User-Agent strings.
- Android strings containing `Linux`.
- Windows, Macintosh, Linux, X11, Chrome OS, and Chromium OS signals.
- An iPad-like Macintosh result with more than one touch point.
- A Macintosh result with zero or one touch point.
- Empty and unknown inputs returning `null`.
- Desktop narrowing for all five operating systems and `null`.
- Command-key labels for macOS and iOS, and Control labels elsewhere.
- Pre-paint script output for desktop, mobile, and unknown platforms.
- Script failure leaving the document attribute unset.

The generated script deliberately duplicates the detection rule in a browser-executable form. Parity tests are especially important when changing platform mappings or detection order.

## Operational Constraints

The module does not guarantee exact device identification. It classifies the signals presented by the browser or request. In particular, server-side classification can differ from browser-side classification when a device reports a desktop User-Agent but exposes touch points only in the browser.

The module also does not select or download an installer itself. It supplies the normalized value that an installer UI or download flow can use.

## Summary

Utils Visitor Os is the frontend's canonical operating-system classification utility. It prioritizes Client Hints, falls back to mobile-first User-Agent matching, corrects iPad Macintosh impersonation when touch data is available, narrows results for desktop-only features, formats platform-aware shortcuts, and provides a pre-paint script for flicker-free desktop variant selection. Its small, pure API keeps platform-dependent behavior consistent across server rendering, browser interactions, and initial page paint.
