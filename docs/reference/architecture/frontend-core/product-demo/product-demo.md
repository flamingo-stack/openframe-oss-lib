# Product Demo

The Product Demo module provides deterministic, host-controlled product screens for demonstrations, marketing pages, walkthroughs, and embedded previews. It assembles realistic customer, technician, device, cloud-tenant, knowledge-base, log, policy, remote-session, and script data without requiring live service calls.

The module belongs to the `@flamingo-stack/openframe-frontend-core` frontend library. Its public surface is centered on `ProductScreen`, `ProductDemoCastProvider`, the cast types, the screen view types, and fixture builders. The fixtures are intentionally shaped like the feature components they feed, so the same product UI can render a believable scenario while remaining isolated from production data.

## Purpose and Design Goals

Product Demo is designed around four constraints:

- **Stable output:** `DEMO_NOW` fixes the reference instant, while derived timestamps and local demo dates keep screenshots and server-rendered output consistent.
- **Coherent identity:** a host supplies a cast of invented companies and people once. Every screen resolves its customers, technicians, and devices from that cast, so names and ownership remain consistent across the story.
- **Real feature contracts:** fixtures use the types and helper functions exported by the corresponding Devices, Logs, Policies, Knowledge Base, Remote Session, Cloud Tenants, and Scripts features.
- **Progressive screen loading:** screen code is loaded only after the surrounding page has left its loading scope. Until then, the frame retains the screen-specific loading view instead of mounting and unmounting a second layout.

## Architecture Overview

```mermaid
flowchart TD
    Host["Demo Host"] --> Provider["ProductDemoCastProvider"]
    Provider --> Cast["Product Demo Cast"]
    Cast --> Resolver["Screen Cast Resolver"]
    Resolver --> Fixtures["Deterministic Fixtures"]
    Fixtures --> Screens["Product Screen Views"]
    Registry["Screen Registry"] --> Loader["Lazy Screen Loader"]
    Loader --> Screens
    Screens --> Frame["Product Screen Frame"]
    Frame --> Full["Readable Rendering"]
    Frame --> Compact["Compact Rendering"]
```

The host owns the cast. The provider makes it available to all product screens. A screen resolves its own `DemoCast`, then passes that cast to a fixture builder. The resulting feature-shaped data is supplied to the product view. `ProductScreen` controls loading, layout selection, and responsive rendering around the view.

## Module Responsibilities

| Area | Responsibility | Main code surface |
| --- | --- | --- |
| Cast and identity | Converts invented companies into stable organizations, people, and devices for one screen | `cast.tsx` |
| Shared demo constants | Defines seats, device places, fleet order, fixed time, and time helpers | `fixtures/shared.ts` |
| Cloud tenants | Builds connected and disconnected Microsoft 365 and Google Workspace rows | `fixtures/cloud-tenants.ts` |
| Devices | Builds the managed fleet, facets, counts, connectivity states, and Windows search result | `fixtures/devices.ts` |
| Knowledge | Builds a client-specific onboarding runbook | `fixtures/knowledge.ts` |
| Logs | Builds sign-in events, facets, selected details, and the selected device card | `fixtures/logs.ts` |
| Policies | Builds fleet-wide policy rows and computes summary status from host counts | `fixtures/policies.ts` |
| Remote session | Builds a front-desk support session with chat and desktop state | `fixtures/remote-session.ts` |
| Scripts | Builds a PowerShell cleanup script, schedule, executions, and selected output | `fixtures/scripts.ts` |
| Screen shell | Loads registered screens, preserves loading state, and selects full or compact layouts | `product-screen.tsx` |
| Screen contracts | Defines the common `compact` prop for all screen modules | `types.ts` |

## Screen Rendering Flow

```mermaid
sequenceDiagram
    participant Host as "Demo Host"
    participant Provider as "Cast Provider"
    participant ProductScreen as "Product Screen"
    participant Loader as "Screen Loader"
    participant Fixture as "Fixture Builder"
    participant View as "Feature View"

    Host->>Provider: Provide cast
    Host->>ProductScreen: Request screen key
    ProductScreen->>ProductScreen: Check loading scope and cast
    ProductScreen->>Loader: Load screen module after loading
    Loader-->>ProductScreen: Return screen component
    ProductScreen->>Fixture: Resolve screen cast and build fixture
    Fixture-->>View: Return feature-shaped data
    View-->>ProductScreen: Render full or compact view
```

