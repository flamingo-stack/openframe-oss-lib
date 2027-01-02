# Cast And Identity

The Cast And Identity module provides the deterministic identity layer for Product Demo screens. It converts a host-supplied cast of invented companies and people into screen-specific organizations, technicians, users, and devices. Product Demo fixtures can therefore render realistic, internally consistent data without inventing names or replacing one company with another while a screen is loading.

The module is implemented in `openframe-frontend-core/src/components/product-demo/cast.tsx` and relies on the shared demo fixture definitions in `openframe-frontend-core/src/components/product-demo/fixtures/shared.ts`.

## Purpose and Scope

Cast And Identity separates **who appears in a demo** from **what a demo screen displays**:

- The host supplies companies, domains, people, and optional avatar or logo URLs through `ProductDemoCast`.
- The provider makes that cast available to product screens through React context.
- Screen resolution assigns a stable subset of companies to each screen.
- Identity helpers derive display-ready people and organizations, including IDs, first names, and initials.
- Device helpers derive deterministic hostnames and attach each device to its owning organization.
- Screens receive a `DemoCast` interface rather than accessing raw host data or constructing identities themselves.

This module is presentation-fixture infrastructure. It does not persist entities, call an API, authenticate users, or generate production organization identifiers.

## Position in Product Demo Architecture

Cast And Identity sits between the host page that chooses demo data and the Product Demo screens that consume it. Shared fixture metadata defines the available customer seats and device places, while this module resolves those places against the supplied cast.

```mermaid
flowchart TD
    HostPage["Host Page"] -->|"ProductDemoCast"| Provider["ProductDemoCastProvider"]
    Provider --> Context["ProductDemoCastContext"]
    Context --> Hook["useProductDemoCast"]
    Hook --> Resolver["resolveProductDemoCast"]
    SharedFixtures["Shared Demo Fixtures"] --> Resolver
    ScreenKeys["Product Screen Keys"] --> Resolver
    Resolver --> ScreenFixtures["Product Demo Screen Fixtures"]
    ScreenFixtures --> ProductScreens["Product Demo Screens"]
```

## Core Contracts

### Product Demo Person

`ProductDemoPerson` is the host-facing person definition:

- `name` is the complete display name.
- `avatarUrl` is optional and may be `null`.
- When no avatar is supplied, consuming UI can derive an avatar from initials.

### Product Demo Company

`ProductDemoCompany` describes an invented company and the two people associated with it:

- `name` and `domain` identify the company in the demo.
- `logoUrl` is optional and may be `null`.
- `user` is the person who uses the company's computers.
- `technician` is the person who looks after the company's computers.

The separation between `user` and `technician` allows a screen to show a managed-service relationship rather than making every person a customer user.

### Product Demo Cast

`ProductDemoCast` contains a readonly `companies` collection. The host can draw or shuffle this collection before mounting the provider. The module does not mutate or reorder the supplied array.

A screen requires `DEMO_COMPANIES_PER_SCREEN` companies. The shared fixtures define six customer seats and two technician seats, so the minimum is eight companies per screen.

### Resolved Demo Types

The resolver converts host-facing types into screen-facing types:

- `DemoPerson` adds an ID, first name, and initials.
- `DemoOrganization` adds an ID and a resolved user.
- `DemoDevice` adds an ID, a generated hostname, an operating system, and its organization.
- `DemoCast` exposes functions for resolving an organization, technician, device, or asker.

This contract keeps screen fixtures independent of the host's original object shape.

## Screen Seating and Identity Resolution

`resolveProductDemoCast` first selects the companies assigned to a screen. The selection starts at an offset derived from the screen's position in `PRODUCT_SCREEN_KEYS`. The offset is `DEMO_COMPANIES_PER_SCREEN - 1`, which deliberately causes neighboring screens to overlap while changing their seating arrangement.

The selection wraps around the supplied company list. As a result:

1. Every screen receives exactly `DEMO_COMPANIES_PER_SCREEN` companies.
2. A valid cast can support more screens than it has unique companies by reusing companies cyclically.
3. The host's randomized company order remains the source of variation between visits.
4. Once the host cast is stable, a screen's organizations, people, and devices remain stable.

