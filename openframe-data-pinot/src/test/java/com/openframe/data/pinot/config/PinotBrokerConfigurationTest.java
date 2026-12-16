package com.openframe.data.pinot.config;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.IdTokenCredentials;
import com.google.auth.oauth2.OAuth2Credentials;
import com.sun.net.httpserver.HttpServer;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ConnectionFactory;
import org.apache.pinot.client.JsonAsyncHttpPinotClientTransport;
import org.apache.pinot.client.PinotClientTransport;
import org.apache.pinot.client.ResultSetGroup;
import org.asynchttpclient.AsyncHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class PinotBrokerConfigurationTest {

    private static final String QUERY = "SELECT COUNT(*) FROM devices";
    private static final String BROKER_RESPONSE = """
            {"resultTable":{"dataSchema":{"columnNames":["cnt"],"columnDataTypes":["LONG"]},"rows":[[7]]},"exceptions":[]}
            """;

    // One entry per request the fake broker received: the Authorization header, or null when there was none.
    private final List<String> authorizationHeaders = Collections.synchronizedList(new ArrayList<>());
    // Connections with their own transport; each owns an HTTP client and its threads until closed.
    private final List<Connection> ownTransportConnections = new ArrayList<>();
    private final PinotBrokerConfiguration config = new PinotBrokerConfiguration();
    private HttpServer broker;
    private String brokerUrl;

    @BeforeEach
    void startBroker() throws Exception {
        broker = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        broker.createContext("/query/sql", exchange -> {
            authorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getRequestBody().readAllBytes();
            byte[] body = BROKER_RESPONSE.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        broker.start();
        brokerUrl = "127.0.0.1:" + broker.getAddress().getPort();
    }

    @AfterEach
    void stopBroker() {
        ownTransportConnections.forEach(Connection::close);
        config.destroy();
        broker.stop(0);
    }

    @Test
    void brokerConnection_withAuthorization_sendsItOnEveryRequest() {
        AtomicReference<String> authorization = new AtomicReference<>("Bearer token-1");
        Connection connection = ownTransport(PinotBrokerConfiguration.brokerConnection(brokerUrl, authorization::get));

        ResultSetGroup result = connection.execute(QUERY);
        authorization.set("Bearer token-2");
        connection.execute(QUERY);

        assertThat(result.getResultSet(0).getLong(0, 0)).isEqualTo(7L);
        assertThat(authorizationHeaders).containsExactly("Bearer token-1", "Bearer token-2");
    }

    @Test
    void brokerConnection_authorizationUnavailable_failsTheQueryWithoutSendingIt() {
        Connection connection = ownTransport(PinotBrokerConfiguration.brokerConnection(brokerUrl, () -> {
            throw new IllegalStateException("token expired");
        }));

        assertThatThrownBy(() -> connection.execute(QUERY)).hasRootCauseMessage("token expired");
        assertThat(authorizationHeaders).isEmpty();
    }

    @Test
    void brokerConnection_connectionCannotBeBuilt_closesTheTransportItBuilt() throws Exception {
        AtomicReference<PinotClientTransport<?>> built = new AtomicReference<>();

        try (MockedStatic<ConnectionFactory> factory = mockStatic(ConnectionFactory.class)) {
            factory.when(() -> ConnectionFactory.fromProperties(any(Properties.class), any(PinotClientTransport.class)))
                    .thenAnswer(call -> {
                        built.set(call.getArgument(1));
                        throw new IllegalStateException("cannot connect");
                    });

            assertThatThrownBy(() -> PinotBrokerConfiguration.brokerConnection(brokerUrl, () -> "Bearer token-1"))
                    .hasMessage("cannot connect");
        }

        assertThat(httpClient(built.get()).isClosed()).isTrue();
    }

    @Test
    void brokerConnection_withoutAuthorization_sendsNoAuthorizationHeader() {
        Connection connection = PinotBrokerConfiguration.brokerConnection(brokerUrl, null);

        connection.execute(QUERY);

        assertThat(authorizationHeaders).containsExactly((String) null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void pinotBrokerConnection_audienceUnset_sendsNoAuthorizationHeader(String audience) {
        config.pinotBrokerConnection(properties(audience)).execute(QUERY);

        assertThat(authorizationHeaders).containsExactly((String) null);
    }

    @Test
    void pinotBrokerConnection_audienceSet_fetchesOneTokenAtStartupAndReusesIt() {
        CountingMetadataServer metadataServer = new CountingMetadataServer();
        List<String> audiences = new ArrayList<>();
        config.brokerCredentials = audience -> {
            audiences.add(audience);
            return metadataServer.credentials();
        };

        Connection connection = ownTransport(config.pinotBrokerConnection(properties(" pinot-dev ")));
        connection.execute(QUERY);
        connection.execute(QUERY);

        assertThat(authorizationHeaders).containsExactly("Bearer token-1", "Bearer token-1");
        assertThat(metadataServer.fetches).hasValue(1);
        // The stray spaces are gone.
        assertThat(audiences).containsExactly("pinot-dev");
    }

    @Test
    void pinotBrokerConnection_calledAgain_returnsTheSameConnectionAndKeepsItsToken() {
        CountingMetadataServer metadataServer = new CountingMetadataServer();
        config.brokerCredentials = audience -> metadataServer.credentials();

        Connection first = ownTransport(config.pinotBrokerConnection(properties("pinot-dev")));
        PinotBrokerToken token = config.brokerToken;
        Connection second = config.pinotBrokerConnection(properties("pinot-dev"));

        assertThat(second).isSameAs(first);
        assertThat(config.brokerToken).isSameAs(token);
        assertThat(token.isClosed()).isFalse();
        assertThat(metadataServer.fetches).hasValue(1);
    }

    @Test
    void destroy_stopsTheTokenRefresher() {
        config.brokerCredentials = audience -> new CountingMetadataServer().credentials();
        ownTransport(config.pinotBrokerConnection(properties("pinot-dev")));
        PinotBrokerToken token = config.brokerToken;

        config.destroy();

        assertThat(token.isClosed()).isTrue();
    }

    @Test
    void pinotBrokerConnection_connectionCannotBeBuilt_stopsTheTokenItStarted() {
        config.brokerCredentials = audience -> new CountingMetadataServer().credentials();

        try (MockedStatic<ConnectionFactory> factory = mockStatic(ConnectionFactory.class)) {
            factory.when(() -> ConnectionFactory.fromProperties(any(Properties.class), any(PinotClientTransport.class)))
                    .thenThrow(new IllegalStateException("cannot connect"));

            assertThatThrownBy(() -> config.pinotBrokerConnection(properties("pinot-dev"))).hasMessage("cannot connect");
        }

        assertThat(config.brokerToken.isClosed()).isTrue();
    }

    @Test
    void pinotBrokerConnection_afterDestroy_throwsInsteadOfReturningAConnectionWithoutARefresher() {
        config.brokerCredentials = audience -> new CountingMetadataServer().credentials();
        ownTransport(config.pinotBrokerConnection(properties("pinot-dev")));

        config.destroy();

        assertThatThrownBy(() -> config.pinotBrokerConnection(properties("pinot-dev"))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void pinotBrokerConnection_audienceSetButNoToken_failsStartupAndSendsNothing() {
        config.startupTokenTimeout = Duration.ofSeconds(1);
        config.brokerCredentials = audience -> new OAuth2Credentials() {
            @Override
            public AccessToken refreshAccessToken() throws IOException {
                throw new IOException("metadata server unreachable");
            }
        };

        assertThatThrownBy(() -> config.pinotBrokerConnection(properties("pinot-dev")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pinot.broker.auth.audience")
                .hasRootCauseMessage("metadata server unreachable");
        assertThat(authorizationHeaders).isEmpty();
    }

    // Both ways an application gets the broker connection. A connection built without the audience works on every broker
    // that does not ask for a token, so only a test on the real wiring shows that the setting is read.
    @ParameterizedTest
    @ValueSource(classes = {PinotConfig.class, PinotAuditReaderConfiguration.class})
    void applicationContext_audienceProperty_sendsTheTokenAndStopsWithTheContext(Class<?> configuration) {
        CountingMetadataServer metadataServer = new CountingMetadataServer();
        AtomicReference<PinotBrokerToken> token = new AtomicReference<>();

        contextRunner(configuration, metadataServer).withPropertyValues("pinot.broker.auth.audience=pinot-dev").run(context -> {
            assertThat(context).hasNotFailed();
            context.getBean("pinotBrokerConnection", Connection.class).execute(QUERY);
            token.set(context.getBean(PinotBrokerConfiguration.class).brokerToken);
            assertThat(token.get().isClosed()).isFalse();
        });

        assertThat(authorizationHeaders).containsExactly("Bearer token-1");
        assertThat(token.get().isClosed()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"pinot.broker.auth.audience=", "unrelated=x"})
    void applicationContext_audienceEmptyOrAbsent_fetchesNoTokenAndBuildsThePlainConnection(String property) {
        CountingMetadataServer metadataServer = new CountingMetadataServer();

        // A mock: connections without a token share the client's one static transport, and closing the context would
        // close it for every later test.
        try (MockedStatic<ConnectionFactory> factory = mockStatic(ConnectionFactory.class)) {
            factory.when(() -> ConnectionFactory.fromProperties(any(Properties.class))).thenReturn(mock(Connection.class));

            contextRunner(PinotConfig.class, metadataServer).withPropertyValues(property).run(context ->
                    assertThat(context).hasNotFailed().hasBean("pinotBrokerConnection"));

            factory.verify(() -> ConnectionFactory.fromProperties(any(Properties.class)));
        }
        assertThat(metadataServer.fetches).hasValue(0);
    }

    private ApplicationContextRunner contextRunner(Class<?> configuration, CountingMetadataServer metadataServer) {
        return new ApplicationContextRunner()
                .withBean(BeanPostProcessor.class, () -> credentialsFrom(metadataServer))
                .withUserConfiguration(configuration)
                .withPropertyValues("pinot.broker.url=" + brokerUrl, "pinot.controller.enabled=false",
                        "pinot.tables.audit-events.name=audit_events");
    }

    @Test
    void brokerIdTokenCredentials_buildsIdTokenCredentialsWithoutCallingOut() {
        assertThat(PinotBrokerConfiguration.brokerIdTokenCredentials("pinot-dev")).isInstanceOf(IdTokenCredentials.class);
    }

    @Test
    void authHeaders_sizeIsEmptyAndToString_doNotAskForTheToken() {
        AtomicInteger asked = new AtomicInteger();
        PinotBrokerAuthHeaders headers = new PinotBrokerAuthHeaders(() -> "Bearer token-" + asked.incrementAndGet());

        assertThat(headers.isEmpty()).isFalse();
        assertThat(headers.size()).isEqualTo(1);
        assertThat(headers.toString()).doesNotContain("token-");
        assertThat(asked).hasValue(0);
        assertThat(headers).containsExactly(java.util.Map.entry("Authorization", "Bearer token-1"));
    }

    private Connection ownTransport(Connection connection) {
        ownTransportConnections.add(connection);
        return connection;
    }

    private PinotProperties properties(String audience) {
        return new PinotProperties(new PinotProperties.Broker(brokerUrl, new PinotProperties.Auth(audience)), null);
    }

    /** Stands in for the metadata server: the configuration gets its credentials before it builds the connection. */
    private static BeanPostProcessor credentialsFrom(CountingMetadataServer metadataServer) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof PinotBrokerConfiguration configuration) {
                    configuration.brokerCredentials = audience -> metadataServer.credentials();
                }
                return bean;
            }
        };
    }

    /** Hands out token-1, token-2, ... one per fetch, each valid for an hour; new credentials for every fetch. */
    private static final class CountingMetadataServer {

        final AtomicInteger fetches = new AtomicInteger();

        OAuth2Credentials credentials() {
            return new OAuth2Credentials() {
                @Override
                public AccessToken refreshAccessToken() {
                    return new AccessToken("token-" + fetches.incrementAndGet(), Date.from(Instant.now().plusSeconds(3600)));
                }
            };
        }
    }

    // The transport has no accessor for its HTTP client, whose threads are what a missed close() would leak.
    private static AsyncHttpClient httpClient(PinotClientTransport<?> transport) throws ReflectiveOperationException {
        Field client = JsonAsyncHttpPinotClientTransport.class.getDeclaredField("_httpClient");
        client.setAccessible(true);
        return (AsyncHttpClient) client.get(transport);
    }
}
