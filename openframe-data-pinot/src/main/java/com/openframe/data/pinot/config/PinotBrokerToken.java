package com.openframe.data.pinot.config;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.OAuth2Credentials;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The Pinot broker's Google ID token, kept fresh off the query path.
 * One refresher thread makes every fetch and is the only writer of the token: at startup, on its timer ahead of
 * expiry, and when a query asks for a refresh. Queries only read. A query that finds no usable token asks the
 * refresher for one and fails at once; it never waits for the metadata server. An expired token is never sent.
 */
@Slf4j
final class PinotBrokerToken implements AutoCloseable {

    /** Refreshing starts when the token has this much life left. */
    static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);
    /** Wait between timer attempts after a failed refresh, or one that returned a token already inside the margin. */
    static final Duration RETRY_DELAY = Duration.ofSeconds(15);
    /** Deadline of one fetch, retries of the metadata client included; tighter than that client's own timeouts. */
    static final Duration FETCH_TIMEOUT = Duration.ofSeconds(10);
    /** Wait between timer attempts in a token's last minute and just after its expiry, so one reissued late is picked up at once. */
    static final Duration FINAL_RETRY_DELAY = Duration.ofSeconds(2);
    /** Longest wait between timer attempts, whatever expiry a token claims; also the pace for a token without one. */
    static final Duration LONGEST_REFRESH_DELAY = Duration.ofHours(1);
    private static final Duration SHORTEST_TIMER_WAIT = Duration.ofMillis(1);
    /** Longest single wait of the timer before it looks at the wall clock again. */
    static final Duration TIMER_RECHECK = Duration.ofMinutes(1);
    /** Least time from the end of one attempt to the start of one asked for by a query. */
    static final Duration ON_DEMAND_INTERVAL = Duration.ofSeconds(5);

    private static final Duration CLOSE_WAIT = Duration.ofSeconds(5);
    private static final Duration FINAL_STRETCH = Duration.ofMinutes(1);
    private static final Duration POST_EXPIRY_STRETCH = Duration.ofSeconds(10);
    private static final Duration SHORTEST_STARTUP_ATTEMPT = Duration.ofMillis(100);
    private static final Duration FIRST_STARTUP_BACKOFF = Duration.ofMillis(200);
    private static final Duration MAX_STARTUP_BACKOFF = Duration.ofSeconds(2);

    // New credentials for every attempt: an attempt stuck where an interrupt cannot reach it must not be joined by the next.
    private final Supplier<OAuth2Credentials> credentialsFactory;
    private final Clock clock;
    private final LongSupplier nanoTime;
    // The refresher. Single thread, so attempts never overlap and the token has one writer.
    private final ScheduledExecutorService refresher = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("pinot-broker-token-refresh").factory());
    // Virtual threads: interrupting one blocked on a socket closes the socket, so a fetch past its deadline really ends.
    private final ExecutorService fetches = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("pinot-broker-token-fetch-", 0).factory());
    private final AtomicBoolean refreshRequested = new AtomicBoolean();

    private volatile Token token;
    private volatile String lastFailure;
    // Written by the refresher thread only.
    private volatile boolean attempted;
    private volatile long lastAttemptEndNanos;
    private Instant servedOnRequestFor;

    private record Token(String authorization, Instant expiresAt) {
    }

    /** A fetch that ran into the deadline set here, as opposed to a failure the metadata client reported. */
    private static final class FetchTimeoutException extends IOException {

        FetchTimeoutException(String message) {
            super(message);
        }
    }

    PinotBrokerToken(Supplier<OAuth2Credentials> credentialsFactory) {
        this(credentialsFactory, Clock.systemUTC(), System::nanoTime);
    }

    /**
     * @param clock    wall clock, compared with token expiry
     * @param nanoTime monotonic time, for intervals between attempts: a wall-clock step must not stretch or cut them
     */
    PinotBrokerToken(Supplier<OAuth2Credentials> credentialsFactory, Clock clock, LongSupplier nanoTime) {
        this.credentialsFactory = credentialsFactory;
        this.clock = clock;
        this.nanoTime = nanoTime;
    }

    /**
     * Gets the first usable token, retrying with a short backoff until the budget is spent, then keeps it fresh.
     * The metadata server is often not reachable in the first seconds of a new pod, so one failure must not stop startup.
     */
    void start(Duration budget) {
        // Monotonic time: a wall-clock step during pod start must not cut the budget short.
        long deadline = System.nanoTime() + budget.toNanos();
        Duration backoff = FIRST_STARTUP_BACKOFF;
        Exception cause = null;
        while (true) {
            if (cause != null) {
                sleep(backoff);
                backoff = shorter(backoff.multipliedBy(2), MAX_STARTUP_BACKOFF);
                // Interrupted while waiting: stop here, and keep what the metadata server said as the cause.
                if (Thread.currentThread().isInterrupted()) {
                    cause.addSuppressed(new InterruptedException("Interrupted between attempts"));
                    throw startupFailure(budget, cause);
                }
            }
            Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
            // Too little time left for a real attempt: report the failure already seen, not a timeout of our own making.
            if (cause != null && remaining.compareTo(SHORTEST_STARTUP_ATTEMPT) < 0) {
                throw startupFailure(budget, cause);
            }
            Exception failure = onRefresher(shorter(FETCH_TIMEOUT, remaining));
            if (failure == null) {
                break;
            }
            // An attempt cut short, by an interrupt or by what was left of the budget, says less than an answer
            // the metadata server gave earlier.
            boolean cutShort = failure instanceof InterruptedException || failure instanceof FetchTimeoutException;
            boolean earlierAnswer = cause != null
                    && !(cause instanceof InterruptedException) && !(cause instanceof FetchTimeoutException);
            if (cutShort && earlierAnswer) {
                cause.addSuppressed(failure);
            } else {
                cause = failure;
            }
            boolean timeForAnother = Duration.ofNanos(deadline - System.nanoTime()).compareTo(backoff) > 0;
            if (failure instanceof InterruptedException || !timeForAnother) {
                throw startupFailure(budget, cause);
            }
        }
        scheduleNextRefresh();
    }

    /**
     * The Authorization header value for one request. Never waits: with no usable token it asks the refresher
     * for one and throws, so the request is not sent. The message says nothing of why the refresh failed: it travels
     * with the query error to callers, and the refresher logs the reason.
     */
    String authorization() {
        Token current = token;
        if (usable(current)) {
            return current.authorization();
        }
        requestRefresh();
        if (current == null) {
            throw new IllegalStateException("The Pinot broker ID token has not been fetched yet");
        }
        throw new IllegalStateException("The Pinot broker ID token expired at " + current.expiresAt()
                + " and no valid one is available");
    }

    /** One refresh attempt on the refresher, waited for. Returns null when a usable token is held afterwards. */
    Exception refreshNow() {
        return onRefresher(FETCH_TIMEOUT);
    }

    /** How long to wait before the next timer attempt; never more than {@link #LONGEST_REFRESH_DELAY}. */
    Duration nextRefreshDelay() {
        Token current = token;
        if (current == null) {
            return RETRY_DELAY;
        }
        Instant now = clock.instant();
        if (!usable(current)) {
            // Just past expiry the metadata server is about to issue the next token: keep looking closely for a
            // moment. After that the plain retry pace, so an outage does not turn into a fetch storm.
            boolean justExpired = now.isBefore(current.expiresAt().plus(POST_EXPIRY_STRETCH));
            return justExpired ? FINAL_RETRY_DELAY : RETRY_DELAY;
        }
        if (current.expiresAt().equals(Instant.MAX)) {
            return lastFailure != null ? RETRY_DELAY : LONGEST_REFRESH_DELAY;
        }
        // While the token is valid no wait runs past its expiry: an attempt always lands at that moment.
        Duration remaining = Duration.between(now, current.expiresAt());
        if (lastFailure != null) {
            return shorter(RETRY_DELAY, remaining);
        }
        if (remaining.compareTo(FINAL_STRETCH) < 0) {
            return shorter(FINAL_RETRY_DELAY, remaining);
        }
        Duration untilMargin = remaining.minus(REFRESH_MARGIN);
        if (untilMargin.compareTo(RETRY_DELAY) < 0) {
            return RETRY_DELAY;
        }
        return shorter(untilMargin, LONGEST_REFRESH_DELAY);
    }

    @Override
    public void close() {
        refresher.shutdownNow();
        fetches.shutdownNow();
        // Waited for, so that neither the refresher nor a fetch outlives its owner; both end as soon as the fetch is
        // interrupted. Waited for even when this thread is itself interrupted, as it is after an interrupted startup:
        // the flag is put back afterwards.
        boolean interrupted = Thread.interrupted();
        long deadline = System.nanoTime() + CLOSE_WAIT.toNanos();
        try {
            refresher.awaitTermination(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            fetches.awaitTermination(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            interrupted = true;
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // Sent up to its expiry: the metadata server may hand back its cached token until then, so holding one back
    // earlier would leave nothing to send. The broker allows for clock skew when it checks the expiry.
    private boolean usable(Token candidate) {
        return candidate != null && clock.instant().isBefore(candidate.expiresAt());
    }

    // Many queries may ask while one request is pending; they share it.
    private void requestRefresh() {
        if (!refreshRequested.compareAndSet(false, true)) {
            return;
        }
        try {
            refresher.execute(() -> {
                try {
                    refreshOnRequest();
                } finally {
                    refreshRequested.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            // closed
            refreshRequested.set(false);
        }
    }

    // Refresher thread only. The first request after a token expires is served at once, even right after a timer
    // attempt: that attempt ran before the expiry and may have been handed the old token. Later ones keep the interval.
    private void refreshOnRequest() {
        Token current = token;
        if (usable(current)) {
            return;
        }
        boolean firstSinceExpiry = current != null && !current.expiresAt().equals(servedOnRequestFor);
        boolean intervalPassed = !attempted || nanoTime.getAsLong() - lastAttemptEndNanos >= ON_DEMAND_INTERVAL.toNanos();
        if (firstSinceExpiry || intervalPassed) {
            if (current != null) {
                servedOnRequestFor = current.expiresAt();
            }
            attempt(FETCH_TIMEOUT);
        }
    }

    private void scheduleNextRefresh() {
        Duration delay;
        try {
            delay = nextRefreshDelay();
        } catch (RuntimeException e) {
            // Whatever went wrong computing it, the loop goes on.
            delay = RETRY_DELAY;
        }
        boolean attemptWhenItEnds = attemptsWhenTimerEnds(delay);
        Duration wait = timerWait(delay);
        try {
            refresher.schedule(() -> {
                // The loop must outlive any one run: without the next schedule the token would expire for good.
                try {
                    if (attemptWhenItEnds || refreshDue()) {
                        attempt(FETCH_TIMEOUT);
                    }
                } catch (Throwable t) {
                    lastFailure = t.toString();
                    log.error("Pinot broker ID token refresh run failed: {}", lastFailure);
                } finally {
                    scheduleNextRefresh();
                }
            }, wait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (RejectedExecutionException e) {
            // closed
        }
    }

    /**
     * Whether the token held is missing, expired, or inside the refresh margin by the wall clock, or the last attempt
     * is {@link #LONGEST_REFRESH_DELAY} old: the pace for a token without an expiry or with one far off.
     */
    boolean refreshDue() {
        Token current = token;
        if (!usable(current)) {
            return true;
        }
        if (attempted && nanoTime.getAsLong() - lastAttemptEndNanos >= LONGEST_REFRESH_DELAY.toNanos()) {
            return true;
        }
        return !current.expiresAt().equals(Instant.MAX)
                && Duration.between(clock.instant(), current.expiresAt()).compareTo(REFRESH_MARGIN) <= 0;
    }

    /** Whether the refresher has stopped. */
    boolean isClosed() {
        return refresher.isTerminated();
    }

    /** Runs one attempt on the refresher thread and waits for it. Returns its failure, or null. */
    private Exception onRefresher(Duration fetchTimeout) {
        try {
            return refresher.submit(() -> attempt(fetchTimeout)).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return e;
        } catch (ExecutionException e) {
            return e.getCause() instanceof Exception cause ? cause : e;
        } catch (RejectedExecutionException e) {
            return e;
        }
    }

    /** One fetch and, when it brings a valid token that outlasts the one held, the token write. Refresher thread only. Returns the failure, or null. */
    private Exception attempt(Duration fetchTimeout) {
        try {
            Token fetched = fetch(fetchTimeout);
            Token current = token;
            if (!usable(fetched)) {
                // A failed refresh even while the token held still works: said now, not when that one runs out.
                lastFailure = "The metadata server returned a token that has already expired, at " + fetched.expiresAt();
                log.warn("Pinot broker ID token refresh brought no usable token: {}", lastFailure);
                return usable(current) ? null : new IOException(lastFailure);
            }
            // The metadata server may hand back its cached token: never trade the one held for one that expires sooner.
            // One held without an expiry gives nothing to compare, so the newest valid one wins.
            if (current == null || current.expiresAt().equals(Instant.MAX)
                    || fetched.expiresAt().isAfter(current.expiresAt())) {
                token = fetched;
            }
            lastFailure = null;
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return e;
        } catch (Exception e) {
            // An attempt caught by close() fails for that reason alone: not a refresh failure, and not worth a warning.
            if (!refresher.isShutdown()) {
                lastFailure = e.toString();
                log.warn("Pinot broker ID token refresh failed: {}", lastFailure);
            }
            return e;
        } finally {
            attempted = true;
            lastAttemptEndNanos = nanoTime.getAsLong();
        }
    }

    private Token fetch(Duration timeout) throws Exception {
        Future<Token> fetch = fetches.submit(() -> {
            OAuth2Credentials credentials = credentialsFactory.get();
            try {
                credentials.refresh();
            } catch (RuntimeException e) {
                // The metadata client parses whatever body it gets, so an error answer can surface as a bare parse failure.
                throw new IOException("The ID token fetch failed with " + e + "; one possible cause is a missing"
                        + " Workload Identity binding of the pod's service account", e);
            }
            AccessToken fetched = credentials.getAccessToken();
            if (fetched == null || fetched.getTokenValue() == null) {
                throw new IOException("The credentials returned no token");
            }
            Date expiration = fetched.getExpirationTime();
            return new Token("Bearer " + fetched.getTokenValue(), expiration == null ? Instant.MAX : expiration.toInstant());
        });
        try {
            return fetch.get(Math.max(timeout.toMillis(), 1), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new FetchTimeoutException("No answer from the metadata server within " + timeout.toMillis() + " ms");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof Exception cause ? cause : e;
        } finally {
            // No effect on a finished fetch; ends one that is still waiting.
            fetch.cancel(true);
        }
    }

    // The executor waits on monotonic time while expiry is wall-clock time: after a clock step or a suspended
    // node a long wait would end late. So no wait is longer than TIMER_RECHECK, and each one ends in a new look.
    static boolean attemptsWhenTimerEnds(Duration delay) {
        return delay.compareTo(TIMER_RECHECK) <= 0;
    }

    // Never shorter than SHORTEST_TIMER_WAIT: a token with a fraction of a millisecond left must not make the
    // loop spin until the clock passes its expiry.
    static Duration timerWait(Duration delay) {
        Duration wait = shorter(delay, TIMER_RECHECK);
        return wait.compareTo(SHORTEST_TIMER_WAIT) < 0 ? SHORTEST_TIMER_WAIT : wait;
    }

    private IllegalStateException startupFailure(Duration budget, Exception cause) {
        close();
        return new IllegalStateException("pinot.broker.auth.audience is set, but no Google ID token could be"
                + " obtained for the Pinot broker within " + budget.toMillis() + " ms; to run without a metadata server,"
                + " leave pinot.broker.auth.audience blank", cause);
    }

    private static Duration shorter(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
