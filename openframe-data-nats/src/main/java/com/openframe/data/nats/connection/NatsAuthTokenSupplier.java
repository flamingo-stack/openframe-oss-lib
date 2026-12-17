package com.openframe.data.nats.connection;

@FunctionalInterface
public interface NatsAuthTokenSupplier {

    char[] get();
}
