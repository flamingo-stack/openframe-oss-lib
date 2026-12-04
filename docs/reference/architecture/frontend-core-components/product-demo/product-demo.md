# Product Demo

The Product Demo module is a reusable, client-side demonstration surface in the OpenFrame frontend library. It assembles realistic product data, a configurable cast of people and organizations, and lazy-loaded product screens into a deterministic story that can be embedded in a hero, explorer, or other host page.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. Its implementation is under `openframe-frontend-core/src/components/product-demo` in the OpenFrame OSS Library repository.

## Purpose

Product Demo exists to show representative OpenFrame workflows without requiring a live tenant, device fleet, remote session, knowledge base, or script-execution backend. It provides:

- Stable fixture data for common product areas.
- Host-supplied portraits and customer logos with initials as a safe fallback.
- Screen framing, loading, sizing, and lazy module loading.
- A compact rendering mode for narrow cards and responsive presentations.
- Product-native feature views rather than bespoke mock markup.

The result is a coherent story: technicians manage customer devices, inspect policy health, read a knowledge-base runbook, connect to a remote desktop, and review an AI-authored script and its execution history.

## Architecture Overview

```mermaid
flowchart TD
    Host["Demo Host"] --> CastProvider["Product Demo Cast Provider"]
    CastProvider --> Cast["Resolved Demo Cast"]
    Cast --> Fixtures["Scenario Fixtures"]
    Fixtures --> ScreenRegistry["Product Screen Registry"]
    ScreenRegistry --> ProductScreen["Product Screen"]
    ProductScreen --> Frame["Product Screen Frame"]
    ProductScreen --> Loading["Screen Loading State"]
    Frame --> FeatureViews["Product Feature Views"]
    Fixtures --> FeatureViews
```

The architecture has four layers:

1. **Cast resolution** supplies stable people and organizations and applies host-owned images.
2. **Fixtures** translate the cast into feature-specific rows, summaries, messages, articles, and execution history.
3. **Screen orchestration** chooses a screen from the registry and loads its implementation on demand.
4. **Feature views** render the same product components used elsewhere in the frontend package.

## Module Contents

| Area | Primary components | Responsibility |
| --- | --- | --- |
| Cast | `ProductDemoCast`, `DemoCast`, `DemoPerson`, `DemoOrganization` | Resolve demo identities and host-provided images. |
| Screen contract | `ProductScreenViewProps`, `ProductScreenComponent` | Define the common screen API. |
| Screen shell | `ProductScreen`, `ProductScreenProps` | Load, frame, size, and render a product screen. |
| Device screen | `DevicesScreenViewProps` | Show a Windows-filtered device table. |
| Cloud tenants | `CloudTenantsFixture` | Model Microsoft 365 and Google Workspace tenants. |
| Devices | `DevicesFixture` | Model managed devices, connectivity, facets, and notifications. |
| Knowledge | `KnowledgeFixture` | Model a published onboarding runbook. |
| Policies | `DemoPolicy`, `PoliciesFixture` | Model policy health and computed fleet summaries. |
| Remote session | `RemoteSessionFixture` | Model a technician and end user working in a live session. |
| Scripts | `DemoScript`, `DemoExecution`, `ScriptsFixture` | Model an AI-authored PowerShell script and its scheduled runs. |

## Cast Resolution

The cast separates library-owned story data from host-owned media. The library defines the people, organizations, names, roles, domains, identifiers, and initials. A host can provide an avatar URL for a person or a logo URL for an organization without changing the fixture definitions.

`ProductDemoCast` accepts two optional maps:

- `people`, keyed by persona slug such as `tech`, `leo`, or `alex-reed`.
- `organizations`, keyed by customer key such as `acme`, `northbridge`, or `harbor`.

`resolveProductDemoCast` merges those media values into the canonical cast. Missing or null media becomes `undefined`, allowing product components to render initials. `ProductDemoCastProvider` makes the host cast available to descendant screens, and `useProductDemoCast` returns a memoized resolved cast.

```mermaid
flowchart LR
    HostMedia["Host Portraits And Logos"] --> Provider["Product Demo Cast Provider"]
    Provider --> Resolver["Resolve Product Demo Cast"]
    Defaults["Canonical Demo People And Organizations"] --> Resolver
    Resolver --> Person["Resolved Person"]
    Resolver --> Organization["Resolved Organization"]
    Person --> Fallback["Avatar Or Initials"]
    Organization --> Fallback
```

