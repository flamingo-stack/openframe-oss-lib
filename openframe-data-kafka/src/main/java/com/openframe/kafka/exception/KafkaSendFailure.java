package com.openframe.kafka.exception;

import lombok.experimental.UtilityClass;
import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.springframework.core.NestedExceptionUtils;

@UtilityClass
public class KafkaSendFailure {

    public boolean isPermanent(Throwable failure) {
        Throwable cause = NestedExceptionUtils.getMostSpecificCause(failure);
        return cause instanceof RecordTooLargeException || cause instanceof AuthorizationException
                || cause instanceof SerializationException || cause instanceof InvalidTopicException;
    }
}
