package com.openframe.data.nats.connection;

import io.nats.client.Connection;
import io.nats.client.ConnectionListener;
import io.nats.client.ErrorListener;
import io.nats.client.Options;
import io.nats.spring.boot.autoconfigure.NatsAutoConfiguration;
import io.nats.spring.boot.autoconfigure.NatsProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.security.GeneralSecurityException;

/**
 * Replaces the {@code natsConnection} of {@link NatsAutoConfiguration}, which connects while the bean is created
 * (its bean backs off, being {@code @ConditionalOnMissingBean}). Same options from {@code nats.spring.*}, same
 * listeners, and like it no connection when no server is set. Off when {@link NatsAutoConfiguration} is excluded.
 */
@Slf4j
@AutoConfiguration(before = NatsAutoConfiguration.class)
@ConditionalOnClass({Connection.class, NatsAutoConfiguration.class})
@Conditional(OnNatsAutoConfigurationNotExcluded.class)
@EnableConfigurationProperties(NatsProperties.class)
public class LazyNatsConnectionAutoConfiguration {

    @Bean
    public Connection natsConnection(NatsProperties properties,
                                     ObjectProvider<ConnectionListener> connectionListener,
                                     ObjectProvider<ErrorListener> errorListener,
                                     ObjectProvider<NatsAuthTokenSupplier> authTokenSupplier) {
        if (!StringUtils.hasLength(properties.getServer())) {
            return null;
        }
        return LazyNatsConnection.create(() -> {
            log.info("Connecting to NATS: {}", properties.getServer());
            try {
                ConnectionListener listener = connectionListener.getIfAvailable();
                ErrorListener errors = errorListener.getIfAvailable();
                NatsAuthTokenSupplier tokens = authTokenSupplier.getIfAvailable();
                return buildOptions(properties, listener, errors, tokens);
            } catch (Exception e) {
                throw new IllegalStateException("Invalid NATS options", e);
            }
        });
    }

    static Options buildOptions(NatsProperties properties,
                                ConnectionListener connectionListener,
                                ErrorListener errorListener,
                                NatsAuthTokenSupplier authTokenSupplier) throws IOException, GeneralSecurityException {
        Options.Builder builder = properties.toOptionsBuilder();
        if (connectionListener != null) {
            builder.connectionListener(connectionListener);
        }
        if (errorListener != null) {
            builder.errorListener(errorListener);
        }
        if (authTokenSupplier != null) {
            builder.userInfo((char[]) null, null);
            builder.authHandler(null);
            builder.tokenSupplier(() -> requiredToken(authTokenSupplier));
        }
        return builder.build();
    }

    private static char[] requiredToken(NatsAuthTokenSupplier authTokenSupplier) {
        char[] token;
        try {
            token = authTokenSupplier.get();
        } catch (RuntimeException e) {
            log.error("NATS auth token supplier failed", e);
            throw e;
        }
        boolean noToken = token == null || token.length == 0;
        if (noToken) {
            log.error("NATS auth token supplier returned no token");
            throw new IllegalStateException("NATS auth token supplier returned no token");
        }
        return token;
    }

    @Bean
    NatsConnectionStarter natsConnectionStarter(ObjectProvider<Connection> natsConnection) {
        return new NatsConnectionStarter(natsConnection);
    }
}
