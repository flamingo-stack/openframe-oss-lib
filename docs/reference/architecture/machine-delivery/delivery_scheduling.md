# Delivery Scheduling

The Delivery Scheduling module provides the Spring scheduling entry points for machine-delivery maintenance. It coordinates rollout advancement, normal retries, fast retries, and watchdog cleanup while keeping each recurring pass observable and safe to run across multiple application instances.

The module is intentionally thin: scheduling components delegate delivery work to services and do not implement retry, rollout, or acknowledgement-reaping policies themselves.

## Module Position

Delivery Scheduling is a child of the Machine Delivery module. Its runtime configuration is described in [Delivery Configuration](delivery_configuration.md), and the surrounding delivery feature is documented in [Machine Delivery](machine-delivery.md).

```mermaid
flowchart TD
    Config["Delivery Configuration"] --> Enabled{{"Sweep Enabled?"}}
    Enabled -->|"true"| Schedulers["Delivery Scheduling"]
    Enabled -->|"false or absent"| Disabled["Schedulers Not Created"]
    Schedulers --> Rollout["Delivery Rollout Scheduler"]
    Schedulers --> Sweep["Delivery Sweep Scheduler"]
    Rollout --> RolloutService["Delivery Rollout Service"]
    Sweep --> SweepService["Delivery Sweep Service"]
    Sweep --> Watchdog["Delivery Watchdog Service"]
    Schedulers --> Metrics["Delivery Metrics"]
```

## Responsibilities

The module has two scheduled components:

- **Delivery Rollout Scheduler** advances rollout work on the regular sweep interval.
- **Delivery Sweep Scheduler** runs normal retry and watchdog passes on the regular sweep interval, and runs fast retry work on a separate interval.

Both components are conditional on `openframe.delivery.sweep.enabled=true`. When the condition is not satisfied, Spring does not register either scheduler component, so none of these scheduled methods runs.

## Components

### Delivery Rollout Scheduler

`DeliveryRolloutScheduler` is a Spring component with constructor-injected dependencies:

- `DeliveryRolloutService`, called through `advance`.
- `DeliveryMetrics`, used to time the rollout pass.

Its `tick` method is scheduled with `openframe.delivery.sweep.interval`. The method uses the distributed ShedLock lock named `deliveryRollout`, with the maximum and minimum lock durations controlled by `openframe.delivery.sweep.lock-at-most-for` and `openframe.delivery.sweep.lock-at-least-for`.

The rollout pass is wrapped in one exception boundary. If rollout advancement fails, the component records an error with the message `Delivery rollout pass failed` and returns from that invocation without propagating the exception to the scheduler.

The rollout job has its own lock and failure boundary so a large rollout batch does not share the sweep lock or failure path used by retry and watchdog work.

### Delivery Sweep Scheduler

`DeliverySweepScheduler` is a Spring component with constructor-injected dependencies:

- `DeliverySweepService`, used for normal and fast pending-delivery retries.
- `DeliveryWatchdogService`, used to reap acknowledged deliveries.
- `DeliveryMetrics`, used to time each pass independently.

It exposes two scheduled methods:

- `tick` uses the regular interval and the `deliverySweep` lock. It runs the normal retry pass followed by the watchdog pass.
- `fastTick` uses the fast interval and the `deliveryFastSweep` lock. It runs the fast retry pass.

Each pass is routed through `runPass`. That helper times the pass and catches its exception independently. Consequently, a failure in normal retry is logged as `pass=retry`, but does not prevent the watchdog pass from being attempted during the same regular tick. The fast pass has its own invocation and failure boundary.

The fast lock does not specify a minimum lock duration. This allows the next fast tick to proceed as soon as the fixed-delay schedule and maximum lock permit it, rather than being suppressed by a minimum lock hold time.

## Scheduling And Locking

The scheduling and locking model separates work according to cadence and operational ownership.

