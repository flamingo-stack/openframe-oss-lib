package com.openframe.data.pinot.config;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.OAuth2Credentials;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PinotBrokerTokenTest {

    private static final Duration BUDGET = Duration.ofSeconds(5);
    private static final Duration HOUR = Duration.ofHours(1);

    private final MutableClock clock = new MutableClock();
    private final FakeMetadataServer metadataServer = new FakeMetadataServer(clock);
    private PinotBrokerToken token = new PinotBrokerToken(metadataServer::credentials, clock, clock::nanos);

    @AfterEach
    void close() {
        metadataServer.release();
        token.close();
    }

    @Test
    void start_tokenAvailable_cachesItForEveryRequest() {
        token.start(BUDGET);

        assertThat(token.authorization()).isEqualTo("Bearer token-1");
        assertThat(token.authorization()).isEqualTo("Bearer token-1");
        assertThat(metadataServer.fetches).hasValue(1);
    }

    @Test
    void start_metadataServerNotReadyAtFirst_retriesUntilItAnswers() {
        metadataServer.failuresLeft.set(2);

        token.start(BUDGET);

        assertThat(metadataServer.fetches).hasValue(3);
        assertThat(token.authorization()).isEqualTo("Bearer token-1");
    }

    @Test
    void start_noTokenWithinTheBudget_failsNamingTheSettingAndTheCause() {
        metadataServer.failuresLeft.set(Integer.MAX_VALUE);

        assertThatThrownBy(() -> token.start(Duration.ofMillis(700)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pinot.broker.auth.audience")
                .hasMessageContaining("within 700 ms")
                .hasMessageContaining("leave pinot.broker.auth.audience blank")
                .hasRootCauseMessage("metadata server unreachable");
        assertThat(token.isClosed()).isTrue();
    }

    @Test
    void start_firstTokensAlreadyExpired_retriesUntilAValidOneIsIssued() {
        metadataServer.lifetimes(Duration.ZERO, Duration.ofSeconds(-1));

        token.start(BUDGET);

        assertThat(metadataServer.fetches).hasValue(3);
        assertThat(token.authorization()).isEqualTo("Bearer token-3");
    }

    @Test
    void start_onlyExpiredTokens_failsStartup() {
        metadataServer.defaultLifetime = Duration.ZERO;

        assertThatThrownBy(() -> token.start(Duration.ofMillis(700)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pinot.broker.auth.audience")
                .rootCause().hasMessageContaining("already expired");
    }

    @Test
    void start_metadataServerHangs_failsAtTheBudgetAndEndsTheFetch() throws Exception {
        metadataServer.hang();

        assertThatThrownBy(() -> token.start(Duration.ofMillis(300)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("within 300 ms");
        assertThat(metadataServer.interrupted.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void start_lastAttemptCutShortByTheBudget_reportsTheEarlierAnswerAsTheCause() {
        metadataServer.failuresLeft.set(1);
        metadataServer.hang();

        // A budget wide enough that a pause on a loaded machine still leaves time for the second attempt to start.
        assertThatThrownBy(() -> token.start(Duration.ofSeconds(2)))
                .isInstanceOf(IllegalStateException.class)
                .cause().hasMessage("metadata server unreachable")
                .satisfies(cause -> assertThat(cause.getSuppressed()).hasSize(1));
    }

    @Test
    void start_interruptedAfterAFailedAttempt_stopsAndReportsTheEarlierAnswerAsTheCause() throws Exception {
        metadataServer.failuresLeft.set(Integer.MAX_VALUE);
        java.util.concurrent.atomic.AtomicReference<Throwable> thrown = new java.util.concurrent.atomic.AtomicReference<>();
        Thread starter = Thread.ofPlatform().start(() -> {
            try {
                token.start(Duration.ofSeconds(30));
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        // The second attempt starts only after the first has ended, so there is an earlier answer wherever the interrupt lands.
        awaitFetches(2);

        starter.interrupt();
        starter.join(5_000);

        assertThat(starter.isAlive()).isFalse();
        assertThat(thrown.get())
                .isInstanceOf(IllegalStateException.class)
                .cause().hasMessage("metadata server unreachable");
    }

    @Test
    void start_metadataServerAnswersWithSomethingThatIsNotAToken_failsPointingAtWorkloadIdentity() {
        token = new PinotBrokerToken(() -> new OAuth2Credentials() {
            @Override
            public AccessToken refreshAccessToken() {
                throw new IllegalArgumentException();
            }
        }, clock, clock::nanos);

        assertThatThrownBy(() -> token.start(Duration.ofMillis(700)))
                .isInstanceOf(IllegalStateException.class)
                .cause().hasMessageContaining("Workload Identity");
    }

    @Test
    void everyAttempt_usesNewCredentials() {
        metadataServer.failuresLeft.set(1);
        token.start(BUDGET);
        clock.advance(Duration.ofMinutes(56));

        token.refreshNow();

        assertThat(metadataServer.fetches).hasValue(3);
        assertThat(metadataServer.credentialsCreated).hasValue(3);
    }

    @Test
    void refreshNow_newToken_replacesTheCachedOne() {
        token.start(BUDGET);
        // A newly issued token expires later than the one held.
        clock.advance(Duration.ofMinutes(56));

        assertThat(token.refreshNow()).isNull();

        assertThat(token.authorization()).isEqualTo("Bearer token-2");
    }

    @Test
    void refreshNow_fails_keepsTheCurrentTokenAndRetriesSoon() {
        token.start(BUDGET);
        metadataServer.failuresLeft.set(1);

        assertThat(token.refreshNow()).hasMessage("metadata server unreachable");

        assertThat(token.authorization()).isEqualTo("Bearer token-1");
        assertThat(token.nextRefreshDelay()).isEqualTo(PinotBrokerToken.RETRY_DELAY);
    }

    @Test
    void refreshNow_metadataServerReturnsAnOlderToken_keepsTheNewerOneHeld() {
        token.start(BUDGET);
        metadataServer.lifetimes(Duration.ofMinutes(30));

        token.refreshNow();

        assertThat(token.authorization()).isEqualTo("Bearer token-1");
    }

    @Test
    void refreshNow_onlyAnExpiredToken_isReportedAsAFailure() {
        token.start(BUDGET);
        clock.advance(HOUR);
        metadataServer.defaultLifetime = Duration.ZERO;

        assertThat(token.refreshNow()).hasMessageContaining("already expired");

        assertThatThrownBy(() -> token.authorization())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no valid one is available");
    }

    @Test
    void refreshNow_expiredTokenWhileTheOneHeldStillWorks_keepsItButCountsAsAFailedRefresh() {
        token.start(BUDGET);
        clock.advance(Duration.ofMinutes(10));
        metadataServer.defaultLifetime = Duration.ofSeconds(-1);

        assertThat(token.refreshNow()).isNull();

        assertThat(token.authorization()).isEqualTo("Bearer token-1");
        assertThat(token.nextRefreshDelay()).isEqualTo(PinotBrokerToken.RETRY_DELAY);
    }

    @Test
    void refreshNow_heldTokenHasNoExpiry_takesTheNewOne() {
        metadataServer.noExpiry = true;
        token.start(BUDGET);

        token.refreshNow();

        assertThat(token.authorization()).isEqualTo("Bearer token-2");
    }

    @Test
    void nextRefreshDelay_tokenLongExpiredAndRefreshFailing_keepsThePlainRetryPace() {
        token.start(BUDGET);
        metadataServer.failuresLeft.set(Integer.MAX_VALUE);
        clock.advance(HOUR.plusSeconds(11));

        token.refreshNow();

        assertThat(token.nextRefreshDelay()).isEqualTo(PinotBrokerToken.RETRY_DELAY);
    }

    @Test
    void nextRefreshDelay_tokenJustExpired_keepsPollingFast() {
        token.start(BUDGET);
        metadataServer.defaultLifetime = Duration.ZERO;
        clock.advance(HOUR.plusSeconds(1));

        token.refreshNow();

        assertThat(token.nextRefreshDelay()).isEqualTo(PinotBrokerToken.FINAL_RETRY_DELAY);
    }

    @Test
    void nextRefreshDelay_tokenAboutToExpire_landsAtTheExpiry() {
        token.start(BUDGET);

        clock.advance(HOUR.minusMillis(500));

        assertThat(token.nextRefreshDelay()).isEqualTo(Duration.ofMillis(500));
    }

    @Test
    void nextRefreshDelay_lastAttemptFailedCloseToExpiry_landsAtTheExpiry() {
        token.start(BUDGET);
        clock.advance(HOUR.minusSeconds(4));
        metadataServer.failuresLeft.set(1);

        token.refreshNow();

        assertThat(token.nextRefreshDelay()).isEqualTo(Duration.ofSeconds(4));
    }

    @Test
    void nextRefreshDelay_lastMinuteButLastAttemptFailed_keepsThePlainRetryPace() {
        token.start(BUDGET);
        clock.advance(HOUR.minusSeconds(30));
        metadataServer.failuresLeft.set(1);

        token.refreshNow();

        assertThat(token.nextRefreshDelay()).isEqualTo(PinotBrokerToken.RETRY_DELAY);
    }

    @Test
    void nextRefreshDelay_tokenClaimingAFarExpiry_isCapped() {
        metadataServer.lifetimes(Duration.ofDays(365_000_000L));
        token.start(BUDGET);

        assertThat(token.nextRefreshDelay()).isEqualTo(PinotBrokerToken.LONGEST_REFRESH_DELAY);
    }

    @Test
    void nextRefreshDelay_tokenInItsLastMinute_pollsFast() {
        token.start(BUDGET);

        clock.advance(HOUR.minusSeconds(30));

        assertThat(token.nextRefreshDelay()).isEqualTo(PinotBrokerToken.FINAL_RETRY_DELAY);
    }

    @Test
    void authorization_noTokenYet_throwsWithoutWaiting() {
        metadataServer.hang();

        assertThatThrownBy(() -> token.authorization())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not been fetched");
    }

    @Test
    void authorization_token_isSentUpToItsExpiryAndNotAfter() {
        token.start(BUDGET);
        metadataServer.failuresLeft.set(Integer.MAX_VALUE);

        clock.advance(HOUR.minusMillis(1));
        assertThat(token.authorization()).isEqualTo("Bearer token-1");

        clock.advance(Duration.ofMillis(1));
        assertThatThrownBy(() -> token.authorization()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void authorization_tokenExpiredAndRefreshFailing_throwsWithoutTheFailureDetailOrTheToken() {
        token.start(BUDGET);
        metadataServer.failuresLeft.set(Integer.MAX_VALUE);
        token.refreshNow();

        clock.advance(HOUR);

        assertThatThrownBy(() -> token.authorization())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no valid one is available")
                .hasMessageNotContaining("metadata server unreachable")
                .hasMessageNotContaining("token-1");
    }

    @Test
    void authorization_tokenExpiredButTimerLate_asksForARefreshThatTheNextQueriesUse() throws Exception {
        token.start(BUDGET);
        clock.advance(HOUR.multipliedBy(2));

        assertThatThrownBy(() -> token.authorization())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no valid one is available");

        assertThat(awaitAuthorization()).isEqualTo("Bearer token-2");
    }

    @Test
    void authorization_firstQueryAfterExpiry_getsARefreshEvenRightAfterATimerAttempt() throws Exception {
        token.start(BUDGET);
        clock.advance(HOUR.minusSeconds(1));
        // The attempt just before expiry is handed the cached token, as the metadata server does until it reissues.
        metadataServer.lifetimes(Duration.ofSeconds(1));
        assertThat(token.refreshNow()).isNull();
        clock.advance(Duration.ofSeconds(1));

        assertThatThrownBy(() -> token.authorization()).isInstanceOf(IllegalStateException.class);

        assertThat(awaitAuthorization()).isEqualTo("Bearer token-3");
    }

    @Test
    void refreshNow_heldTokenHasNoExpiryAndTheNewOneIsExpired_keepsTheOneHeld() {
        metadataServer.noExpiry = true;
        token.start(BUDGET);
        metadataServer.noExpiry = false;
        metadataServer.defaultLifetime = Duration.ofSeconds(-1);

        assertThat(token.refreshNow()).isNull();

        assertThat(token.authorization()).isEqualTo("Bearer token-1");
    }

    @Test
    void authorization_refreshFailing_asksAgainOnlyAfterTheInterval() throws Exception {
        token.start(BUDGET);
        metadataServer.failuresLeft.set(Integer.MAX_VALUE);
        clock.advance(HOUR);

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> token.authorization()).isInstanceOf(IllegalStateException.class);
            awaitFetches(2);
        }
        assertThat(metadataServer.fetches).hasValue(2);

        // Asked repeatedly, as queries would. The clock moves each round because the interval counts from the end of
        // the previous attempt, which may land after the test thread has moved on.
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (metadataServer.fetches.get() < 3 && System.nanoTime() < deadline) {
            clock.advance(PinotBrokerToken.ON_DEMAND_INTERVAL);
            assertThatThrownBy(() -> token.authorization()).isInstanceOf(IllegalStateException.class);
            Thread.sleep(10);
        }
        assertThat(metadataServer.fetches.get()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void authorization_manyCallersWhileTheMetadataServerHangs_allFailAtOnceOnOneAttempt() throws Exception {
        token.start(BUDGET);
        clock.advance(HOUR);
        metadataServer.hang();

        int callers = 8;
        AtomicInteger failed = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(callers);
        for (int i = 0; i < callers; i++) {
            Thread.ofPlatform().start(() -> {
                try {
                    token.authorization();
                } catch (IllegalStateException e) {
                    failed.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        // The fetch is still hanging: nobody waited for it.
        assertThat(done.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(failed).hasValue(callers);
        awaitFetches(2);
        assertThat(metadataServer.fetches).hasValue(2);
    }

    @Test
    void refreshDue_tokenWithoutExpiry_isDueOnceTheLastAttemptIsAnHourOld() {
        metadataServer.noExpiry = true;
        token.start(BUDGET);
        assertThat(token.refreshDue()).isFalse();

        clock.advance(PinotBrokerToken.LONGEST_REFRESH_DELAY.minusSeconds(1));
        assertThat(token.refreshDue()).isFalse();

        clock.advance(Duration.ofSeconds(1));
        assertThat(token.refreshDue()).isTrue();
    }

    @Test
    void refreshDue_tokenClaimingAFarExpiry_isDueOnceTheLastAttemptIsAnHourOld() {
        metadataServer.lifetimes(Duration.ofDays(30));
        token.start(BUDGET);
        assertThat(token.refreshDue()).isFalse();

        clock.advance(PinotBrokerToken.LONGEST_REFRESH_DELAY);

        assertThat(token.refreshDue()).isTrue();
    }

    @Test
    void refreshDue_tokenReachesTheRefreshMargin_isDueFromThatMomentOn() {
        token.start(BUDGET);

        clock.advance(HOUR.minus(PinotBrokerToken.REFRESH_MARGIN).minusMillis(1));
        assertThat(token.refreshDue()).isFalse();

        clock.advance(Duration.ofMillis(1));
        assertThat(token.refreshDue()).isTrue();
    }

    @Test
    void refreshDue_tokenWithoutExpiry_countsTheHourFromTheLastAttemptNotFromStart() {
        metadataServer.noExpiry = true;
        token.start(BUDGET);
        clock.advance(Duration.ofMinutes(10));
        token.refreshNow();

        clock.advance(PinotBrokerToken.LONGEST_REFRESH_DELAY.minusMinutes(1));
        assertThat(token.refreshDue()).isFalse();

        clock.advance(Duration.ofMinutes(1));
        assertThat(token.refreshDue()).isTrue();
    }

    @Test
    void timer_delayUpToTheRecheck_endsInAnAttemptAndLongerOnesInALook() {
        Duration recheck = PinotBrokerToken.TIMER_RECHECK;

        assertThat(PinotBrokerToken.attemptsWhenTimerEnds(recheck)).isTrue();
        assertThat(PinotBrokerToken.attemptsWhenTimerEnds(recheck.plusMillis(1))).isFalse();
        assertThat(PinotBrokerToken.timerWait(recheck.plusMinutes(10))).isEqualTo(recheck);
        assertThat(PinotBrokerToken.timerWait(Duration.ofSeconds(3))).isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void timer_delayUnderAMillisecond_waitsOneMillisecond() {
        assertThat(PinotBrokerToken.timerWait(Duration.ofMillis(1))).isEqualTo(Duration.ofMillis(1));
        assertThat(PinotBrokerToken.timerWait(Duration.ofNanos(1))).isEqualTo(Duration.ofMillis(1));
        assertThat(PinotBrokerToken.timerWait(Duration.ofSeconds(-5))).isEqualTo(Duration.ofMillis(1));
    }

    // Backoff 200 ms, then 400 ms: a failing startup spends its budget waiting, not in a busy loop.
    @Test
    void start_metadataServerFailing_waitsBetweenAttempts() {
        metadataServer.failuresLeft.set(Integer.MAX_VALUE);
        long started = System.nanoTime();

        assertThatThrownBy(() -> token.start(Duration.ofMillis(700))).isInstanceOf(IllegalStateException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isGreaterThanOrEqualTo(Duration.ofMillis(500));
    }

    @Test
    void close_callerAlreadyInterrupted_stillWaitsForTheRefresherAndKeepsTheInterrupt() throws Exception {
        token.start(BUDGET);
        metadataServer.hang();
        Thread.ofPlatform().daemon().start(() -> token.refreshNow());
        awaitFetches(2);

        Thread.currentThread().interrupt();
        token.close();

        assertThat(Thread.interrupted()).isTrue();
        assertThat(token.isClosed()).isTrue();
    }

    @Test
    void refreshDue_freshToken_isNotDue() {
        token.start(BUDGET);

        assertThat(token.refreshDue()).isFalse();
    }

    @Test
    void refreshDue_wallClockJumpedIntoTheMargin_isDueWhateverTheTimerWasSetFor() {
        token.start(BUDGET);

        // A clock step or a suspended node: the wall clock moves while the timer's wait does not shorten.
        clock.advance(Duration.ofMinutes(56));

        assertThat(token.refreshDue()).isTrue();
    }

    @Test
    void refreshDue_tokenExpiredOrMissing_isDue() {
        assertThat(token.refreshDue()).isTrue();

        token.start(BUDGET);
        clock.advance(HOUR);

        assertThat(token.refreshDue()).isTrue();
    }

    @Test
    void nextRefreshDelay_freshToken_waitsUntilTheMarginBeforeExpiry() {
        token.start(BUDGET);

        assertThat(token.nextRefreshDelay()).isEqualTo(HOUR.minus(PinotBrokerToken.REFRESH_MARGIN));
    }

    @Test
    void nextRefreshDelay_tokenAlreadyInsideTheMargin_retriesSoon() {
        token.start(BUDGET);

        clock.advance(Duration.ofMinutes(58));

        assertThat(token.nextRefreshDelay()).isEqualTo(PinotBrokerToken.RETRY_DELAY);
    }

    // The test clock stands still, so a token with 300 ms left makes the timer attempt after 300 ms of real time.
    @Test
    void timer_tokenAboutToExpire_fetchesTheNextOneWithoutAnyQuery() throws Exception {
        metadataServer.lifetimes(Duration.ofMillis(300));
        token.start(BUDGET);

        awaitAuthorization("Bearer token-2");
        assertThat(metadataServer.fetches).hasValue(2);
    }

    @Test
    void timer_failedAttempt_keepsTheLoopGoingUntilARefreshSucceeds() throws Exception {
        metadataServer.lifetimes(Duration.ofMillis(300));
        token.start(BUDGET);
        metadataServer.failuresLeft.set(1);

        awaitAuthorization("Bearer token-2");
        assertThat(metadataServer.fetches).hasValue(3);
    }

    private String awaitAuthorization() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (true) {
            try {
                return token.authorization();
            } catch (IllegalStateException e) {
                if (System.nanoTime() > deadline) {
                    throw e;
                }
                Thread.sleep(10);
            }
        }
    }

    // Not the fetch count: it goes up when a fetch starts, and the token is stored after it ends.
    private void awaitAuthorization(String expected) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!expected.equals(token.authorization()) && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(token.authorization()).isEqualTo(expected);
    }

    private void awaitFetches(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (metadataServer.fetches.get() < expected && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(metadataServer.fetches.get()).isGreaterThanOrEqualTo(expected);
    }

    /**
     * Issues token-1, token-2, ... through new credentials for every attempt, as the token class asks for them.
     * Each token is valid for an hour of the test clock unless lifetimes were queued; fails first while failuresLeft is positive.
     */
    private static final class FakeMetadataServer {

        final AtomicInteger credentialsCreated = new AtomicInteger();
        final AtomicInteger fetches = new AtomicInteger();
        final AtomicInteger failuresLeft = new AtomicInteger();
        final CountDownLatch interrupted = new CountDownLatch(1);
        volatile Duration defaultLifetime = HOUR;
        volatile boolean noExpiry;
        private final java.util.Queue<Duration> queuedLifetimes = new java.util.concurrent.ConcurrentLinkedQueue<>();
        private final AtomicInteger issued = new AtomicInteger();
        private final CountDownLatch released = new CountDownLatch(1);
        private final Clock clock;
        private volatile boolean hanging;

        FakeMetadataServer(Clock clock) {
            this.clock = clock;
        }

        void lifetimes(Duration... next) {
            queuedLifetimes.addAll(java.util.List.of(next));
        }

        void hang() {
            hanging = true;
        }

        void release() {
            released.countDown();
        }

        OAuth2Credentials credentials() {
            credentialsCreated.incrementAndGet();
            return new OAuth2Credentials() {
                @Override
                public AccessToken refreshAccessToken() throws IOException {
                    fetches.incrementAndGet();
                    if (failuresLeft.getAndUpdate(left -> Math.max(left - 1, 0)) > 0) {
                        throw new IOException("metadata server unreachable");
                    }
                    if (hanging) {
                        try {
                            released.await();
                        } catch (InterruptedException e) {
                            interrupted.countDown();
                        }
                        throw new IOException("ended");
                    }
                    Duration lifetime = queuedLifetimes.poll();
                    return new AccessToken("token-" + issued.incrementAndGet(), noExpiry ? null
                            : Date.from(clock.instant().plus(lifetime == null ? defaultLifetime : lifetime)));
                }
            };
        }
    }

    private static final class MutableClock extends Clock {

        // Whole milliseconds, as a token expiry (a java.util.Date) has no finer grain.
        private volatile Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        private final Instant start = now;

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        /** Monotonic time that moves with this clock. */
        long nanos() {
            return Duration.between(start, now).toNanos();
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
