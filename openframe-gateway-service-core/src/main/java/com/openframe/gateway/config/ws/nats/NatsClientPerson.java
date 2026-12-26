package com.openframe.gateway.config.ws.nats;

import lombok.Value;

@Value
public class NatsClientPerson {

    public static final String EXCHANGE_ATTRIBUTE = NatsClientPerson.class.getName();

    String personId;
    String personSessionId;
}
