package com.openframe.kafka.exception;

import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.kafka.KafkaException;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaSendFailureTest {

    @ParameterizedTest
    @MethodSource("causesKafkaNeverAccepts")
    void isPermanent_wrappedCauseKafkaNeverAccepts_isTrue(Exception cause) {
        // setup
        KafkaException failure = new KafkaException("Send failed", cause);

        // execution
        boolean permanent = KafkaSendFailure.isPermanent(failure);

        // verifications
        assertThat(permanent).isTrue();
    }

    @Test
    void isPermanent_kafkaUnreachable_isFalse() {
        // setup
        TimeoutException unreachable = new TimeoutException("Topic not present in metadata");
        KafkaException failure = new KafkaException("Send failed", unreachable);

        // execution
        boolean permanent = KafkaSendFailure.isPermanent(failure);

        // verifications
        assertThat(permanent).isFalse();
    }

    private static Stream<Exception> causesKafkaNeverAccepts() {
        return Stream.of(new RecordTooLargeException("over the size limit"), new AuthorizationException("denied"),
                new SerializationException("not serializable"), new InvalidTopicException("bad topic name"));
    }
}
