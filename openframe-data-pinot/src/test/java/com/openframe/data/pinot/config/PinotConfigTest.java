package com.openframe.data.pinot.config;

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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PinotConfigTest {

    private static final String QUERY = "SELECT COUNT(*) FROM devices";
    private static final String BROKER_RESPONSE = """
            {"resultTable":{"dataSchema":{"columnNames":["cnt"],"columnDataTypes":["LONG"]},"rows":[[7]]},"exceptions":[]}
            """;

    // One entry per request the fake broker received: the Authorization header, or null when there was none.
    private final List<String> authorizationHeaders = Collections.synchronizedList(new ArrayList<>());
    // Connections with their own transport; each owns an HTTP client and its threads until closed.
    private final List<Connection> ownTransportConnections = new ArrayList<>();
    private final PinotConfig config = new PinotConfig();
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
        setField(config, "brokerUrl", brokerUrl);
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
        Connection connection = ownTransport(PinotConfig.brokerConnection(brokerUrl, authorization::get));

        ResultSetGroup result = connection.execute(QUERY);
        authorization.set("Bearer token-2");
        connection.execute(QUERY);

        assertThat(result.getResultSet(0).getLong(0, 0)).isEqualTo(7L);
        assertThat(authorizationHeaders).containsExactly("Bearer token-1", "Bearer token-2");
    }

    @Test
    void brokerConnection_authorizationUnavailable_failsTheQueryWithoutSendingIt() {
        Connection connection = ownTransport(PinotConfig.brokerConnection(brokerUrl, () -> {
            throw new IllegalStateException("token expired");
        }));

        assertThatThrownBy(() -> connection.execute(QUERY)).hasRootCauseMessage("token expired");
        assertThat(authorizationHeaders).isEmpty();
    }

    @Test
    void brokerConnection_withoutAuthorization_sendsNoAuthorizationHeader() {
        Connection connection = PinotConfig.brokerConnection(brokerUrl, null);

        connection.execute(QUERY);

        assertThat(authorizationHeaders).containsExactly((String) null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void pinotBrokerConnection_audienceUnset_sendsNoAuthorizationHeader(String audience) throws Exception {
        setField(config, "brokerAuthAudience", audience);

        config.pinotBrokerConnection().execute(QUERY);

        assertThat(authorizationHeaders).containsExactly((String) null);
    }

    @Test
    void pinotBrokerConnection_audienceSet_fetchesOneTokenAtStartupAndReusesIt() throws Exception {
        CountingMetadataServer metadataServer = new CountingMetadataServer();
        List<String> audiences = new ArrayList<>();
        setField(config, "brokerAuthAudience", " pinot-dev ");
        config.brokerCredentials = audience -> {
            audiences.add(audience);
            return metadataServer.credentials();
        };

        Connection connection = ownTransport(config.pinotBrokerConnection());
        connection.execute(QUERY);
        connection.execute(QUERY);

        assertThat(authorizationHeaders).containsExactly("Bearer token-1", "Bearer token-1");
        assertThat(metadataServer.fetches).hasValue(1);
        // The stray spaces are gone.
        assertThat(audiences).containsExactly("pinot-dev");
    }

    @Test
    void pinotBrokerConnection_calledAgain_returnsTheSameConnectionAndKeepsItsToken() throws Exception {
        CountingMetadataServer metadataServer = new CountingMetadataServer();
        setField(config, "brokerAuthAudience", "pinot-dev");
        config.brokerCredentials = audience -> metadataServer.credentials();

        Connection first = ownTransport(config.pinotBrokerConnection());
        PinotBrokerToken token = config.brokerToken;
        Connection second = config.pinotBrokerConnection();

        assertThat(second).isSameAs(first);
        assertThat(config.brokerToken).isSameAs(token);
        assertThat(token.isClosed()).isFalse();
        assertThat(metadataServer.fetches).hasValue(1);
    }

    @Test
    void destroy_stopsTheTokenRefresher() throws Exception {
        setField(config, "brokerAuthAudience", "pinot-dev");
        config.brokerCredentials = audience -> new CountingMetadataServer().credentials();
        ownTransport(config.pinotBrokerConnection());
        PinotBrokerToken token = config.brokerToken;

        config.destroy();

        assertThat(token.isClosed()).isTrue();
    }

    @Test
    void pinotBrokerConnection_connectionCannotBeBuilt_stopsTheTokenItStarted() throws Exception {
        setField(config, "brokerAuthAudience", "pinot-dev");
        setField(config, "brokerUrl", null);
        config.brokerCredentials = audience -> new CountingMetadataServer().credentials();

        assertThatThrownBy(config::pinotBrokerConnection).isInstanceOf(RuntimeException.class);

        assertThat(config.brokerToken.isClosed()).isTrue();
    }

    @Test
    void pinotBrokerConnection_afterDestroy_throwsInsteadOfReturningAConnectionWithoutARefresher() throws Exception {
        setField(config, "brokerAuthAudience", "pinot-dev");
        config.brokerCredentials = audience -> new CountingMetadataServer().credentials();
        ownTransport(config.pinotBrokerConnection());

        config.destroy();

        assertThatThrownBy(config::pinotBrokerConnection).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void pinotBrokerConnection_audienceSetButNoToken_failsStartupAndSendsNothing() throws Exception {
        setField(config, "brokerAuthAudience", "pinot-dev");
        config.startupTokenTimeout = Duration.ofSeconds(1);
        config.brokerCredentials = audience -> new OAuth2Credentials() {
            @Override
            public AccessToken refreshAccessToken() throws IOException {
                throw new IOException("metadata server unreachable");
            }
        };

        assertThatThrownBy(config::pinotBrokerConnection)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pinot.broker.auth.audience")
                .hasRootCauseMessage("metadata server unreachable");
        assertThat(authorizationHeaders).isEmpty();
    }

    @Test
    void brokerIdTokenCredentials_buildsIdTokenCredentialsWithoutCallingOut() {
        assertThat(PinotConfig.brokerIdTokenCredentials("pinot-dev")).isInstanceOf(IdTokenCredentials.class);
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

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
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
}