| Pass | Component | Method | Schedule property | Lock | Lock duration properties |
| --- | --- | --- | --- | --- | --- |
| Rollout | `DeliveryRolloutScheduler` | `tick` | `openframe.delivery.sweep.interval` | `deliveryRollout` | `openframe.delivery.sweep.lock-at-most-for`, `openframe.delivery.sweep.lock-at-least-for` |
| Retry | `DeliverySweepScheduler` | `tick` | `openframe.delivery.sweep.interval` | `deliverySweep` | `openframe.delivery.sweep.lock-at-most-for`, `openframe.delivery.sweep.lock-at-least-for` |
| Watchdog | `DeliverySweepScheduler` | `tick` | `openframe.delivery.sweep.interval` | `deliverySweep` | `openframe.delivery.sweep.lock-at-most-for`, `openframe.delivery.sweep.lock-at-least-for` |
| Fast retry | `DeliverySweepScheduler` | `fastTick` | `openframe.delivery.sweep.fast-interval` | `deliveryFastSweep` | `openframe.delivery.sweep.fast-lock-at-most-for` |

All schedules use Spring's fixed-delay form. The next invocation is therefore delayed relative to completion of the previous invocation rather than aligned to a wall-clock cron expression.

```mermaid
flowchart LR
    Regular["Regular Fixed Delay"] --> RegularLock["deliverySweep Lock"]
    RegularLock --> Retry["Retry Pending"]
    Retry --> Watchdog["Reap Acknowledged"]
    Fast["Fast Fixed Delay"] --> FastLock["deliveryFastSweep Lock"]
    FastLock --> FastRetry["Retry Pending Fast"]
    RolloutSchedule["Regular Fixed Delay"] --> RolloutLock["deliveryRollout Lock"]
    RolloutLock --> Advance["Advance Rollout"]
```

## Regular Sweep Flow

The regular sweep invokes two passes in a deterministic order:

1. `DeliverySweepService.retryPending` attempts the normal pending-delivery retry work.
2. `DeliveryWatchdogService.reapAcked` performs acknowledgement cleanup or recovery work.

The scheduler does not inspect results from either service. Each method is passed as a `Runnable` to the metrics wrapper, and any thrown exception is logged by `runPass`.

```mermaid
sequenceDiagram
    participant Timer as Spring Scheduler
    participant Lock as ShedLock
    participant Scheduler as Delivery Sweep Scheduler
    participant Metrics as Delivery Metrics
    participant Sweep as Delivery Sweep Service
    participant Watchdog as Delivery Watchdog Service

    Timer->>Lock: Acquire deliverySweep
    Lock-->>Timer: Lock granted
    Timer->>Scheduler: tick()
    Scheduler->>Metrics: Time retry pass
    Metrics->>Sweep: retryPending()
    Sweep-->>Metrics: Return or throw
    Metrics-->>Scheduler: Pass completed or failed
    Scheduler->>Metrics: Time watchdog pass
    Metrics->>Watchdog: reapAcked()
    Watchdog-->>Metrics: Return or throw
    Metrics-->>Scheduler: Pass completed or failed
    Scheduler-->>Timer: Return
```

If the retry pass throws, `runPass` logs the failure and the scheduler continues to the watchdog pass. If the watchdog pass throws, that failure is also logged and contained.

## Fast Retry Flow

The fast sweep is independently scheduled by `fastTick`. It uses `openframe.delivery.sweep.fast-interval` and the `deliveryFastSweep` lock, then times and invokes `DeliverySweepService.retryPendingFast`.

```mermaid
flowchart TD
    FastTimer["Fast Schedule Fires"] --> FastLock["Acquire deliveryFastSweep"]
    FastLock --> FastPass["Time fast_retry Pass"]
    FastPass --> FastService["DeliverySweepService.retryPendingFast"]
    FastService --> FastSuccess{{"Pass Succeeds?"}}
    FastSuccess -->|"yes"| FastReturn["Return Normally"]
    FastSuccess -->|"no"| FastLog["Log Fast Pass Failure"]
    FastLog --> FastReturn
```

The absence of `lockAtLeastFor` on the fast lock is deliberate. It prevents a minimum lock hold from causing an otherwise eligible fast tick to be skipped.