### Cast Invariants

- A person is identified by a stable demo key and exposes an `id`, `slug`, `name`, `initials`, and role.
- An organization exposes an `id`, `name`, `initials`, and domain.
- A technician is distinguished from an end user through the person role.
- Host media is optional and never required for a screen to render.
- Screens should consume the resolved cast instead of duplicating persona or organization data.

## Scenario Fixtures

Fixtures are builders or immutable values that convert the resolved cast into the props expected by product feature components. They intentionally use realistic edge cases rather than empty placeholder rows.

### Cloud Tenants

`buildCloudTenantsFixture` creates six tenant rows: Microsoft 365 and Google Workspace entries for Acme, Northbridge, and Harbor. Five tenants have write access. Harbor's Google Workspace tenant is disconnected and has a much older `lastReadAt` value, providing a visible connection-health exception.

Each row derives its identifier, customer name, domain, and customer image from the resolved organization. The fixture also exposes a fixed demo clock so relative timestamps remain consistent.

### Devices

`buildDevicesFixture` maps the shared demo fleet into `DeviceRow` values. Rows include:

- Managed status and online or offline connectivity.
- Device type, operating system, hostname, and last-seen time.
- Customer identity and optional customer logo.
- Unread notification counts for the reception and Leo devices.

Facet counts are computed from the exact rows, covering status, connectivity, device type, operating system, and organization. `buildWindowsDevicesFixture` derives the search result used by the device screen and updates the filtered and total counts accordingly.

### Knowledge Base

`buildKnowledgeFixture` creates a published article titled as a new-laptop runbook for Acme. It includes customer, onboarding, and runbook tags, a cast-derived author, and Markdown content describing enrollment, disk encryption, standard applications, account creation, Wi-Fi, printers, and ticket closure.

The fixture demonstrates that knowledge content can be contextualized with the same organizations and devices used by other screens.

### Policies

`POLICIES_FIXTURE` models four policies across a fleet of 213 hosts:

- **Disk encryption:** critical and failing on seven hosts.
- **Firewall on:** critical and passing everywhere.
- **Screen lock:** low severity and passing everywhere.
- **No local admins:** low severity and passing everywhere.

The summary is produced by `computePolicySummary`, and each table status is produced by `getPolicyTableStatus`. This is important because the demo exercises the product's own policy interpretation instead of hard-coding a second representation of summary state.

### Remote Session

`buildRemoteSessionFixture` models a connected front-desk laptop session. Leo, the end user, reports an offline printer. Dana, the technician, says they are on the screen, restarts the print spooler, and receives confirmation that printing works.

The fixture distinguishes technician messages, which carry the technician portrait, from end-user messages, which use the product's plain-name presentation. It also supplies the display label, empty display and action groups, and the desktop's printer, clock, and date.

### Scripts

`buildScriptsFixture` models an AI-assisted workflow around a PowerShell script named **Clear temp files**. The script clears Windows temporary folders and the update download cache, reports reclaimed disk space, and exits successfully.

The fixture includes:

- Script source and PowerShell shell type.
- Mingo as author and a cast-derived person as approver.
- A daily 11:00 PM schedule targeting 213 devices.
- Seven execution rows, including successful, running, failed, scheduled, and AI-assistant-triggered runs.
- A selected completed execution whose output contains cleanup counts, freed space, and exit code.

Execution timestamps are built from the demo calendar day so the table reads consistently across time zones.

## Screen Contract And Rendering

Every screen implements `ProductScreenComponent`, a React component receiving `ProductScreenViewProps`. The shared `compact` flag allows a screen to reduce columns or hide secondary panels when rendered in a narrow presentation.

`ProductScreen` is the orchestration entry point. It:

1. Reads the current loading scope.
2. Starts a registry loader only when the screen is outside a page loading scope.
3. Stores arrived screen components in the module-level `LOADED_SCREENS` map.
4. Keeps the screen's loading view mounted until the implementation arrives.
5. Renders the loaded component inside `ProductScreenFrame`.

This avoids Suspense-driven loading teardown and prevents the loading view from flashing twice. A screen shown again during the page lifetime can render immediately because its component remains cached.

