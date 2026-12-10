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

/**
 * The Pinot broker's Google ID token, kept fresh off the query path.
 * A background thread replaces the token ahead of expiry, so queries normally read the cached one and do not wait
 * for the metadata server. Every fetch has a deadline. A token in its last minute, or past expiry, is never sent.
 */
@Slf4j
final class PinotBrokerToken implements AutoCloseable {

    /** Refreshing starts when the token has this much life left. */
    static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);
    /** Wait between attempts after a failed refresh, or one that returned a token already inside the margin. */
    static final Duration RETRY_DELAY = Duration.ofSeconds(15);
    /** Deadline of one fetch; the metadata client has none of its own. */
    static final Duration FETCH_TIMEOUT = Duration.ofSeconds(10);

    /** A token is not sent once it has less than this left. */
    static final Duration EXPIRY_MARGIN = Duration.ofSeconds(60);
    /** Least time from the end of one refresh attempt made from the query path to the start of the next. */
    static final Duration ON_DEMAND_INTERVAL = Duration.ofSeconds(5);

    private static final Duration SHORTEST_STARTUP_ATTEMPT = Duration.ofMillis(100);
    private static final Duration NO_EXPIRY_REFRESH = Duration.ofHours(1);
    private static final Duration FIRST_STARTUP_BACKOFF = Duration.ofMillis(200);
    private static final Duration MAX_STARTUP_BACKOFF = Duration.ofSeconds(2);

    private final OAuth2Credentials credentials;
    private final Clock clock;
    // Virtual threads: interrupting one blocked on a socket closes the socket, so a fetch past its deadline really ends.
    private final ExecutorService fetches = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("pinot-broker-token-fetch-", 0).factory());
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("pinot-broker-token-refresh").factory());

    private volatile Token token;
    private volatile String lastFailure;
    // Guarded by this.
    private boolean onDemandAttempted;
    private long lastOnDemandAttemptNanos;

    private record Token(String authorization, Instant expiresAt) {
    }

    PinotBrokerToken(OAuth2Credentials credentials) {
        this(credentials, Clock.systemUTC());
    }

    PinotBrokerToken(OAuth2Credentials credentials, Clock clock) {
        this.credentials = credentials;
        this.clock = clock;
    }

    /**
     * Fetches the first token, retrying with a short backoff until the budget is spent, then keeps it fresh.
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
            try {
                Token fetched = fetch(shorter(FETCH_TIMEOUT, remaining));
                if (usable(fetched)) {
                    token = fetched;
                    break;
                }
                // A cached token about to expire: starting with it would only move the failure to the first queries.
                failure = new IOException("The metadata server returned a token that expires at "
                        + fetched.expiresAt() + ", too soon to use");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw startupFailure(budget, e);
            } catch (Exception e) {
                failure = e;
            }
            if (!Instant.now().plus(backoff).isBefore(deadline)) {
                throw startupFailure(budget, failure);
            }
        }
        scheduleNextRefresh();
    }

    /**
     * The Authorization header value for one request. Throws rather than hand out a missing token or one about to expire.
     * Normally the background refresh keeps the token usable and this only reads it. If it is not usable (the timer ran
     * late, or refreshes have been failing), one caller tries a refresh here and the others wait for its outcome; the
     * next such attempt starts no sooner than {@link #ON_DEMAND_INTERVAL} after that one ended.
     */
    String authorization() {
        if (!usable(token)) {
            refreshOnDemand();
        }
        Token current = token;
        if (current == null) {
            throw new IllegalStateException("The Pinot broker ID token has not been fetched yet");
        }
        if (!usable(current)) {
            String failure = lastFailure;
            throw new IllegalStateException("The Pinot broker ID token expires at " + current.expiresAt() + " and "
                    + (failure == null ? "no newer one has been issued" : "could not be refreshed: " + failure));
        }
        return current.authorization();
    }

    /** One refresh attempt. A failure keeps the current token, which stays in use while it is usable. */
    void refreshNow() {
        try {
            token = fetch(FETCH_TIMEOUT);
            lastFailure = null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            lastFailure = e.toString();
            log.warn("Pinot broker ID token refresh failed: {}", lastFailure);
        }
    }

    // A token is not sent in its last EXPIRY_MARGIN: the broker's clock may be ahead, and the request takes time.
    private boolean usable(Token candidate) {
        return candidate != null && clock.instant().plus(EXPIRY_MARGIN).isBefore(candidate.expiresAt());
    }

    // Callers that arrive during an attempt wait for it (at most FETCH_TIMEOUT) and then share its outcome: the interval
    // counts from the end of the attempt, so none of them starts another one behind it.
    private synchronized void refreshOnDemand() {
        if (usable(token)
                || (onDemandAttempted && System.nanoTime() - lastOnDemandAttemptNanos < ON_DEMAND_INTERVAL.toNanos())) {
            return;
        }
        try {
            refreshNow();
        } finally {
            onDemandAttempted = true;
            lastOnDemandAttemptNanos = System.nanoTime();
        }
    }

    /** How long to wait before the next refresh attempt. */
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

    private Duration safeNextRefreshDelay() {
        try {
            return nextRefreshDelay();
        } catch (RuntimeException e) {
            return RETRY_DELAY;
        }
    }

    private IllegalStateException startupFailure(Duration budget, Exception cause) {
        close();
        return new IllegalStateException("pinot.broker.auth.audience is set, but no Google ID token could be"
                + " obtained for the Pinot broker within " + budget.toMillis() + " ms", cause);
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
        fetches.shutdownNow();
    }

    private void scheduleNextRefresh() {
        try {
            scheduler.schedule(() -> {
                // The loop must outlive any one run: without the next schedule the token would expire for good.
                try {
                    refreshNow();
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

    private Token fetch(Duration timeout) throws Exception {
        Future<Token> fetch = fetches.submit(() -> {
            credentials.refresh();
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