```mermaid
flowchart LR
    Cast["Host Cast"] --> CompanyList["Ordered Company List"]
    Screen["Product Screen Key"] --> Start["Screen Start Offset"]
    CompanyList --> Seating["Circular Screen Seating"]
    Start --> Seating
    Seating --> CustomerSeats["Six Customer Seats"]
    Seating --> TechnicianSeats["Two Technician Seats"]
    CustomerSeats --> Organizations["Resolved Organizations"]
    TechnicianSeats --> Technicians["Resolved Technicians"]
    Organizations --> Devices["Resolved Devices"]
```

## Person and Organization Normalization

The internal `personOf` helper creates a `DemoPerson` from a host person and an explicit ID:

- `firstName` is derived by `personFirstName(name, name)`.
- `initials` are derived by `personInitials(name)`.
- `null` avatar values are normalized to `undefined`.
- The supplied name is retained as the display name.

For each customer seat, the organization resolver creates an ID in the form `org-<seat>` and a user ID in the form `user-<seat>`. For each technician seat, the technician resolver creates an ID in the form `technician-<seat>`.

These IDs are intentionally local to a resolved screen. They are fixture identifiers, not backend entity IDs, and should not be used as persistence keys or authorization subjects.

## Device Resolution

The shared fixture file defines the device places used by the Devices screen. Each place includes:

- A customer seat.
- An operating system: `WINDOWS`, `MAC_OS`, or `LINUX`.
- A list of possible location prefixes, or no prefixes for person-named laptops.
- A list of device model suffixes.

`deviceOf` resolves a place against the organization at that place's customer seat. Device IDs use the form `device-<key>`.

### Hostname Rules

Hostname generation is deterministic and constrained by `HOSTNAME_MAX`, which is 15 characters:

- Devices with `places` select a location prefix using a hash of the organization name.
- Person-named laptops use the organization's user's first name.
- Names are normalized with Unicode NFD normalization.
- Non-Latin letters and punctuation are removed.
- The result is uppercased and truncated to leave room for a hyphen and model suffix.
- If no Latin letters remain, the fallback prefix is `LAPTOP`.
- A model is selected using a hash of the organization domain and device key.
- If a chosen prefix and model would exceed the limit, only fitting models are considered; if none fit, the original model list is used.

For example, a person-named laptop may resolve to a hostname shaped like `HYEJIN-T14`, while a location-based device may resolve to a name shaped like `FRONTDESK-LT02`. The exact choice is stable for the same organization and device key.

```mermaid
flowchart TD
    DeviceKey["Demo Device Key"] --> Place["Device Place Definition"]
    Place --> CustomerSeat["Customer Seat"]
    CustomerSeat --> Organization["Resolved Organization"]
    Organization --> Prefix["Location Prefix or User First Name"]
    Prefix --> Normalize["Normalize and Limit Prefix"]
    Place --> Models["Candidate Models"]
    Organization --> Hash["Deterministic Model Hash"]
    Models --> Hash
    Normalize --> Hostname["Stable Hostname"]
    Hash --> Hostname
    Organization --> Device["Demo Device"]
    Hostname --> Device
```

## The Demo Cast Interface

Each resolved `DemoCast` exposes four operations:

| Operation | Input | Result | Intended Use |
| --- | --- | --- | --- |
| `organization` | Customer seat | `DemoOrganization` | Customer cards, ownership, and user identity |
| `technician` | Technician seat | `DemoPerson` | Technician or staff views |
| `device` | Device key | `DemoDevice` | Device lists, device details, and ownership |
| `asker` | Staff flag | `DemoPerson` | Request text that identifies who asks the assistant |

The `asker` operation returns a technician when `staff` is true. Otherwise, it returns the user of the `frontDesk` device's organization. This gives screens a consistent distinction between internal staff requests and customer requests.

## Provider and Hooks

`ProductDemoCastProvider` stores the host cast in `ProductDemoCastContext`. It should be mounted once around the Product Demo screens that need shared identities.

`useProductDemoCasts` returns either:

- A function that resolves a `DemoCast` for a requested screen, when a cast exists and has at least eight companies.
- `null` while the cast is absent or insufficient.

