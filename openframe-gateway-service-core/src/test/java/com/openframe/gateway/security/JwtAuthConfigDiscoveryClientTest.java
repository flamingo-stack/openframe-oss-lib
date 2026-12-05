package com.openframe.gateway.security;

import io.netty.channel.ConnectTimeoutException;
import io.netty.handler.timeout.ReadTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;

import javax.net.ssl.SSLHandshakeException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.net.URI;
import java.nio.channels.ClosedChannelException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The discovery/JWKS client must survive a pooled connection that the load balancer already closed
 * (CU-17tkuw6c1wh): before this, one "Connection reset by peer" locked a tenant's tokens out for 30 s.
 */
class JwtAuthConfigDiscoveryClientTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final URI URL = URI.create("http://issuer.example/sas/t/.well-known/openid-configuration");

    private ServerSocket server;

    @AfterEach
    void tearDown() throws IOException {
        if (server != null) {
            server.close();
        }
    }

    @Test
    void resetConnection_isRetriedOnce() {
        AtomicInteger calls = new AtomicInteger();
        ExchangeFunction next = request -> calls.incrementAndGet() == 1
                ? Mono.error(requestFailure(new SocketException("Connection reset")))
                : Mono.just(ClientResponse.create(HttpStatus.OK).build());

        ClientResponse response = JwtAuthConfig.retryOnceOnBrokenConnection().filter(get(), next).block(TIMEOUT);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK);
        assertThat(calls).hasValue(2);
    }

    @Test
    void connectionClosedBeforeResponse_isRetriedOnce() {
        AtomicInteger calls = new AtomicInteger();
        ExchangeFunction next = request -> calls.incrementAndGet() == 1
                ? Mono.error(requestFailure(new ClosedChannelException()))
                : Mono.just(ClientResponse.create(HttpStatus.OK).build());

        JwtAuthConfig.retryOnceOnBrokenConnection().filter(get(), next).block(TIMEOUT);

        assertThat(calls).hasValue(2);
    }

    @Test
    void secondBrokenConnection_fails() {
        AtomicInteger calls = new AtomicInteger();
        ExchangeFunction next = request -> {
            calls.incrementAndGet();
            return Mono.error(requestFailure(new SocketException("Connection reset")));
        };

        assertThatThrownBy(() -> JwtAuthConfig.retryOnceOnBrokenConnection().filter(get(), next).block(TIMEOUT))
                .hasRootCauseInstanceOf(SocketException.class);
        assertThat(calls).hasValue(2);
    }

    @Test
    void tlsHandshakeFailure_isNotRetried() {
        assertSingleExchange(new SSLHandshakeException("PKIX path building failed"));
    }

    @Test
    void unknownHost_isNotRetried() {
        assertSingleExchange(new UnknownHostException("issuer.example"));
    }

    private static void assertSingleExchange(Throwable cause) {
        AtomicInteger calls = new AtomicInteger();
        ExchangeFunction next = request -> {
            calls.incrementAndGet();
            return Mono.error(requestFailure(cause));
        };

        assertThatThrownBy(() -> JwtAuthConfig.retryOnceOnBrokenConnection().filter(get(), next).block(TIMEOUT))
                .hasRootCauseInstanceOf(cause.getClass());
        assertThat(calls).hasValue(1);
    }

    @Test
    void connectFailureAndTimeouts_areNotRetried() {
        assertThat(JwtAuthConfig.isBrokenConnection(requestFailure(new ConnectException("Connection refused")))).isFalse();
        assertThat(JwtAuthConfig.isBrokenConnection(requestFailure(new NoRouteToHostException("No route to host")))).isFalse();
        assertThat(JwtAuthConfig.isBrokenConnection(requestFailure(new UnknownHostException("issuer.example")))).isFalse();
        assertThat(JwtAuthConfig.isBrokenConnection(requestFailure(new SSLHandshakeException("handshake failed")))).isFalse();
        assertThat(JwtAuthConfig.isBrokenConnection(requestFailure(new IOException("some other I/O error")))).isFalse();
        assertThat(JwtAuthConfig.isBrokenConnection(requestFailure(new ConnectTimeoutException("connection timed out")))).isFalse();
        assertThat(JwtAuthConfig.isBrokenConnection(requestFailure(ReadTimeoutException.INSTANCE))).isFalse();
        assertThat(JwtAuthConfig.isBrokenConnection(new IllegalStateException("boom"))).isFalse();
    }

    @Test
    void brokenConnectionFailures_areRecognised() {
        assertThat(JwtAuthConfig.isBrokenConnection(requestFailure(new SocketException("Connection reset")))).isTrue();
        assertThat(JwtAuthConfig.isBrokenConnection(requestFailure(new ClosedChannelException()))).isTrue();
    }

    /**
     * End to end over a real socket: the first connection is reset right after the request arrives,
     * as the load balancer does to a connection it already dropped; the retry gets the document.
     */
    @Test
    void discoveryClient_recoversFromResetOverRealSocket() throws Exception {
        server = new ServerSocket();
        server.bind(new InetSocketAddress("127.0.0.1", 0));
        AtomicInteger connections = new AtomicInteger();
        Thread acceptor = new Thread(() -> serve(connections));
        acceptor.setDaemon(true);
        acceptor.start();

        String body = discoveryClient().get()
                .uri("http://127.0.0.1:" + server.getLocalPort() + "/sas/t/.well-known/openid-configuration")
                .retrieve()
                .bodyToMono(String.class)
                .block(TIMEOUT);

        assertThat(body).isEqualTo("{\"ok\":true}");
        assertThat(connections).hasValue(2);
    }

    private void serve(AtomicInteger connections) {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                readRequestHead(socket.getInputStream());
                if (connections.incrementAndGet() == 1) {
                    socket.setSoLinger(true, 0);
                    continue;
                }
                byte[] payload = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                OutputStream out = socket.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: "
                        + payload.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(payload);
                out.flush();
            } catch (IOException e) {
                return;
            }
        }
    }

    private static void readRequestHead(InputStream in) throws IOException {
        int matched = 0;
        byte[] end = {'\r', '\n', '\r', '\n'};
        int b;
        while (matched < end.length && (b = in.read()) != -1) {
            matched = b == end[matched] ? matched + 1 : (b == end[0] ? 1 : 0);
        }
    }

    private static WebClient discoveryClient() {
        JwtAuthConfig config = new JwtAuthConfig();
        ReflectionTestUtils.setField(config, "discoveryConnectTimeout", Duration.ofSeconds(1));
        ReflectionTestUtils.setField(config, "discoveryResponseTimeout", Duration.ofSeconds(2));
        ReflectionTestUtils.setField(config, "discoveryMaxIdleTime", Duration.ofSeconds(60));
        ReflectionTestUtils.setField(config, "discoveryMaxLifeTime", Duration.ofMinutes(5));
        return config.discoveryWebClient();
    }

    private static ClientRequest get() {
        return ClientRequest.create(HttpMethod.GET, URL).build();
    }

    private static WebClientRequestException requestFailure(Throwable cause) {
        return new WebClientRequestException(cause, HttpMethod.GET, URL, new HttpHeaders());
    }
}