## Rollout Flow

The rollout scheduler uses the regular interval but a separate lock and service path. On each eligible tick it times `DeliveryRolloutService.advance` under the `rollout` metrics label.

```mermaid
sequenceDiagram
    participant Timer as Spring Scheduler
    participant Lock as ShedLock
    participant Scheduler as Delivery Rollout Scheduler
    participant Metrics as Delivery Metrics
    participant Rollout as Delivery Rollout Service

    Timer->>Lock: Acquire deliveryRollout
    Lock-->>Timer: Lock granted
    Timer->>Scheduler: tick()
    Scheduler->>Metrics: Time rollout pass
    Metrics->>Rollout: advance()
    Rollout-->>Metrics: Return or throw
    Metrics-->>Scheduler: Pass completed or failed
    Scheduler-->>Timer: Return
```

A rollout failure is logged as `Delivery rollout pass failed` and is contained by the scheduler. Because rollout has a distinct ShedLock name, its lock ownership is independent of `deliverySweep` and `deliveryFastSweep`.

## Observability

The scheduler supplies stable pass labels to `DeliveryMetrics`:

- `rollout` for rollout advancement.
- `retry` for normal pending retries.
- `fast_retry` for fast pending retries.
- `watchdog` for acknowledgement watchdog work.

Timing is applied around the delegated service invocation. This keeps measurement at the scheduling boundary and gives operators a separate duration series for each kind of maintenance work.

Failures are logged rather than rethrown:

- Rollout failures use `Delivery rollout pass failed`.
- Sweep failures use `Delivery sweep pass failed` and include the pass name.

The source code does not define the metric backend, retry policy, watchdog criteria, or rollout state transitions. Those behaviors belong to the injected services and the delivery contracts and persistence components.

## Configuration Dependencies

The schedulers consume the following properties:

- `openframe.delivery.sweep.enabled` — enables component creation when set to `true`.
- `openframe.delivery.sweep.interval` — fixed delay for regular retry, watchdog, and rollout scheduling.
- `openframe.delivery.sweep.fast-interval` — fixed delay for fast retry scheduling.
- `openframe.delivery.sweep.lock-at-most-for` — maximum lock duration for regular sweep and rollout locks.
- `openframe.delivery.sweep.lock-at-least-for` — minimum lock duration for regular sweep and rollout locks.
- `openframe.delivery.sweep.fast-lock-at-most-for` — maximum lock duration for the fast sweep lock.

For property ownership and auto-configuration, see [Delivery Configuration](delivery_configuration.md). The scheduling classes only consume these values through Spring annotation placeholders.

## Operational Behavior

### Multiple Application Instances

ShedLock annotations ensure that a named scheduled pass is guarded by a distributed lock. The three lock names isolate the regular sweep, fast retry, and rollout workloads. A deployment must provide the ShedLock infrastructure expected by the application for these annotations to coordinate instances.

### Pass Isolation

Normal retry and watchdog work share one regular tick and one lock, but each pass has its own metrics timing and exception handling. Rollout and fast retry have separate locks and scheduled methods, preventing their work from being coupled to the regular sweep's lock or failure boundary.

### Disabled Scheduling

When `openframe.delivery.sweep.enabled` is not `true`, both scheduler beans are excluded by `@ConditionalOnProperty`. This module therefore does not provide a fallback invocation path when scheduling is disabled.

## Source Components

- [DeliveryRolloutScheduler.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-machine-delivery/src/main/java/com/openframe/delivery/rollout/DeliveryRolloutScheduler.java)
- [DeliverySweepScheduler.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-machine-delivery/src/main/java/com/openframe/delivery/sweep/DeliverySweepScheduler.java)

## Design Summary

Delivery Scheduling is an orchestration boundary rather than a delivery engine. It provides independent clocks and distributed locks for rollout, regular maintenance, and fast retries; records timing per pass; and contains failures so one maintenance operation does not terminate the scheduler or suppress unrelated work in the same regular tick.
