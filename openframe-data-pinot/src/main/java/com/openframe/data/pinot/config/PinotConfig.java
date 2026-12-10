package com.openframe.data.pinot.config;

import com.google.auth.Credentials;
import com.google.auth.oauth2.ComputeEngineCredentials;
import com.google.auth.oauth2.IdTokenCredentials;
import com.google.auth.oauth2.IdTokenProvider;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ConnectionFactory;
import org.apache.pinot.client.JsonAsyncHttpPinotClientTransportFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Configuration
public class PinotConfig {

    @Value("${pinot.broker.url}")
    private String brokerUrl;

    @Value("${pinot.controller.url}")
    private String controllerUrl;

    // Unset: no Authorization header, the connection is built as before.
    @Value("${pinot.broker.auth.audience:}")
    private String brokerAuthAudience;

    static final Duration STARTUP_TOKEN_TIMEOUT = Duration.ofSeconds(15);
    private static final String TOKEN_REQUIRED =
            "pinot.broker.auth.audience is set, but no Google ID token could be obtained for the Pinot broker";

    @Bean
    public Connection pinotBrokerConnection() {
        if (!StringUtils.hasText(brokerAuthAudience)) {
            return brokerConnection(brokerUrl, null);
        }
        // Trimmed: a stray space would mint a token for an audience the broker does not accept.
        Credentials credentials = brokerIdTokenCredentials(brokerAuthAudience.trim());
        requireToken(credentials, STARTUP_TOKEN_TIMEOUT);
        return brokerConnection(brokerUrl, credentials);
    }

    @Bean
    public Connection pinotControllerConnection() {
        return ConnectionFactory.fromHostList(controllerUrl);
    }

    static Connection brokerConnection(String brokerUrl, Credentials credentials) {
        Properties properties = new Properties();
        properties.setProperty("brokerList", brokerUrl);
        if (credentials == null) {
            return ConnectionFactory.fromProperties(properties);
        }
        // Order matters: withConnectionProperties replaces an empty headers map with one read from the properties.
        JsonAsyncHttpPinotClientTransportFactory transportFactory = new JsonAsyncHttpPinotClientTransportFactory()
                .withConnectionProperties(properties);
        transportFactory.setHeaders(new PinotBrokerAuthHeaders(credentials));
        return ConnectionFactory.fromProperties(properties, transportFactory.buildTransport());
    }

    // Fails startup when no token can be had, so a wrong setup shows at deploy and not as failing queries later.
    // The fetch runs on its own thread because the metadata client has no overall deadline.
    static void requireToken(Credentials credentials, Duration timeout) {
        CompletableFuture<Void> fetch = CompletableFuture.runAsync(
                () -> new PinotBrokerAuthHeaders(credentials).current(),
                task -> Thread.ofVirtual().name("pinot-broker-token-check").start(task));
        try {
            fetch.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException(TOKEN_REQUIRED + ": no answer within " + timeout.toMillis() + " ms", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(TOKEN_REQUIRED, e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(TOKEN_REQUIRED + ": interrupted", e);
        }
    }

    // ID token of the pod's Workload Identity GSA from the metadata server; FORMAT_FULL adds the email claim the broker matches.
    static Credentials brokerIdTokenCredentials(String audience) {
        return IdTokenCredentials.newBuilder()
                .setIdTokenProvider(ComputeEngineCredentials.create())
                .setTargetAudience(audience)
                .setOptions(List.of(IdTokenProvider.Option.FORMAT_FULL))
                .build();
    }
}
