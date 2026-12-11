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
import java.util.function.Supplier;

/**
 * The Pinot broker's Google ID token, kept fresh off the query path.
 * One refresher thread makes every fetch and is the only writer of the token: at startup, on its timer ahead of
 * expiry, and when a query asks for a refresh. Queries only read. A query that finds no usable token asks the
 * refresher for one and fails at once; it never waits for the metadata server. A token in its last minute,
 * or past expiry, is never sent.
 */
@Slf4j
final class PinotBrokerToken implements AutoCloseable {

    /** Refreshing starts when the token has this much life left. */
    static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);
    /** Wait between timer attempts after a failed refresh, or one that returned a token already inside the margin. */
    static final Duration RETRY_DELAY = Duration.ofSeconds(15);
    /** Deadline of one fetch, retries of the metadata client included; tighter than that client's own timeouts. */
    static final Duration FETCH_TIMEOUT = Duration.ofSeconds(10);
    /** A token is not sent once it has less than this left: the broker's clock may be ahead, and the request takes time. */
    static final Duration EXPIRY_MARGIN = Duration.ofSeconds(60);
    /** Least time from the end of one attempt to the start of one asked for by a query. */
    static final Duration ON_DEMAND_INTERVAL = Duration.ofSeconds(5);

    private static final Duration SHORTEST_STARTUP_ATTEMPT = Duration.ofMillis(100);
    private static final Duration NO_EXPIRY_REFRESH = Duration.ofHours(1);
    private static final Duration FIRST_STARTUP_BACKOFF = Duration.ofMillis(200);
    private static final Duration MAX_STARTUP_BACKOFF = Duration.ofSeconds(2);

    // New credentials for every attempt: an attempt stuck where an interrupt cannot reach it must not be joined by the next.
    private final Supplier<OAuth2Credentials> credentialsFactory;
    private final Clock clock;
    // The refresher. Single thread, so attempts never overlap and the token has one writer.
    private final ScheduledExecutorService refresher = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("pinot-broker-token-refresh").factory());
    // Virtual threads: interrupting one blocked on a socket closes the socket, so a fetch past its deadline really ends.
    private final ExecutorService fetches = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("pinot-broker-token-fetch-", 0).factory());
    private final AtomicBoolean refreshRequested = new AtomicBoolean();

    private volatile Token token;
    private volatile String lastFailure;
    // Touched by the refresher thread only.
    private Instant lastAttemptEnd;

    private record Token(String authorization, Instant expiresAt) {
    }

    PinotBrokerToken(Supplier<OAuth2Credentials> credentialsFactory) {
        this(credentialsFactory, Clock.systemUTC());
    }

    PinotBrokerToken(Supplier<OAuth2Credentials> credentialsFactory, Clock clock) {
        this.credentialsFactory = credentialsFactory;
        this.clock = clock;
    }

    /**
     * Gets the first usable token, retrying with a short backoff until the budget is spent, then keeps it fresh.
     * The metadata server is often not reachable in the first seconds of a new pod, so one failure must not stop startup.
     */
    void start(Duration budget) {
        Instant deadline = Instant.now().plus(budget);
        Duration backoff = FIRST_STARTUP_BACKOFF;
        Exception failure = null;
        while (true) {
            if (failure != null) {
                sleep(backoff);
                backoff = shorter(backoff.multipliedBy(2), MAX_STARTUP_BACKOFF);
            }
            Duration remaining = Duration.between(Instant.now(), deadline);
            // Too little time left for a real attempt: report the failure already seen, not a timeout of our own making.
            if (failure != null && remaining.compareTo(SHORTEST_STARTUP_ATTEMPT) < 0) {
                throw startupFailure(budget, failure);
            }
            failure = onRefresher(shorter(FETCH_TIMEOUT, remaining));
            if (failure == null) {
                break;
            }
            if (failure instanceof InterruptedException || !Instant.now().plus(backoff).isBefore(deadline)) {
                throw startupFailure(budget, failure);
            }
        }
        scheduleNextRefresh();
    }

    /**
     * The Authorization header value for one request. Never waits: with no usable token it asks the refresher
     * for one and throws, so the request is not sent.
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
        String failure = lastFailure;
        throw new IllegalStateException("The Pinot broker ID token expires at " + current.expiresAt() + " and "
                + (failure == null ? "no newer one has been issued" : "could not be refreshed: " + failure));
    }

    /** One refresh attempt on the refresher, waited for. Returns null when a usable token is held afterwards. */
    Exception refreshNow() {
        return onRefresher(FETCH_TIMEOUT);
    }

    /** How long to wait before the next timer attempt. */
    Duration nextRefreshDelay() {
        Token current = token;
        if (current == null || lastFailure != null) {
            return RETRY_DELAY;
        }
        if (current.expiresAt().equals(Instant.MAX)) {
            return NO_EXPIRY_REFRESH;
        }
        Duration untilMargin = Duration.between(clock.instant(), current.expiresAt()).minus(REFRESH_MARGIN);
        return untilMargin.compareTo(RETRY_DELAY) > 0 ? untilMargin : RETRY_DELAY;
    }

    @Override
    public void close() {
        refresher.shutdownNow();
        fetches.shutdownNow();
    }

    private boolean usable(Token candidate) {
        return candidate != null && clock.instant().plus(EXPIRY_MARGIN).isBefore(candidate.expiresAt());
    }

    // Many queries may ask while one request is pending; they share it.
    private void requestRefresh() {
        if (!refreshRequested.compareAndSet(false, true)) {
            return;
        }
        try {
            refresher.execute(() -> {
                try {
                    boolean tooSoon = lastAttemptEnd != null
                            && clock.instant().isBefore(lastAttemptEnd.plus(ON_DEMAND_INTERVAL));
                    if (!usable(token) && !tooSoon) {
                        attempt(FETCH_TIMEOUT);
                    }
                } finally {
                    refreshRequested.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            // closed
            refreshRequested.set(false);
        }
    }

    private void scheduleNextRefresh() {
        try {
            refresher.schedule(() -> {
                // The loop must outlive any one run: without the next schedule the token would expire for good.
                try {
                    attempt(FETCH_TIMEOUT);
                } catch (Throwable t) {
                    lastFailure = t.toString();
                    log.error("Pinot broker ID token refresh run failed: {}", lastFailure);
                } finally {
                    scheduleNextRefresh();
                }
            }, safeNextRefreshDelay().toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            // closed
        }
    }

    private Duration safeNextRefreshDelay() {
        try {
            return nextRefreshDelay();
        } catch (RuntimeException e) {
            return RETRY_DELAY;
        }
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

    /** One fetch and, when it brings a later expiry, the token write. Refresher thread only. Returns the failure, or null. */
    private Exception attempt(Duration fetchTimeout) {
        try {
            Token fetched = fetch(fetchTimeout);
            Token current = token;
            // The metadata server may hand back its cached token: never trade the one held for one that expires sooner.
            if (current == null || fetched.expiresAt().isAfter(current.expiresAt())) {
                token = fetched;
            }
            lastFailure = null;
            return usable(token) ? null : new IOException("The metadata server returned a token that expires at "
                    + fetched.expiresAt() + ", too soon to use");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return e;
        } catch (Exception e) {
            lastFailure = e.toString();
            log.warn("Pinot broker ID token refresh failed: {}", lastFailure);
            return e;
        } finally {
            lastAttemptEnd = clock.instant();
        }
    }

    private Token fetch(Duration timeout) throws Exception {
        Future<Token> fetch = fetches.submit(() -> {
            OAuth2Credentials credentials = credentialsFactory.get();
            try {
                credentials.refresh();
            } catch (RuntimeException e) {
                // The metadata client parses whatever body it gets; an error answer surfaces as a bare parse failure.
                throw new IOException("The metadata server did not answer with an ID token; check the Workload Identity"
                        + " binding of the pod's service account (" + e + ")", e);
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
            throw new IOException("No answer from the metadata server within " + timeout.toMillis() + " ms");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof Exception cause ? cause : e;
        } finally {
            // No effect on a finished fetch; ends one that is still waiting.
            fetch.cancel(true);
        }
    }

    private IllegalStateException startupFailure(Duration budget, Exception cause) {
        close();
        return new IllegalStateException("pinot.broker.auth.audience is set, but no Google ID token could be"
                + " obtained for the Pinot broker within " + budget.toMillis() + " ms", cause);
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
