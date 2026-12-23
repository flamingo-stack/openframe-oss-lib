package com.openframe.access;

/** Tells the other pods that access changed. */
@FunctionalInterface
public interface AccessChangePublisher {

    /** Without Redis: the other pods catch up when the cache expires. */
    AccessChangePublisher LOCAL_ONLY = message -> {
    };

    /** Sends {@code message} to every pod. */
    void publish(String message);
}
