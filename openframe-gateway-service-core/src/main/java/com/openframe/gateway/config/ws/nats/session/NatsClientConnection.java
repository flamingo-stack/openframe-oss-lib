package com.openframe.gateway.config.ws.nats.session;

public interface NatsClientConnection {

    String getId();

    void close();
}
