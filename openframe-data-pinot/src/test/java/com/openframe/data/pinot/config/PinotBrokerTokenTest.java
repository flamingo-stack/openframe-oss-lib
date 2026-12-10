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

    private final MutableClock clock = new MutableClock();
    private PinotBrokerToken token;

    @AfterEach
    void close() {
        if (token != null) {
            token.close();
        }
    }

    @Test
    void start_tokenAvailable_cachesItForEveryRequest() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        token = new PinotBrokerToken(credentials, clock);

        token.start(BUDGET);

        assertThat(token.authorization()).isEqualTo("Bearer token-1");
        assertThat(token.authorization()).isEqualTo("Bearer token-1");
        assertThat(credentials.attempts).hasValue(1);
    }

    @Test
    void start_metadataServerNotReadyAtFirst_retriesUntilItAnswers() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        credentials.failuresLeft.set(2);
        token = new PinotBrokerToken(credentials, clock);

        token.start(BUDGET);

        assertThat(credentials.attempts).hasValue(3);
        assertThat(token.authorization()).isEqualTo("Bearer token-1");
    }

    @Test
    void start_noTokenWithinTheBudget_failsNamingTheSettingAndTheCause() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        credentials.failuresLeft.set(Integer.MAX_VALUE);
        token = new PinotBrokerToken(credentials, clock);

        assertThatThrownBy(() -> token.start(Duration.ofMillis(700)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pinot.broker.auth.audience")
                .hasMessageContaining("within 700 ms")
                .hasRootCauseMessage("metadata server unreachable");
    }

    @Test
    void start_firstTokenAboutToExpire_retriesUntilAUsableOneIsIssued() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        credentials.nearlyExpiredLeft.set(2);
        token = new PinotBrokerToken(credentials, clock);

        token.start(BUDGET);

        assertThat(credentials.attempts).hasValue(3);
        assertThat(token.authorization()).isEqualTo("Bearer token-3");
    }

    @Test
    void start_onlyTokensAboutToExpire_failsStartup() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        credentials.nearlyExpiredLeft.set(Integer.MAX_VALUE);
        token = new PinotBrokerToken(credentials, clock);

        assertThatThrownBy(() -> token.start(Duration.ofMillis(700)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pinot.broker.auth.audience")
                .rootCause().hasMessageContaining("too soon to use");
    }

    @Test
    void authorization_manyCallersWhileTheMetadataServerHangs_shareOneAttempt() throws Exception {
        CountDownLatch firstAttemptStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();
        OAuth2Credentials credentials = new OAuth2Credentials() {
            @Override
            public AccessToken refreshAccessToken() throws IOException {
                if (attempts.incrementAndGet() == 1) {
                    return new AccessToken("token-1", Date.from(clock.instant().plus(Duration.ofHours(1))));
                }
                firstAttemptStarted.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IOException("metadata server unreachable");
            }
        };
        token = new PinotBrokerToken(credentials, clock);
        token.start(BUDGET);
        clock.advance(Duration.ofHours(1));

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
        assertThat(firstAttemptStarted.await(5, TimeUnit.SECONDS)).isTrue();
        // Let the other callers reach the refresh and queue behind the attempt in flight.
        Thread.sleep(300);
        release.countDown();

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(failed).hasValue(callers);
        assertThat(attempts).hasValue(2);
    }

    @Test
    void start_metadataServerHangs_failsAtTheBudgetAndEndsTheFetch() throws Exception {
        CountDownLatch interrupted = new CountDownLatch(1);
        OAuth2Credentials hanging = new OAuth2Credentials() {
            @Override
            public AccessToken refreshAccessToken() throws IOException {
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException e) {
                    interrupted.countDown();
                }
                throw new IOException("ended");
            }
        };
        token = new PinotBrokerToken(hanging, clock);

        assertThatThrownBy(() -> token.start(Duration.ofMillis(300)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("within 300 ms");
        assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void authorization_noTokenYetAndNoneToBeHad_throws() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        credentials.failuresLeft.set(Integer.MAX_VALUE);
        token = new PinotBrokerToken(credentials, clock);

        assertThatThrownBy(() -> token.authorization())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not been fetched");
    }

    @Test
    void refreshNow_newToken_replacesTheCachedOne() {
        token = new PinotBrokerToken(new ScriptedCredentials(clock), clock);
        token.start(BUDGET);

        token.refreshNow();

        assertThat(token.authorization()).isEqualTo("Bearer token-2");
    }

    @Test
    void refreshNow_fails_keepsTheCurrentTokenWhileItIsValid() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        token = new PinotBrokerToken(credentials, clock);
        token.start(BUDGET);
        credentials.failuresLeft.set(1);

        token.refreshNow();

        assertThat(token.authorization()).isEqualTo("Bearer token-1");
        assertThat(token.nextRefreshDelay()).isEqualTo(PinotBrokerToken.RETRY_DELAY);
    }

    @Test
    void authorization_tokenExpiredAndRefreshFailing_throwsInsteadOfSendingIt() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        token = new PinotBrokerToken(credentials, clock);
        token.start(BUDGET);
        credentials.failuresLeft.set(Integer.MAX_VALUE);

        clock.advance(Duration.ofHours(1));

        assertThatThrownBy(() -> token.authorization())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("could not be refreshed")
                .hasMessageContaining("metadata server unreachable")
                .hasMessageNotContaining("token-1");
    }

    @Test
    void authorization_tokenExpiredButTimerLate_refreshesOnTheSpot() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        token = new PinotBrokerToken(credentials, clock);
        token.start(BUDGET);

        clock.advance(Duration.ofHours(2));

        assertThat(token.authorization()).isEqualTo("Bearer token-2");
    }

    @Test
    void authorization_refreshFailingOnDemand_triesAtMostOncePerInterval() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        token = new PinotBrokerToken(credentials, clock);
        token.start(BUDGET);
        credentials.failuresLeft.set(Integer.MAX_VALUE);
        clock.advance(Duration.ofHours(1));

        assertThatThrownBy(() -> token.authorization()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> token.authorization()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> token.authorization()).isInstanceOf(IllegalStateException.class);

        assertThat(credentials.attempts).hasValue(2);
    }

    @Test
    void authorization_tokenInItsLastMinute_isNotSent() {
        ScriptedCredentials credentials = new ScriptedCredentials(clock);
        token = new PinotBrokerToken(credentials, clock);
        token.start(BUDGET);
        credentials.failuresLeft.set(Integer.MAX_VALUE);

        clock.advance(Duration.ofHours(1).minus(PinotBrokerToken.EXPIRY_MARGIN).minusSeconds(1));
        assertThat(token.authorization()).isEqualTo("Bearer token-1");

        clock.advance(Duration.ofSeconds(2));
        assertThatThrownBy(() -> token.authorization()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void nextRefreshDelay_freshToken_waitsUntilTheMarginBeforeExpiry() {
        token = new PinotBrokerToken(new ScriptedCredentials(clock), clock);
        token.start(BUDGET);

        assertThat(token.nextRefreshDelay()).isEqualTo(Duration.ofHours(1).minus(PinotBrokerToken.REFRESH_MARGIN));
    }

    @Test
    void nextRefreshDelay_tokenAlreadyInsideTheMargin_retriesSoon() {
        token = new PinotBrokerToken(new ScriptedCredentials(clock), clock);
        token.start(BUDGET);

        clock.advance(Duration.ofMinutes(58));

        assertThat(token.nextRefreshDelay()).isEqualTo(PinotBrokerToken.RETRY_DELAY);
    }

    /** token-1, token-2, ... each valid for an hour of the test clock; fails first while failuresLeft is positive. */
    private static final class ScriptedCredentials extends OAuth2Credentials {

        final AtomicInteger attempts = new AtomicInteger();
        final AtomicInteger failuresLeft = new AtomicInteger();
        /** While positive, the token issued has 30 seconds left, as a cached one near its expiry would. */
        final AtomicInteger nearlyExpiredLeft = new AtomicInteger();
        private final AtomicInteger issued = new AtomicInteger();
        private final Clock clock;

        ScriptedCredentials(Clock clock) {
            this.clock = clock;
        }

        @Override
        public AccessToken refreshAccessToken() throws IOException {
            attempts.incrementAndGet();
            if (failuresLeft.getAndUpdate(left -> Math.max(left - 1, 0)) > 0) {
                throw new IOException("metadata server unreachable");
            }
            Duration lifetime = nearlyExpiredLeft.getAndUpdate(left -> Math.max(left - 1, 0)) > 0
                    ? Duration.ofSeconds(30)
                    : Duration.ofHours(1);
            return new AccessToken("token-" + issued.incrementAndGet(), Date.from(clock.instant().plus(lifetime)));
        }
    }

    private static final class MutableClock extends Clock {

        // Whole milliseconds, as a token expiry (a java.util.Date) has no finer grain.
        private volatile Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        void advance(Duration duration) {
            now = now.plus(duration);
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
