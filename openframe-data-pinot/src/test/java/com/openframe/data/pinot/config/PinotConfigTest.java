package com.openframe.data.pinot.config;

import com.google.auth.Credentials;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.IdTokenCredentials;
import com.google.auth.oauth2.OAuth2Credentials;
import com.sun.net.httpserver.HttpServer;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ResultSetGroup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class PinotConfigTest {

    private static final String QUERY = "SELECT COUNT(*) FROM devices";
    private static final String BROKER_RESPONSE = """
            {"resultTable":{"dataSchema":{"columnNames":["cnt"],"columnDataTypes":["LONG"]},"rows":[[7]]},"exceptions":[]}
            """;

    // One entry per request the fake broker received: the Authorization header, or null when there was none.
    private final List<String> authorizationHeaders = Collections.synchronizedList(new ArrayList<>());
    // Connections with their own transport; each owns an HTTP client and its threads until closed.
    private final List<Connection> ownTransportConnections = new ArrayList<>();
    private HttpServer broker;
    private String brokerUrl;

    @BeforeEach
    void startBroker() throws IOException {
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
        broker.stop(0);
    }

    @Test
    void brokerConnection_withCredentials_sendsTheTokenAsBearer() {
        Connection connection = authenticatedConnection(new CountingCredentials());

        ResultSetGroup result = connection.execute(QUERY);

        assertThat(result.getResultSet(0).getLong(0, 0)).isEqualTo(7L);
        assertThat(authorizationHeaders).containsExactly("Bearer token-1");
    }

    @Test
    void brokerConnection_tokenStillValid_reusesIt() {
        Connection connection = authenticatedConnection(new CountingCredentials());

        connection.execute(QUERY);
        connection.execute(QUERY);

        assertThat(authorizationHeaders).containsExactly("Bearer token-1", "Bearer token-1");
    }

    @Test
    void brokerConnection_afterRefresh_sendsTheNewToken() throws IOException {
        CountingCredentials credentials = new CountingCredentials();
        Connection connection = authenticatedConnection(credentials);

        connection.execute(QUERY);
        credentials.refresh();
        connection.execute(QUERY);

        assertThat(authorizationHeaders).containsExactly("Bearer token-1", "Bearer token-2");
    }

    @Test
    void brokerConnection_withoutCredentials_sendsNoAuthorizationHeader() {
        Connection connection = PinotConfig.brokerConnection(brokerUrl, null);

        connection.execute(QUERY);

        assertThat(authorizationHeaders).containsExactly((String) null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void pinotBrokerConnection_audienceUnset_sendsNoAuthorizationHeader(String audience) throws Exception {
        PinotConfig config = new PinotConfig();
        setField(config, "brokerUrl", brokerUrl);
        setField(config, "brokerAuthAudience", audience);

        config.pinotBrokerConnection().execute(QUERY);

        assertThat(authorizationHeaders).containsExactly((String) null);
    }

    @Test
    void brokerIdTokenCredentials_buildsIdTokenCredentialsWithoutCallingOut() {
        assertThat(PinotConfig.brokerIdTokenCredentials("pinot-dev")).isInstanceOf(IdTokenCredentials.class);
    }

    @Test
    void pinotBrokerConnection_audienceWithStraySpaces_mintsForTheTrimmedAudience() throws Exception {
        PinotConfig config = new PinotConfig();
        setField(config, "brokerUrl", brokerUrl);
        setField(config, "brokerAuthAudience", " pinot-dev ");

        try (MockedStatic<PinotConfig> pinotConfig = mockStatic(PinotConfig.class, CALLS_REAL_METHODS)) {
            pinotConfig.when(() -> PinotConfig.brokerIdTokenCredentials("pinot-dev")).thenReturn(new CountingCredentials());

            ownTransportConnections.add(config.pinotBrokerConnection());
        }

        ownTransportConnections.get(0).execute(QUERY);
        assertThat(authorizationHeaders).containsExactly("Bearer token-1");
    }

    @Test
    void pinotBrokerConnection_audienceSetButNoToken_failsAtStartup() throws Exception {
        PinotConfig config = new PinotConfig();
        setField(config, "brokerUrl", brokerUrl);
        setField(config, "brokerAuthAudience", "pinot-dev");

        try (MockedStatic<PinotConfig> pinotConfig = mockStatic(PinotConfig.class, CALLS_REAL_METHODS)) {
            pinotConfig.when(() -> PinotConfig.brokerIdTokenCredentials("pinot-dev")).thenReturn(new FailingCredentials());

            assertThatThrownBy(config::pinotBrokerConnection)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("pinot.broker.auth.audience")
                    .hasRootCauseMessage("metadata server unreachable");
        }
        assertThat(authorizationHeaders).isEmpty();
    }

    @Test
    void requireToken_tokenAvailable_fetchesItOnce() {
        CountingCredentials credentials = new CountingCredentials();

        PinotConfig.requireToken(credentials, Duration.ofSeconds(5));

        assertThat(credentials.refreshes).hasValue(1);
    }

    @Test
    void requireToken_noAnswerInTime_failsWithTheTimeout() {
        CountDownLatch release = new CountDownLatch(1);
        OAuth2Credentials hanging = new OAuth2Credentials() {
            @Override
            public AccessToken refreshAccessToken() throws IOException {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IOException("released");
            }
        };

        try {
            assertThatThrownBy(() -> PinotConfig.requireToken(hanging, Duration.ofMillis(200)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no answer within 200 ms");
        } finally {
            release.countDown();
        }
    }

    @Test
    void authHeaders_sizeAndIsEmpty_doNotTouchTheCredentials() {
        CountingCredentials credentials = new CountingCredentials();
        PinotBrokerAuthHeaders headers = new PinotBrokerAuthHeaders(credentials);

        assertThat(headers.isEmpty()).isFalse();
        assertThat(headers.size()).isEqualTo(1);
        assertThat(credentials.refreshes).hasValue(0);
    }

    @Test
    void authHeaders_credentialsWithoutAuthorization_throwInsteadOfSendingNothing() {
        Credentials noMetadata = mock(Credentials.class);

        assertThatThrownBy(() -> new PinotBrokerAuthHeaders(noMetadata).forEach((name, value) -> { }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no Authorization header");
    }

    @Test
    void authHeaders_toString_doesNotPrintTheToken() {
        assertThat(new PinotBrokerAuthHeaders(new CountingCredentials()).toString()).doesNotContain("token-");
    }

    // The connection without credentials is not tracked: it uses Pinot's shared default transport, which must stay open.
    private Connection authenticatedConnection(OAuth2Credentials credentials) {
        Connection connection = PinotConfig.brokerConnection(brokerUrl, credentials);
        ownTransportConnections.add(connection);
        return connection;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /** Hands out token-1, token-2, ... one per refresh, each valid for an hour. */
    private static final class CountingCredentials extends OAuth2Credentials {

        private final AtomicInteger refreshes = new AtomicInteger();

        @Override
        public AccessToken refreshAccessToken() {
            return new AccessToken("token-" + refreshes.incrementAndGet(), Date.from(Instant.now().plusSeconds(3600)));
        }
    }

    private static final class FailingCredentials extends OAuth2Credentials {

        @Override
        public AccessToken refreshAccessToken() throws IOException {
            throw new IOException("metadata server unreachable");
        }
    }
}
