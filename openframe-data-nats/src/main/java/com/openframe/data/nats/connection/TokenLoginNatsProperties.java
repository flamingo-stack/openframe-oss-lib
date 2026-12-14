package com.openframe.data.nats.connection;

import io.nats.spring.boot.autoconfigure.NatsProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;

@RequiredArgsConstructor
public class TokenLoginNatsProperties extends NatsProperties {

    private final ObjectProvider<NatsAuthTokenSupplier> authTokenSupplier;
}
