# Types Downloads

The Types Downloads module defines the shared contract for the OpenFrame download page. It describes the desktop installers and package-manager commands, mobile store destinations, server-generated QR-code data, display vocabulary, cache policy, and telemetry emitted when a visitor starts an installation.

The module is intentionally a data-only boundary. It does not select download URLs, construct QR codes, contact an app store, or perform an installation. Those values are supplied by the server through the public downloads projection and consumed by hosts such as the hub-rendered download page, the frontend content proxy, and the embedding example.

Source: [`openframe-frontend-core/src/types/downloads.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/downloads.ts)

## Module Scope

The module exports five TypeScript interfaces, one derived union type, one endpoint constant, one cache constant, and shared labels for rendering:

| Category | Exports | Responsibility |
| --- | --- | --- |
| Public response | `DownloadsPublic` | Groups desktop and mobile download data returned by the server. |
| Desktop rows | `AppDownload`, `AppDownloadKind` | Describes a binary installer or a package-manager command for one operating system. |
| Mobile links | `MobileAppLinks`, `MobileAppInstallLink` | Describes store URLs and the server-generated install-link QR artwork. |
| User actions | `DownloadActionEvent` | Records which desktop installation action a visitor took. |
| Route and freshness | `DOWNLOADS_API_PATH`, `DOWNLOADS_CACHE_SECONDS` | Defines the public endpoint and five-minute freshness window. |
| UI vocabulary | `DOWNLOADS_TITLE`, `DOWNLOADS_TAGLINE`, `DOWNLOADS_MOBILE_TITLE`, `DOWNLOADS_MOBILE_TAGLINE`, `DESKTOP_OS_LABELS`, `DOWNLOAD_ARCHITECTURE_LABELS`, `OPEN_APP_LABEL` | Keeps copy and button labels consistent across hosts. |

## Architecture Overview

The server owns the download projection. The Types Downloads module supplies the shape that connects that projection to the rendering host, while the visitor operating-system type supplies the allowed desktop platforms.

```mermaid
flowchart LR
    Server["Downloads API"] -->|"GET /api/downloads"| Projection["DownloadsPublic projection"]
    Projection --> Desktop["Desktop installers and commands"]
    Projection --> Mobile["Mobile store links and QR data"]
    Desktop --> Host["Download page host"]
    Mobile --> Host
    VisitorOs["DesktopOs from visitor OS utilities"] --> Desktop
    Host --> Action["DownloadActionEvent telemetry"]
```

### Runtime Responsibilities

1. A host requests the public downloads projection using `DOWNLOADS_API_PATH`.
2. The server returns `DownloadsPublic`, including only the desktop and mobile options that are available.
3. The host renders desktop rows according to their `kind`, operating system, architecture, and optional labels.
4. The host renders mobile store buttons and draws the QR code only when `mobile.install` is present.
5. The host emits `DownloadActionEvent` when a visitor downloads an installer or copies a command.

## Public Response Model

`DownloadsPublic` is the top-level wire shape:

```typescript
interface DownloadsPublic {
  desktop: AppDownload[];
  mobile: MobileAppLinks;
}
```

### Desktop Collection

`desktop` is an ordered list. The order is meaningful: for each operating system, the first installer is the default option presented to the visitor. The module does not sort, filter, or infer rows; the server supplies the order.

A desktop row uses `AppDownload`:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable row identifier used by the UI and action telemetry. |
| `kind` | `AppDownloadKind` | Either `binary` or `command`. |
| `os` | `DesktopOs` | Supported desktop operating system. |
| `architecture` | `string \| null` | Architecture label such as `universal`, `x64`, or `arm64`; `null` for commands. |
| `url` | `string \| null` | Installer address for a `binary` row. |
| `command` | `string \| null` | Complete command to paste for a `command` row. |
| `minOsLabel` | `string \| null` | Human-readable minimum operating-system requirement, such as `macOS 13+`. |
| `label` | `string \| null` | Package-manager name for a command or custom button wording for a binary. |

The row shape permits nullable fields because the two installation modes use different payloads. A binary normally supplies `url`, while a command supplies `command`; consumers should branch on `kind` rather than assuming both values are populated.

### Download Kinds

`APP_DOWNLOAD_KINDS` is the single declaration for the supported row kinds:

```typescript
const APP_DOWNLOAD_KINDS = ['binary', 'command'] as const;
type AppDownloadKind = (typeof APP_DOWNLOAD_KINDS)[number];
```

This creates a literal union, so readers and server adapters share the same vocabulary:

- `binary`: an installer file is available at `url`.
- `command`: a complete package-manager command is available at `command` and can be copied by the visitor.

### Mobile Collection

`MobileAppLinks` describes optional mobile distribution channels:

| Field | Type | Meaning |
| --- | --- | --- |
| `appStoreUrl` | `string \| null` | Apple App Store destination, when configured. |
| `googlePlayUrl` | `string \| null` | Google Play destination, when configured. |
| `install` | `MobileAppInstallLink \| null \| undefined` | Optional server-provided install URL and QR artwork. |

A missing or null store URL means that store is not offered. A missing or null `install` value means the host must not draw a QR code.

`MobileAppInstallLink` keeps the encoded destination and rendered artwork together:

| Field | Type | Meaning |
| --- | --- | --- |
| `url` | `string` | Absolute address encoded by the QR code. |
| `qrViewBoxSize` | `number` | Square SVG view-box side length, including the quiet zone. |
| `qrPath` | `string` | SVG path containing the dark QR modules as filled rectangles. |

The server owns both the URL and the QR path. This prevents a host from generating artwork for a different destination and keeps the library independent of any particular website host.

## Rendering Vocabulary

The module centralizes copy and display labels so all hosts render the same experience.

### Page Copy

| Constant | Value | Use |
| --- | --- | --- |
| `DOWNLOADS_TITLE` | `Download OpenFrame` | Default page title. |
| `DOWNLOADS_TAGLINE` | `Install it on the computer you manage IT from, and on your phone. One account everywhere.` | Default desktop-and-mobile subtitle. |
| `DOWNLOADS_MOBILE_TITLE` | `Get the OpenFrame app` | Title when a host offers mobile only. |
| `DOWNLOADS_MOBILE_TAGLINE` | `Alerts and tickets on your phone, signed in with the account you already have.` | Mobile-only subtitle. |
| `OPEN_APP_LABEL` | `Open the app` | Replacement label after an installer is being opened. |

### Operating-System Labels

`DESKTOP_OS_LABELS` maps the `DesktopOs` values to button and card names:

```typescript
const DESKTOP_OS_LABELS: Record<DesktopOs, string> = {
  mac: 'Mac',
  windows: 'Windows',
  linux: 'Linux',
};
```

### Architecture Labels

`DOWNLOAD_ARCHITECTURE_LABELS` maps architecture identifiers to visitor-facing text:

| Identifier | Display label |
| --- | --- |
| `universal` | `Apple Silicon and Intel` |
| `x64` | `x64` |
| `arm64` | `ARM` |

The map is intentionally keyed by `string` because the response model allows the server to provide architecture identifiers beyond the currently documented values. A host should provide a sensible fallback when an identifier is not in the map.

## Endpoint And Cache Policy

The public projection is requested from:

```typescript
const DOWNLOADS_API_PATH = '/api/downloads';
const DOWNLOADS_CACHE_SECONDS = 300;
```

`DOWNLOADS_API_PATH` is the hub route. Embedding hosts may prefix it through their own proxy, but the shared type module does not encode a host-specific prefix.

`DOWNLOADS_CACHE_SECONDS` defines a five-minute freshness period for the route and page revalidation. It is a cache policy value, not a client-side polling instruction. Hosts should use it when configuring their CDN or server-rendering cache rather than repeatedly fetching the endpoint in the browser.

## Action Telemetry

`DownloadActionEvent` represents a user action on a desktop row:

```typescript
interface DownloadActionEvent {
  action: 'installer' | 'command';
  id: string;
  os: DesktopOs;
  architecture: string | null;
}
```

The `action` discriminant identifies the interaction:

- `installer`: the visitor activated a download button for a binary installer.
- `command`: the visitor copied an installation command.

`id` identifies the source row. The source comment gives examples such as `mac`, `windows-arm64`, and `homebrew`; these are examples of server-provided identifiers, not an exhaustive enum. `os` and `architecture` preserve the row context for analytics. Commands normally report a null architecture because package-manager rows are not tied to a binary architecture in this contract.

## Data Flow

The following flow shows how the response fields become rendered controls and telemetry.

```mermaid
flowchart TD
    Request["Host requests the downloads route"] --> Response["Server returns DownloadsPublic"]
    Response --> DesktopRows["Read desktop rows in server order"]
    Response --> MobileLinks["Read mobile store links"]
    DesktopRows --> KindCheck{{"Binary or command?"}}
    KindCheck -->|"binary"| Installer["Render installer action from url"]
    KindCheck -->|"command"| Command["Render copy action from command"]
    Installer --> InstallerEvent["Emit installer DownloadActionEvent"]
    Command --> CommandEvent["Emit command DownloadActionEvent"]
    MobileLinks --> StoreCheck{{"Store URL present?"}}
    StoreCheck -->|"yes"| StoreButton["Render store button"]
    StoreCheck -->|"no"| NoStore["Do not render that store"]
    MobileLinks --> QrCheck{{"Install data present?"}}
    QrCheck -->|"yes"| Qr["Render QR path with qrViewBoxSize"]
    QrCheck -->|"no"| NoQr["Do not render QR code"]
```

## Component Interaction

The module has a small dependency surface but supports several kinds of hosts. The `DesktopOs` type is imported from the visitor-operating-system utility module, while all download-specific data is defined locally.

```mermaid
sequenceDiagram
    participant Host as Download page host
    participant Route as Public downloads route
    participant Types as Types Downloads contract
    participant Visitor as Visitor
    Host->>Route: Request /api/downloads
    Route-->>Host: DownloadsPublic
    Host->>Types: Interpret desktop and mobile fields
    Types-->>Host: Shared labels and discriminants
    Visitor->>Host: Select installer or copy command
    Host-->>Types: Create DownloadActionEvent shape
    Host-->>Visitor: Start download or copy command
```

The contract is consumed by more than one presentation surface. The file comments identify hub server-side rendering, the frontend `/content` proxy, and the embedding example as hosts. This lets those surfaces share the same response vocabulary without embedding route ownership or application-specific URLs in the library.

## Process Flows

### Desktop Installation Flow

1. The host receives an ordered `desktop` array.
2. It groups or presents rows by `os` and uses `DESKTOP_OS_LABELS` for visible names.
3. It distinguishes installers from commands with `kind`.
4. For a `binary`, it uses `url` and may show `minOsLabel`, `architecture`, and `label`.
5. For a `command`, it exposes `command` as the complete copyable value and may use `label` for package-manager text.
6. After the action, it emits an event with the row `id`, operating system, architecture, and action kind.
7. Once the installer is on its way, the host may replace the download label with `OPEN_APP_LABEL`.

### Mobile Installation Flow

1. The host reads `mobile.appStoreUrl` and `mobile.googlePlayUrl`.
2. It renders only stores whose values are non-null.
3. If `mobile.install` exists, it uses `url`, `qrViewBoxSize`, and `qrPath` together to render the QR artwork.
4. If `mobile.install` is absent or null, the host omits the QR control rather than attempting to create one locally.
5. When no desktop rows are available but mobile links exist, the host can use the mobile-only title and tagline constants.

## Validation And Consumer Guidance

Consumers should preserve the following invariants when adapting or rendering this contract:

- Treat `desktop` as server-ordered; do not assume a fixed number of rows.
- Branch on `kind` before reading `url` or `command`.
- Treat nullable URLs and optional install data as intentional availability signals.
- Keep `MobileAppInstallLink.url` and `MobileAppInstallLink.qrPath` together when rendering.
- Use `DesktopOs` values and `DESKTOP_OS_LABELS` rather than inventing alternate operating-system names.
- Use the architecture label map when a known architecture is present, with a fallback for future server values.
- Emit `DownloadActionEvent` using the row's original `id`, `os`, and `architecture`.
- Do not hard-code store links, installer links, QR content, or a website host in the frontend.
- Respect the five-minute cache window for the public projection.

## Extension Considerations

The current contract is extensible without changing the top-level response shape. New desktop architectures can be added as string keys, and new rows can be added to the ordered `desktop` array. New installation mechanisms would require extending `APP_DOWNLOAD_KINDS`, `AppDownload`, and the `DownloadActionEvent.action` union together so the server, renderer, and telemetry remain exhaustive.

By contrast, changes to the public field names, the `binary` and `command` discriminants, or the nullable-versus-optional behavior are wire-contract changes. They should be coordinated across every host that renders the download page and every producer that serves `DownloadsPublic`.