```mermaid
sequenceDiagram
    participant Host as "Host Page"
    participant Screen as "Product Screen"
    participant Registry as "Screen Registry"
    participant Frame as "Product Screen Frame"
    participant View as "Feature View"

    Host->>Screen: Select screen key
    Screen->>Frame: Mount label, height, and layout width
    Frame-->>Screen: Provide loading scope
    Screen->>Screen: Render screen-specific loading view
    Screen->>Registry: Load screen module when allowed
    Registry-->>Screen: Return screen component
    Screen->>Screen: Cache component and re-render
    Screen->>View: Render product-native feature view
    View-->>Frame: Draw loaded screen
```

### Frame Dimensions

The standard frame height is `440` pixels. Compact screens default to `300` pixels. A caller can override the height through `ProductScreenProps`.

Some screens require a minimum layout width so their product-native tables and forms remain legible:

| Screen | Minimum layout width |
| --- | ---: |
| Devices | 1120 pixels |
| Logs | 1360 pixels |
| Software update | 1400 pixels |
| Scripts | 1400 pixels |

The remote-session compact view uses a 380-pixel layout width and scales from zero. Other screens retain their minimum layout width and let the frame scale or crop the presentation rather than silently switching to an unreadable layout.

## Devices Screen

`DevicesScreenView` is a focused composition of `DevicesPanelView`. It presents:

- A fixed `Windows` search value in the toolbar.
- Table mode with the product grid layout.
- The rows supplied by the device fixture.
- The exact filtered count rather than a simulated page size.
- A compact mode that hides the organization column.
- The product's own loading behavior when `loading` is true.

The screen intentionally omits a duplicate page header and closed row menu. The surrounding demo supplies the job context, while the table preserves the visual language and interaction model of the Devices feature.

## Loading And Responsive Behavior

Loading is treated as part of the screen contract. `ScreenLoading` renders a registered screen-specific loading component when one exists, otherwise it renders `UnifiedSkeleton`. Both are wrapped in a bare `LoadingScope` so the first frame and the asynchronous fallback share the same visual state.

The shell calculates a layout width independently from the host's requested design width. This gives each screen enough room for its important columns and controls while still allowing an embed to scale down. The `compact` flag is not merely a CSS breakpoint: it is passed into the loaded screen so the screen can intentionally omit secondary content.

## Data Flow Through a Demo

```mermaid
flowchart TD
    Input["Host Cast And Screen Key"] --> Context["Cast Context"]
    Context --> Resolved["Resolved Cast"]
    Resolved --> Builder["Fixture Builder"]
    Builder --> Props["Feature Props"]
    Props --> ScreenView["Product-Native Screen View"]
    ScreenView --> Shell["Framed Demo Presentation"]
```

A typical host integration resolves the cast once, places the provider around the demo surface, builds or selects a fixture for the requested story, and renders a `ProductScreen` using the corresponding registry key. The screen implementation remains responsible for presentation; the fixture remains responsible for deterministic data.

## Extension Guidance

When adding a new Product Demo story:

1. Add shared identities or fleet entries only when the story needs a reusable entity.
2. Define a feature-specific fixture interface that matches the target product view.
3. Build data from `DemoCast` so host branding and initials behave consistently.
4. Prefer product computation functions for derived summaries and statuses.
5. Keep timestamps relative to the shared demo clock or demo calendar day.
6. Add a screen-specific loading component when the loaded view has a distinctive structure.
7. Register the screen loader and label through the existing screen registry conventions.
8. Support `compact` by removing secondary columns or panels rather than changing the story's meaning.

## Operational Considerations

Product Demo is presentation-only. Its fixture data does not represent a connected tenant and its action handlers are generally no-ops intended to preserve the shape of product controls. It should not be used as a data source for production operations, authorization decisions, device actions, policy enforcement, or script execution.

The package is published in the OpenFrame OSS Library at version `0.0.108` for the frontend artifact. The broader repository also publishes backend and agent artifacts, but those are separate from the Product Demo runtime described here.

## Summary

Product Demo provides a coherent, branded, and deterministic product narrative. Cast resolution supplies safe identity fallbacks, fixtures supply realistic operational states, and the screen shell delivers lazy loading and responsive framing. Because the screens reuse product-native feature components, the demo remains close to the behavior and visual structure that users encounter in OpenFrame itself.
