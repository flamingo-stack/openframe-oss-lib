package com.openframe.access;

import com.openframe.core.access.SystemJob;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;

/**
 * Runs the framework's background entry points as system jobs ({@link SystemJob}), so the customer filter's
 * fail-closed backstop ({@link SecurityContextCustomerScope}) lets them through: {@code @Scheduled} methods and
 * methods marked {@code @RunsAsSystem}. Message consumers have their own aspect ({@link Kafka}). Only these
 * annotations count, never {@code @Async} or an event listener, which run work a caller started.
 */
@Aspect
public class SystemEntryPoints {

    /** A scheduled job, or a method that declares itself system work. */
    @Around("@annotation(org.springframework.scheduling.annotation.Scheduled)"
            + " || @annotation(com.openframe.core.access.RunsAsSystem)")
    public Object runAsSystem(ProceedingJoinPoint call) throws Throwable {
        return proceedAsSystem(call);
    }

    /** Proceeds with {@code call} inside a system job, rethrowing what it throws. */
    static Object proceedAsSystem(ProceedingJoinPoint call) throws Throwable {
        Throwable[] failure = new Throwable[1];
        Object result = SystemJob.call(() -> {
            try {
                return call.proceed();
            } catch (Throwable thrown) {
                failure[0] = thrown;
                return null;
            }
        });
        if (failure[0] != null) {
            throw failure[0];
        }
        return result;
    }

    /** Kafka consumers (Debezium change streams among them), where spring-kafka is on the classpath. */
    @Aspect
    public static class Kafka {

        @Around("@annotation(org.springframework.kafka.annotation.KafkaListener)"
                + " || @annotation(org.springframework.kafka.annotation.KafkaHandler)")
        public Object runAsSystem(ProceedingJoinPoint call) throws Throwable {
            return proceedAsSystem(call);
        }
    }
}
