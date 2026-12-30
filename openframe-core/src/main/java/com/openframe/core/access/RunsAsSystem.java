package com.openframe.core.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a bean method a system job ({@link SystemJob}): a background entry point no person, API key or device
 * started, such as a listener the framework calls on its own thread. Applied by the access module's entry-point
 * aspect when {@code openframe.access.mode=enforce}; methods annotated {@code @Scheduled} or {@code @KafkaListener}
 * are system jobs already and need no mark.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RunsAsSystem {

    /** Why the method is system work: the job or consumer it is. */
    String value();
}
