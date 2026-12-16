package com.openframe.data.nats.connection;

import io.nats.client.Options;
import io.nats.spring.boot.autoconfigure.NatsProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.security.GeneralSecurityException;

@Slf4j
@RequiredArgsConstructor
public class TokenLoginNatsProperties extends NatsProperties {

    private final ObjectProvider<NatsAuthTokenSupplier> authTokenSupplier;

    @Override
    public Options.Builder toOptionsBuilder() throws IOException, GeneralSecurityException {
        Options.Builder builder = super.toOptionsBuilder();
        authTokenSupplier.ifAvailable(tokens -> logInWithTokens(builder, tokens));
        return builder;
    }

    private static void logInWithTokens(Options.Builder builder, NatsAuthTokenSupplier authTokenSupplier) {
        builder.userInfo((char[]) null, null);
        builder.authHandler(null);
        builder.tokenSupplier(() -> requiredToken(authTokenSupplier));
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
}
