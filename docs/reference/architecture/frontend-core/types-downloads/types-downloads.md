# Types Downloads

The Types Downloads module defines the shared contract for OpenFrame's public application-download experience. It describes the desktop installers and package-manager commands a server may publish, the mobile store links and QR artwork, the presentation vocabulary used by hosts, and the telemetry emitted when a visitor starts an installation action.

The module is intentionally data-driven: the download page receives a `DownloadsPublic` projection from the server and renders only the options present in that projection. It does not embed product URLs, store listings, or host-specific routes.

## Module Scope

The Types Downloads module is part of the `openframe-frontend-core` package and is published through the `@flamingo-stack/openframe-frontend-core` artifact. Its core source file is [`openframe-frontend-core/src/types/downloads.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/downloads.ts).

The module provides four categories of definitions:

- **Transport contract:** `DownloadsPublic`, `AppDownload`, `MobileAppLinks`, and `MobileAppInstallLink`.
- **Controlled vocabulary:** `AppDownloadKind` and the `APP_DOWNLOAD_KINDS` declaration.
- **Presentation constants:** titles, taglines, operating-system labels, architecture labels, and the post-download button label.
- **Interaction telemetry:** `DownloadActionEvent`.

The desktop operating-system field uses `DesktopOs` from the visitor operating-system utilities. This keeps download rows aligned with the platform vocabulary used elsewhere in the frontend package.

## Architectural Role

The module sits between a server-side downloads projection and multiple page hosts. The download API owns the available rows and links; the shared frontend library owns the shape and consistent rendering vocabulary; consuming hosts provide the API prefix or proxy arrangement.

```mermaid
flowchart LR
    Server["Downloads API"] -->|"DownloadsPublic"| Host["Download page host"]
    Host --> Shared["Types Downloads contract"]
    Shared --> Desktop["Desktop installer and command cards"]
    Shared --> Mobile["Mobile store links and QR code"]
    Shared --> Events["DownloadActionEvent telemetry"]
```

The source comments identify three host arrangements:

- The hub can render the page with server-side rendering.
- OpenFrame Frontend can obtain the projection through its `/content` proxy.
- The embedding example can consume the same contract.

These are integration contexts rather than additional APIs defined in this module.

## Public Data Model

### Downloads Public

`DownloadsPublic` is the top-level response shape for the public downloads projection:

- `desktop` is an ordered array of `AppDownload` rows.
- `mobile` is a `MobileAppLinks` object.

The server controls the complete response. A missing installer, store URL, or QR payload is represented by an absent or null field and should result in the corresponding UI option not being drawn.

```typescript
interface DownloadsPublic {
  desktop: AppDownload[];
  mobile: MobileAppLinks;
}
```

The order of `desktop` is meaningful. For each operating system, the first installer is the default option presented by the host.

### Desktop Downloads

`AppDownload` represents one installation method for one desktop operating system.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable row identifier used by the host and action telemetry. |
| `kind` | `AppDownloadKind` | Whether the row is a binary installer or a package-manager command. |
| `os` | `DesktopOs` | The target desktop operating system. |
| `architecture` | `string \| null` | Architecture label such as `universal`, `x64`, or `arm64`; null for commands. |
| `url` | `string \| null` | Installer address for a `binary` row. |
| `command` | `string \| null` | Complete command to paste for a `command` row. |
| `minOsLabel` | `string \| null` | Human-readable minimum operating-system requirement, such as `macOS 13+`. |
| `label` | `string \| null` | Package-manager name for commands or button-specific wording for binaries. |

The `kind` field is the discriminator for the two installation representations:

```typescript
const APP_DOWNLOAD_KINDS = ['binary', 'command'] as const;
type AppDownloadKind = (typeof APP_DOWNLOAD_KINDS)[number];
```

The declaration is the module's single source of truth for the allowed kinds. Server rows and consumers should derive their expectations from this vocabulary rather than creating a parallel string union.

A binary row normally supplies `url` and may supply `architecture`, `minOsLabel`, and `label`. A command row normally supplies `command`, uses a null architecture, and can use `label` to identify the package manager. The interface permits nullable fields so the server can omit information that is not applicable.

### Mobile Installation Links

`MobileAppLinks` describes mobile installation destinations:

| Field | Type | Meaning |
| --- | --- | --- |
| `appStoreUrl` | `string \| null` | Apple App Store listing, when offered. |
| `googlePlayUrl` | `string \| null` | Google Play listing, when offered. |
| `install` | `MobileAppInstallLink \| null \| undefined` | Optional website install link and matching QR artwork. |

A null store URL means that the server has no listing for that store and the host should not offer it. The optional `install` property supports hosts that need to distinguish between an omitted payload and an explicitly unavailable payload; both absent and null mean that no QR code should be drawn.

`MobileAppInstallLink` keeps the QR code and its destination together:

| Field | Type | Meaning |
| --- | --- | --- |
| `url` | `string` | Absolute address encoded by the QR code. |
| `qrViewBoxSize` | `number` | Square SVG view-box side length, including the quiet zone. |
| `qrPath` | `string` | SVG path containing the dark QR modules as filled rectangles. |

The server supplies both `url` and `qrPath`. This prevents a host from generating a QR code from a different address than the one used by the install redirect.

## Presentation Vocabulary

The module exports constants so every host uses the same visible wording and labels.

| Constant | Value or role |
| --- | --- |
| `DOWNLOADS_API_PATH` | `/api/downloads`, the hub route for the public projection. Embedders may prefix it through their proxy. |
| `DOWNLOADS_CACHE_SECONDS` | `300`, the freshness and revalidation window in seconds. |
| `DOWNLOADS_TITLE` | `Download OpenFrame`. |
| `DOWNLOADS_TAGLINE` | Desktop and mobile installation message for the full experience. |
| `DOWNLOADS_MOBILE_TITLE` | `Get the OpenFrame app`. |
| `DOWNLOADS_MOBILE_TAGLINE` | Mobile-only installation message. |
| `DESKTOP_OS_LABELS` | Maps `mac`, `windows`, and `linux` to `Mac`, `Windows`, and `Linux`. |
| `DOWNLOAD_ARCHITECTURE_LABELS` | Maps `universal`, `x64`, and `arm64` to visitor-facing labels. |
| `OPEN_APP_LABEL` | `Open the app`, used after an installer begins downloading. |

The architecture labels intentionally distinguish Apple Silicon and Intel for `universal`, use `x64` as-is, and present `arm64` as `ARM`.

## Download Action Events

`DownloadActionEvent` is the normalized event payload emitted when a visitor takes a desktop install action.

```typescript
interface DownloadActionEvent {
  action: 'installer' | 'command';
  id: string;
  os: DesktopOs;
  architecture: string | null;
}
```

The `action` discriminator identifies the user operation:

- `installer` represents activation of a binary-download button.
- `command` represents copying a package-manager command.

`id` identifies the source row, while `os` and `architecture` provide dimensions useful for analytics without requiring the consumer to retain the full `AppDownload` object. The architecture remains nullable because command rows do not target a binary architecture in this contract.

## Runtime Flow

The module does not fetch data or perform downloads itself. A host combines the exported route and response types with its own data-fetching and rendering implementation.

```mermaid
sequenceDiagram
    participant Visitor
    participant Host as Download page host
    participant API as Downloads API
    participant Installer as Installer or store
    Visitor->>Host: Open downloads page
    Host->>API: GET /api/downloads or proxy route
    API-->>Host: DownloadsPublic projection
    Host-->>Visitor: Render available desktop and mobile options
    Visitor->>Host: Select installer, command, store, or QR link
    Host->>Installer: Start download, copy command, or open destination
    Host-->>Host: Emit DownloadActionEvent for desktop actions
```

A typical desktop rendering path is:

```mermaid
flowchart TD
    Request["Request downloads page"] --> Fetch["Fetch public projection"]
    Fetch --> Response["Read DownloadsPublic"]
    Response --> DesktopRows["Iterate ordered desktop rows"]
    DesktopRows --> Kind{{"Binary or command?"}}
    Kind -->|"binary"| Binary["Render installer action"]
    Kind -->|"command"| Command["Render copyable command"]
    Binary --> Event["Emit installer action event"]
    Command --> Event
    Response --> Mobile["Read mobile links"]
    Mobile --> Stores["Render non-null store links"]
    Mobile --> Install{{"Install payload present?"}}
    Install -->|"yes"| QR["Render server-provided QR path"]
    Install -->|"no"| NoQR["Do not draw QR code"]
```

## Integration Guidance

### Fetching And Caching

Use `DOWNLOADS_API_PATH` as the canonical hub path. The exported `DOWNLOADS_CACHE_SECONDS` value communicates that the public projection can be cached for five minutes. A host or proxy may adapt the route for its deployment topology, but it should preserve the `DownloadsPublic` response shape.

### Rendering Desktop Rows

When rendering `desktop`:

1. Preserve server order.
2. Group or filter by `os` only for presentation; do not reorder the server's preferred installer without an explicit product decision.
3. Use `kind` to decide whether to navigate to `url` or present `command` for copying.
4. Display `minOsLabel` only when it is non-null.
5. Use `DESKTOP_OS_LABELS` and `DOWNLOAD_ARCHITECTURE_LABELS` instead of duplicating user-facing labels.
6. Replace the download action label with `OPEN_APP_LABEL` when the host's installation state says the app is ready to open.

### Rendering Mobile Options

For `mobile`:

- Render the App Store action only when `appStoreUrl` is non-null.
- Render the Google Play action only when `googlePlayUrl` is non-null.
- Render QR artwork only when `install` is present and non-null.
- Use `install.url` as the accessible destination and `install.qrPath` with `install.qrViewBoxSize` for the artwork.

The library owns no mobile URL fallback. This is deliberate: stale or fabricated links should not be introduced by a consumer when the server has not published a destination.

### Recording Events

Emit `DownloadActionEvent` for desktop installer and command actions using the selected row's `id`, `os`, and `architecture`. Do not infer the event from a display label, because labels can be null or can change without changing the row identity.

## Invariants And Edge Cases

- `APP_DOWNLOAD_KINDS` and `AppDownloadKind` must remain synchronized.
- A command row has no binary architecture in the documented model, so its `architecture` is null.
- A null store URL means that store is unavailable and should not be shown.
- An absent or null mobile `install` payload means no QR code is available.
- The QR path is server-generated and must not be paired with a separately constructed URL.
- `desktop` order defines the default installer for each system.
- All download destinations are server-controlled; the shared library does not hard-code application, package-manager, or store addresses.
- `DownloadActionEvent.action` distinguishes installation from command copying, while `id` identifies the exact published row.

## Relationship To The Frontend Package

The module is a type-and-constant boundary for the broader frontend core package. Components such as the download page, download hooks, and embedding hosts can consume this contract, but their implementations are outside the provided Types Downloads source. The nearby frontend type modules follow the same pattern: they define domain shapes while consumers decide how to fetch, render, persist, or report them.

The module also depends on the shared visitor operating-system vocabulary through `DesktopOs`. That dependency ensures that desktop download rows use the same operating-system identifiers as other visitor-facing platform logic.

## Published Artifact

The containing library publishes `@flamingo-stack/openframe-frontend-core` version `0.0.108` according to the repository ecosystem metadata. The OpenFrame OSS Frontend consumes this package through its frontend-core dependency edge. Changes to these exported interfaces or constants should therefore be treated as compatibility-sensitive changes for downstream frontend consumers.
