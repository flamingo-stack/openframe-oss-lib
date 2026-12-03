# Delivery Configuration

The Delivery Configuration sub-module binds and validates `openframe.delivery` settings and assembles the transport boundary for Machine Delivery.

## Responsibilities

- Bind sweep cadence, default policy, per-type overrides, enablement, and dispatch topic.
- Resolve sparse type overrides over a validated default policy, including nested backoff values.
- Select a `DualWriteKafkaProducer` when available, otherwise the tenant Kafka producer.
- Create a `KafkaDeliverySink` only when Kafka and the dispatch topic are enabled and no application-provided sink exists.

## Configuration Flow

```mermaid
flowchart LR
    Properties["Delivery Properties"] --> Policy["Resolved Policy"]
    Application["Spring Boot Application"] --> Auto["Delivery Auto-Configuration"]
    Auto --> Sink["Kafka Delivery Sink"]
    Policy --> Runtime["Delivery Runtime"]
    Sink --> Kafka["Tenant Kafka"]
```

`DeliveryProperties` requires positive sweep and policy values. A delivery type must be present in `enabled` to run; an entry in `types` alone does not activate it. `fastTypes()` selects enabled types whose effective policy has `fastSweep` enabled.

## Policy Model

A policy controls acknowledgement thresholds, attempt limits, offline behavior, reconnect windows, result timeout, TTL, fast-sweep selection, rerun limits, rerun delay, and minimum agent version. Backoff uses a multiplier, maximum interval, and jitter. `PolicyOverride` merges only non-null values over defaults.

## Kafka Hand-Off

`DeliveryAutoConfiguration` scans `com.openframe.delivery` and is ordered after tenant Kafka auto-configuration. The Kafka sink is conditional on the producer class, `openframe.delivery.dispatch-topic`, and `spring.oss-tenant.kafka.enabled`. `@ConditionalOnMissingBean(DeliverySink.class)` preserves local sink implementations.

See the expanded [Delivery Configuration reference](../../delivery_configuration.md) and the [Machine Delivery](../../machine-delivery.md) overview.