When the cast is absent or insufficient, the screen remains in its loading state. When the page is inside a loading scope, `ProductScreen` does not fetch screen code. Once loading ends, the screen loader resolves the component and keeps it in the module-level `LOADED_SCREENS` map, allowing a screen revisited during the page lifetime to render immediately.

## Identity And Fixture Coherence

A `ProductDemoCast` contains a list of companies. Each company has a domain, a customer user, and a technician. `resolveProductDemoCast` selects a window of companies for a screen, assigns six customer seats and two technician seats, and exposes functions for resolving organizations, technicians, devices, and the assistant's asker.

Device hostnames are deterministic. Named places such as `FRONTDESK` and `RECEPTION` use a stable selection derived from the organization name. Personal laptops use a normalized first name plus a model suffix, constrained to the Windows hostname limit. The same organization and device key therefore produce the same identity on every render.

```mermaid
flowchart LR
    Companies["Host Companies"] --> Window["Screen Company Window"]
    Window --> Customers["Six Customer Seats"]
    Window --> Technicians["Two Technician Seats"]
    Customers --> Organizations["Demo Organizations"]
    Organizations --> Devices["Demo Devices"]
    Technicians --> Askers["Technician or Customer Asker"]
    Devices --> Fixtures["Feature Fixtures"]
    Askers --> Scripts["Script Provenance"]
```

## Deterministic Scenario Data

The shared fixture constants establish an ordinary demo morning around October 6, 2026:

- The fleet contains eight managed devices across Windows, macOS, and Linux.
- The Devices screen searches for `Windows` and derives its filtered result from the fleet.
- One reception desktop is offline and carries unread notifications.
- Cloud tenants include Microsoft 365 and Google Workspace connections, with one disconnected tenant.
- Logs show sign-in activity, including a selected new-country sign-in and a burst of failed sign-ins.
- Policies include a critical disk-encryption policy with seven failing hosts; the remaining policies pass.
- The remote-session story resolves a front-desk printer issue through chat and a restarted print spooler.
- The Scripts story uses a PowerShell temporary-file cleanup, a daily 11:00 PM schedule, and execution history containing running, failed, and successful runs.

## Responsive And Loading Behavior

`ProductScreen` renders through `ProductScreenFrame` with a full height of 440 pixels or a compact height of 300 pixels by default. Full screens use a readable width, with wider minimum layouts for Devices, Logs, Software Update, and Scripts. Compact screens use a narrow layout and can define a phone-specific layout width, as Remote Session does.

The Devices screen demonstrates the shared loading contract particularly clearly. Its loading and loaded states use the same toolbar, table or card breakpoint, page size, and compact column rules. This prevents a loading skeleton from changing the dimensions of the final screen.

## Usage Model

A host should create a cast with at least `DEMO_COMPANIES_PER_SCREEN` companies, mount `ProductDemoCastProvider` around the product screens, and then render one or more `ProductScreen` instances by screen key. The host can randomize the company order per visit, but the cast must remain stable for the duration of the page so the screens tell one coherent story.

The module does not invent a cast itself. This is deliberate: the host controls names, logos, and customer context, while the library controls how those identities flow into fixtures and feature views.

## Operational Boundaries

Product Demo is presentation data, not a service integration. It should not be used as a persistence layer, an authorization source, or a substitute for API responses. Fixture actions such as policy menu callbacks are no-ops because the screens demonstrate appearance and state rather than mutate backend data.

The module also assumes the feature contracts it imports remain compatible. Changes to Devices, Logs, Policies, Knowledge Base, Remote Session, Cloud Tenants, or Scripts view props may require corresponding fixture updates.

## Detailed Areas

Detailed documentation is organized into the following generated areas:

- [Cast And Identity](product-demo/cast_and_identity/cast_and_identity.md) — host-controlled companies, screen seating, people, and deterministic devices.
- [Fixture Builders](product-demo/fixture_builders/fixture_builders.md) — feature-shaped data for tenants, devices, knowledge, logs, policies, remote sessions, and scripts.
- [Screen Loading And Contracts](product-demo/screen_loading_and_contracts/screen_loading_and_contracts.md) — lazy screen loading, responsive layouts, and the Devices screen contract.

## Related Package Context

The Product Demo module is part of the published `@flamingo-stack/openframe-frontend-core` package at version `0.0.108`. The package is consumed by the OpenFrame OSS Frontend. The wider library also publishes backend Maven modules and Rust packages, but those services are not runtime dependencies of this frontend-only demonstration module.
