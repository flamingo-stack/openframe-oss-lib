package com.openframe.data.pinot.config;

import com.google.auth.oauth2.ComputeEngineCredentials;
import com.google.auth.oauth2.IdTokenCredentials;
import com.google.auth.oauth2.IdTokenProvider;
import com.google.auth.oauth2.OAuth2Credentials;
import lombok.extern.slf4j.Slf4j;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ConnectionFactory;
import org.apache.pinot.client.JsonAsyncHttpPinotClientTransportFactory;
import org.apache.pinot.client.PinotClientTransport;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Properties;
import java.util.function.Function;
import java.util.function.Supplier;

/** Shares the broker connection, and the token it sends when an audience is set, across Pinot readers. */
@Slf4j
@ConditionalOnProperty(name = "pinot.broker.url")
@EnableConfigurationProperties(PinotProperties.class)
public class PinotBrokerConfiguration implements DisposableBean {

    private static final String BROKER_LIST_PROPERTY = "brokerList";

    // Tests replace it: the real one needs a metadata server.
    Function<String, OAuth2Credentials> brokerCredentials = PinotBrokerConfiguration::brokerIdTokenCredentials;

    PinotBrokerToken brokerToken;

    @Bean
    public Connection pinotBrokerConnection(PinotProperties pinotProperties) {
        String brokerUrl = pinotProperties.getBroker().getUrl();
        Assert.hasText(brokerUrl, "pinot.broker.url must be configured");
        // Unset: no Authorization header, the connection is built as before.
        PinotProperties.Auth auth = pinotProperties.getBroker().getAuth();
        if (!StringUtils.hasText(auth.getAudience())) {
            log.info("Pinot broker authentication is off: pinot.broker.auth.audience is not set, queries carry no token");
            return brokerConnection(brokerUrl, null);
        }
        // Trimmed: a stray space would mint a token for an audience the broker does not accept.
        String audience = auth.getAudience().trim();
        PinotBrokerToken token = new PinotBrokerToken(() -> brokerCredentials.apply(audience));
        // Fails startup when no token can be had, so a wrong setup shows at deploy and not as failing queries later.
        token.start(auth.getStartupTimeout());
        brokerToken = token;
        try {
            Connection connection = brokerConnection(brokerUrl, token::authorization);
            log.info("Pinot broker authentication is on: queries carry a token for audience {}", audience);
            return connection;
        } catch (RuntimeException e) {
            // No connection to use the token: stop its refresher, or a retry would leave it running.
            token.close();
            throw e;
        }
    }

    // Stops the token's refresh thread with the context.
    @Override
    public void destroy() {
        if (brokerToken != null) {
            brokerToken.close();
        }
    }

    /** @param authorization the Authorization header value for each request, or null to send none */
    static Connection brokerConnection(String brokerUrl, Supplier<String> authorization) {
        Properties properties = new Properties();
        properties.setProperty(BROKER_LIST_PROPERTY, brokerUrl);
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
