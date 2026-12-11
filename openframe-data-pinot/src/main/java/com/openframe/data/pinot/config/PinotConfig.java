package com.openframe.data.pinot.config;

import com.google.auth.oauth2.ComputeEngineCredentials;
import com.google.auth.oauth2.IdTokenCredentials;
import com.google.auth.oauth2.IdTokenProvider;
import com.google.auth.oauth2.OAuth2Credentials;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ConnectionFactory;
import org.apache.pinot.client.JsonAsyncHttpPinotClientTransportFactory;
import org.apache.pinot.client.PinotClientTransport;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.function.Function;
import java.util.function.Supplier;

@Configuration
public class PinotConfig implements DisposableBean {

    static final Duration STARTUP_TOKEN_TIMEOUT = Duration.ofSeconds(15);

    @Value("${pinot.broker.url}")
    private String brokerUrl;

    @Value("${pinot.controller.url}")
    private String controllerUrl;

    // Unset: no Authorization header, the connection is built as before.
    @Value("${pinot.broker.auth.audience:}")
    private String brokerAuthAudience;

    // Seams for tests.
    Duration startupTokenTimeout = STARTUP_TOKEN_TIMEOUT;
    Function<String, OAuth2Credentials> brokerCredentials = PinotConfig::brokerIdTokenCredentials;

    PinotBrokerToken brokerToken;
    private Connection builtBrokerConnection;
    private boolean destroyed;

    // Spring calls this once. A direct second call gets the same connection: a new one would need a new token,
    // and stopping the earlier token's refresh would break the earlier connection.
    @Bean
    public synchronized Connection pinotBrokerConnection() {
        if (destroyed) {
            throw new IllegalStateException("The Pinot configuration has been destroyed");
        }
        if (builtBrokerConnection != null) {
            return builtBrokerConnection;
        }
        if (!StringUtils.hasText(brokerAuthAudience)) {
            builtBrokerConnection = brokerConnection(brokerUrl, null);
            return builtBrokerConnection;
        }
        // Trimmed: a stray space would mint a token for an audience the broker does not accept.
        String audience = brokerAuthAudience.trim();
        PinotBrokerToken token = new PinotBrokerToken(() -> brokerCredentials.apply(audience));
        // Fails startup when no token can be had, so a wrong setup shows at deploy and not as failing queries later.
        token.start(startupTokenTimeout);
        brokerToken = token;
        try {
            builtBrokerConnection = brokerConnection(brokerUrl, token::authorization);
        } catch (RuntimeException e) {
            // No connection to use the token: stop its refresher, or a retry would leave it running.
            token.close();
            throw e;
        }
        return builtBrokerConnection;
    }

    @Bean
    public Connection pinotControllerConnection() {
        return ConnectionFactory.fromHostList(controllerUrl);
    }

    @Override
    public synchronized void destroy() {
        destroyed = true;
        if (brokerToken != null) {
            brokerToken.close();
            brokerToken = null;
        }
    }

    /** @param authorization the Authorization header value for each request, or null to send none */
    static Connection brokerConnection(String brokerUrl, Supplier<String> authorization) {
        Properties properties = new Properties();
        properties.setProperty("brokerList", brokerUrl);
        if (authorization == null) {
            return ConnectionFactory.fromProperties(properties);
        }
        // Order matters: withConnectionProperties replaces an empty headers map with one read from the properties.
        JsonAsyncHttpPinotClientTransportFactory transportFactory = new JsonAsyncHttpPinotClientTransportFactory()
                .withConnectionProperties(properties);
        transportFactory.setHeaders(new PinotBrokerAuthHeaders(authorization));
        PinotClientTransport<?> transport = transportFactory.buildTransport();
        try {
            return ConnectionFactory.fromProperties(properties, transport);
        } catch (RuntimeException e) {
            // The transport owns an HTTP client and its threads; without a connection nobody else would close it.
            try {
                transport.close();
            } catch (RuntimeException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }

    // ID token of the pod's Workload Identity GSA from the metadata server; FORMAT_FULL adds the email claim the broker matches.
    static OAuth2Credentials brokerIdTokenCredentials(String audience) {
        return IdTokenCredentials.newBuilder()
                .setIdTokenProvider(ComputeEngineCredentials.create())
                .setTargetAudience(audience)
                .setOptions(List.of(IdTokenProvider.Option.FORMAT_FULL))
                .build();
    }
}
