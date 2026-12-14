package com.openframe.access;

/** Tells the other pods that someone's access changed, so they evict it too. */
@FunctionalInterface
public interface AccessChangePublisher {

    /** Without Redis: only this pod is evicted, and the others catch up within the resolver's expiry. */
    AccessChangePublisher LOCAL_ONLY = message -> {
    };

    /** Sends {@code message} to every pod. */
    void publish(String message);
}
