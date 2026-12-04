# Delivery Contracts

The Delivery Contracts sub-module defines delivery intent and deterministic tracking identifiers.

## Delivery Seed

`DeliverySeed` requires a `DeliveryType`, target ID, and machine ID. Its default audience is `DeliveryAudience.MACHINE`. Broader rollout-oriented seeds can override the audience and apply the machine-identifier rule required by the consuming workflow.

## Delivery Identifiers

`DeliveryId` is a static utility with colon-separated formats:

| Method | Format | Scope |
| --- | --- | --- |
| `of` | `type:targetId:machineId` | One target on one machine |
| `rollout` | `tenantId:type:targetId` | A tenant-scoped rollout |
| `payload` | `tenantId:type:hash` | Content within a tenant and type |

```mermaid
flowchart TD
    Seed["Delivery Seed"] --> Intent["Delivery Intent"]
    Intent --> MachineKey["Machine Delivery Key"]
    Intent --> RolloutKey["Rollout Key"]
    Intent --> PayloadKey["Payload Key"]
```

The utility does not escape delimiters or validate arguments. Delivery type enum names and key formats are persistence-facing contracts.

See the expanded [Delivery Contracts reference](../../delivery_contracts.md) and the [Machine Delivery](../../machine-delivery.md) overview.