The hook uses memoization so the resolver function remains stable while the cast reference remains stable. This prevents unnecessary downstream fixture reconstruction.

`useProductDemoCast` resolves one screen's cast and throws a descriptive error if no valid provider value is available. The error is intentional: a Product Demo screen must not silently render with partial identities or switch to internally fabricated names.

```mermaid
sequenceDiagram
    participant Host as Host Page
    participant Provider as ProductDemoCastProvider
    participant Hook as useProductDemoCast
    participant Resolver as resolveProductDemoCast
    participant Screen as Product Demo Screen
    Host->>Provider: Supply cast and children
    Screen->>Hook: Request cast for screen key
    Hook->>Provider: Read context
    Provider-->>Hook: Cast or null
    alt Cast has enough companies
        Hook->>Resolver: Resolve screen seating
        Resolver-->>Hook: DemoCast operations
        Hook-->>Screen: Organization, people, and devices
    else Cast is absent or too small
        Hook-->>Screen: Throw missing-cast error
    end
```

## Shared Fixture Relationship

The Cast And Identity module consumes the following shared fixture concepts:

- `DEMO_CUSTOMER_SEATS` establishes the six customer positions.
- `DEMO_COMPANIES_PER_SCREEN` establishes the eight-company minimum.
- `DEMO_DEVICES` maps device keys to customer seats, operating systems, prefixes, and models.
- `DemoDeviceKey` constrains device lookup to known fixture keys.
- `PRODUCT_SCREEN_KEYS` determines screen ordering and seating offsets.

The shared fixture file also defines fleet rows, fixed demo time values, and operating-system search metadata. Those values are consumed by other Product Demo fixtures and are not transformed by Cast And Identity, except that device keys from `DEMO_DEVICES` are used to create resolved devices.

## Invariants and Failure Behavior

The module preserves several invariants that make demo screens coherent:

- A device's organization is always resolved from the device place's customer seat.
- A technician is selected from the technician seats, not from the customer seats it services.
- Host-provided companies remain the only source of names, domains, and optional media.
- The same organization and device key produce the same deterministic hostname.
- A null or undersized cast produces no partial cast function.
- A screen cannot render through `useProductDemoCast` without a valid provider and sufficient companies.
- Device IDs and screen-local person IDs are predictable but are not globally unique backend identifiers.

The provider itself does not throw for an absent cast. This supports loading states at the screen boundary. The throwing behavior is deferred to `useProductDemoCast`, where a screen has explicitly requested a resolved cast and continuing without one would create inconsistent output.

## Usage Pattern

A host should construct a stable cast and mount the provider around the relevant screens. The screen then asks for its own resolved cast rather than selecting companies directly.

```typescript
const cast = {
  companies: [
    {
      name: 'Example Company',
      domain: 'example.test',
      user: { name: 'Jordan Lee' },
      technician: { name: 'Morgan Chen' },
    },
  ],
};

<ProductDemoCastProvider cast={cast}>
  <ProductScreen screen="devices" />
</ProductDemoCastProvider>;
```

The example is illustrative only: a real screen needs at least `DEMO_COMPANIES_PER_SCREEN` companies before `useProductDemoCast` can resolve its cast.

## Maintenance Guidance

When changing this module:

1. Preserve the minimum-company check unless all consuming screens and fixtures change together.
2. Keep device key definitions synchronized with `DEMO_DEVICES`.
3. Treat hostname length as a compatibility constraint for Windows-style names.
4. Avoid replacing deterministic selection with render-time randomness; stable identities are required for coherent demo screens.
5. Keep host-facing types separate from resolved screen-facing types so fixture implementation details do not leak into page composition.
6. If adding a new screen key, verify its position in `PRODUCT_SCREEN_KEYS` and the resulting seating overlap.
7. Treat IDs as display-fixture identifiers only, not as identifiers suitable for API calls or persisted data.

## Summary

Cast And Identity is the identity boundary for Product Demo rendering. It accepts a host-controlled cast, assigns companies to screens, normalizes people and organizations, generates stable device identities, and exposes the result through a provider and hooks. Its deterministic seating and hostname rules ensure that related customers, users, technicians, and devices remain together across renders while still allowing the host to vary the demo between visits.
