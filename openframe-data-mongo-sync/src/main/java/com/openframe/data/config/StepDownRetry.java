package com.openframe.data.config;

import com.mongodb.MongoException;
import com.mongodb.MongoNotPrimaryException;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Retries an idempotent Mongo call while the replica set primary steps down (a node roll drains it,
 * preStop runs rs.stepDown): until the driver finds the new primary, writes fail with "not primary".
 * Any other error is thrown at once, so an index conflict still fails the start.
 */
@Slf4j
final class StepDownRetry {

    static final StepDownRetry DEFAULT = new StepDownRetry(Duration.ofSeconds(60), Thread::sleep, System::nanoTime);

    // PrimarySteppedDown, InterruptedDueToReplStateChange, ShutdownInProgress, InterruptedAtShutdown;
    // NotWritablePrimary (10107) and NotPrimaryNoSecondaryOk (13435) arrive as MongoNotPrimaryException.
    private static final Set<Integer> STEP_DOWN_CODES = Set.of(189, 11602, 91, 11600);

    private static final long FIRST_PAUSE_MILLIS = 500;
    private static final long MAX_PAUSE_MILLIS = 5_000;

    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final Duration deadline;
    private final Sleeper sleeper;
    private final LongSupplier nanoClock;

    StepDownRetry(Duration deadline, Sleeper sleeper, LongSupplier nanoClock) {
        this.deadline = deadline;
        this.sleeper = sleeper;
        this.nanoClock = nanoClock;
    }

    void run(String what, Runnable action) {
        call(what, () -> {
            action.run();
            return null;
        });
    }

    <T> T call(String what, Supplier<T> action) {
        long giveUpAt = nanoClock.getAsLong() + deadline.toNanos();
        long pause = FIRST_PAUSE_MILLIS;
        while (true) {
            try {
                return action.get();
            } catch (RuntimeException e) {
                if (!isStepDown(e) || nanoClock.getAsLong() - giveUpAt >= 0) {
                    throw e;
                }
                log.warn("{}: replica set primary is stepping down, retrying in {} ms: {}", what, pause, e.getMessage());
                pause(pause);
                pause = Math.min(pause * 2, MAX_PAUSE_MILLIS);
            }
        }
    }

    static boolean isStepDown(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof MongoNotPrimaryException) {
                return true;
            }
            if (cause instanceof MongoException mongoError && STEP_DOWN_CODES.contains(mongoError.getCode())) {
                return true;
            }
        }
        return false;
    }

    private void pause(long millis) {
        try {
            sleeper.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a new Mongo primary", e);
        }
    }
}
