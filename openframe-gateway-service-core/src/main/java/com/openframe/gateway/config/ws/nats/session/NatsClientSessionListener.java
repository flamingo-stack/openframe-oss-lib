package com.openframe.gateway.config.ws.nats.session;

import com.openframe.gateway.config.ws.nats.NatsClientContext;

public interface NatsClientSessionListener {

    void onOpened(NatsClientContext context, NatsClientConnection connection);

    void onClosed(NatsClientContext context, NatsClientConnection connection);
}
