# Delivery Scheduling

The Delivery Scheduling sub-module provides independent scheduled entry points for rollout advancement, normal retry, fast retry, and watchdog work.

## Scheduled Passes

```mermaid
flowchart LR
    Regular["Regular Sweep"] --> Retry["Retry Pending"]
    Regular --> Watchdog["Reap Acknowledged"]
    Fast["Fast Sweep"] --> FastRetry["Retry Pending Fast"]
    Rollout["Rollout Pass"] --> Advance["Advance Rollout"]
```

`DeliverySweepScheduler` runs only when `openframe.delivery.sweep.enabled=true`. Its regular tick uses the `deliverySweep` ShedLock lock, runs retry, then watchdog work, and measures each pass independently. Its fast tick uses `deliveryFastSweep` and invokes `retryPendingFast`.

`DeliveryRolloutScheduler` uses a separate `deliveryRollout` lock and invokes `DeliveryRolloutService.advance`. This prevents large rollout batches from sharing the retry and watchdog failure path.

## Failure Isolation

Each pass is wrapped in a metrics call and catches exceptions at the scheduler boundary. Failures are logged and do not escape into Spring scheduling. The stable pass labels are `retry`, `fast_retry`, `watchdog`, and `rollout`.

See the expanded [Delivery Scheduling reference](../../delivery_scheduling.md) and the [Machine Delivery](../../machine-delivery.md) overview.
