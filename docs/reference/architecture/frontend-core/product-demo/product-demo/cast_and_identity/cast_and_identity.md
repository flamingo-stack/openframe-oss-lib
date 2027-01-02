# Cast And Identity

The Cast And Identity area converts a host-supplied `ProductDemoCast` into the stable organizations, people, technicians, and devices used by each Product Demo screen.

## Responsibilities

- Accept invented companies, domains, users, technicians, and optional media from the host.
- Provide the cast through `ProductDemoCastProvider` and React hooks.
- Assign six customer seats and two technician seats to each screen.
- Normalize names into first names and initials.
- Generate deterministic screen-local IDs and hostnames.
- Return `null` or a descriptive error rather than rendering with partial identity data.

```mermaid
flowchart TD
    Host["Host Cast"] --> Provider["ProductDemoCastProvider"]
    Provider --> Hook["Product Demo Hooks"]
    Hook --> Resolver["Screen Cast Resolver"]
    Resolver --> Organizations["Organizations And People"]
    Resolver --> Devices["Stable Device Identities"]
    Organizations --> Fixtures["Screen Fixtures"]
    Devices --> Fixtures
```

## Core Contracts

`ProductDemoCast` contains a readonly company list. Each `ProductDemoCompany` has a name, domain, customer user, technician, and optional logo. The host must provide at least eight companies, matching six customer seats plus two technician seats.

The resolved `DemoCast` exposes four operations:

| Operation | Result |
| --- | --- |
| `organization(seat)` | Customer organization with a resolved user |
| `technician(seat)` | Technician person |
| `device(key)` | Device with hostname, operating system, and organization |
| `asker(staff)` | Technician for staff requests, otherwise the front-desk user |

## Deterministic Resolution

Companies are selected in a circular window based on the screen key. Neighboring screens overlap while receiving different seating arrangements. Location-based devices hash the organization name to select a place. Person-based laptops use a normalized first name, then hash the domain and device key to select a model. Hostnames are limited to 15 characters and fall back to `LAPTOP` when no Latin letters remain.

```mermaid
sequenceDiagram
    participant Host as Host Page
    participant Provider as Provider
    participant Screen as Product Screen
    participant Resolver as Cast Resolver
    Host->>Provider: Supply stable company list
    Screen->>Provider: Request screen cast
    Provider-->>Screen: Cast or null
    Screen->>Resolver: Resolve seats and devices
    Resolver-->>Screen: Organizations, people, and devices
```

## Failure Behavior

`ProductDemoCastProvider` permits a missing cast so a screen can remain in its loading state. `useProductDemoCast` throws when a screen explicitly requires a resolved cast but the provider is absent or undersized. These IDs are fixture identifiers only and must not be used as backend persistence or authorization identifiers.

## Source Components

The implementation is in `openframe-frontend-core/src/components/product-demo/cast.tsx`; device places and shared seat constants are in `openframe-frontend-core/src/components/product-demo/fixtures/shared.ts`.
