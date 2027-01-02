package com.openframe.data.config;

import com.mongodb.MongoCommandException;
import com.mongodb.MongoNotPrimaryException;
import com.mongodb.ServerAddress;
import org.bson.BsonDocument;
import org.bson.BsonInt32;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StepDownRetryTest {

    private final AtomicLong nanoTime = new AtomicLong();
    private final List<Long> pauses = new ArrayList<>();
    private final StepDownRetry retry = new StepDownRetry(Duration.ofSeconds(60), millis -> {
        pauses.add(millis);
        nanoTime.addAndGet(Duration.ofMillis(millis).toNanos());
    }, nanoTime::get);

    @Test
    void call_notPrimaryTwiceThenSuccess_returnsTheResultAfterBackingOff() {
        // setup
        AtomicInteger attempts = new AtomicInteger();

        // execution
        String result = retry.call("index", () -> {
            if (attempts.incrementAndGet() <= 2) {
                throw translated(notPrimary());
            }
            return "created";
        });

        // verifications
        assertThat(result).isEqualTo("created");
        assertThat(pauses).containsExactly(500L, 1000L);
    }

    @Test
    void call_primarySteppedDownCode_isRetried() {
        // setup
        AtomicInteger attempts = new AtomicInteger();

        // execution
        retry.run("index", () -> {
            if (attempts.incrementAndGet() == 1) {
                throw translated(commandError(189));
            }
        });

        // verifications
        assertThat(attempts).hasValue(2);
    }

    @Test
    void call_indexOptionsConflict_failsAtOnce() {
        // setup
        DuplicateKeyException conflict = new DuplicateKeyException("conflict", commandError(85));

        // execution & verifications
        assertThatThrownBy(() -> retry.run("index", () -> {
            throw conflict;
        })).isSameAs(conflict);
        assertThat(pauses).isEmpty();
    }

    @Test
    void call_stillNotPrimaryAfterTheDeadline_throwsTheLastError() {
        // setup
        AtomicInteger attempts = new AtomicInteger();

        // execution & verifications
        assertThatThrownBy(() -> retry.run("index", () -> {
            attempts.incrementAndGet();
            throw translated(notPrimary());
        })).hasCauseInstanceOf(MongoNotPrimaryException.class);
        assertThat(pauses).allMatch(pause -> pause <= 5000L);
        assertThat(Duration.ofNanos(nanoTime.get())).isGreaterThanOrEqualTo(Duration.ofSeconds(60));
        assertThat(attempts.get()).isEqualTo(pauses.size() + 1);
    }

    private static DataAccessResourceFailureException translated(Exception cause) {
        return new DataAccessResourceFailureException(cause.getMessage(), cause);
    }

    private static MongoNotPrimaryException notPrimary() {
        return new MongoNotPrimaryException(response(10107), new ServerAddress());
    }

    private static MongoCommandException commandError(int code) {
        return new MongoCommandException(response(code), new ServerAddress());
    }

    private static BsonDocument response(int code) {
        return new BsonDocument("ok", new BsonInt32(0)).append("code", new BsonInt32(code));
    }
}
