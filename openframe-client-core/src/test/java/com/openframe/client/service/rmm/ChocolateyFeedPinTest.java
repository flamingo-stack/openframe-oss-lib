package com.openframe.client.service.rmm;

import com.openframe.data.config.PackageManagerProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChocolateyFeedPinTest {

    private static final String SHA_280 = "ee434a25ee80c3f1a1e1d3c2b4a5968778695a4b3c2d1e0f9a8b7c6d5e4f3a2b";
    private static final String SHA_290 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String CATALOG_280 = """
            {"source":"x","packages":[
              {"id":"7zip","version":"26.6.0","reason":"curated","sha256":"320c"},
              {"id":"chocolatey","version":"2.8.0","reason":"curated","file":"chocolatey.2.8.0.nupkg",
               "sha256":"%s"}]}
            """.formatted(SHA_280);
    private static final String CATALOG_290 = """
            {"packages":[{"id":"chocolatey","version":"2.9.0","reason":"curated","sha256":"%s"}]}
            """.formatted(SHA_290);
    private static final Instant START = Instant.parse("2026-12-11T10:00:00Z");

    private final AtomicInteger catalogRequests = new AtomicInteger();
    private volatile int status = 200;
    private volatile String body = CATALOG_280;

    private HttpServer feed;
    private String feedUrl;
    private Clock clock;
    private ChocolateyFeedPin pin;

    @BeforeEach
    void setUp() throws IOException {
        InetSocketAddress anyLocalPort = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
        feed = HttpServer.create(anyLocalPort, 0);
        feed.createContext("/choco/catalog.json", this::serveCatalog);
        feed.start();
        feedUrl = "http://127.0.0.1:" + feed.getAddress().getPort() + "/choco/index.json";
        PackageManagerProperties properties = new PackageManagerProperties();
        properties.getChoco().setFeedUrl(feedUrl);
        clock = mock(Clock.class);
        when(clock.instant()).thenReturn(START);
        pin = new ChocolateyFeedPin(properties, clock);
    }

    @AfterEach
    void tearDown() {
        feed.stop(0);
    }

    @Test
    void isAvailable_catalogWithChocolatey_scriptArgsAreFeedUrlVersionSha256() {
        // execution
        boolean available = pin.isAvailable();

        // verifications
        assertThat(available).isTrue();
        assertThat(pin.scriptArgs()).containsExactly(feedUrl, "2.8.0", SHA_280);
    }

    @Test
    void isAvailable_chocolateyIdInOtherLetterCase_found() {
        // setup
        body = CATALOG_290.replace("\"chocolatey\"", "\"Chocolatey\"");

        // execution
        boolean available = pin.isAvailable();

        // verifications
        assertThat(available).isTrue();
        assertThat(pin.scriptArgs()).containsExactly(feedUrl, "2.9.0", SHA_290);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"packages\":[{\"id\":\"7zip\",\"version\":\"26.6.0\",\"sha256\":\"320c\"}]}",
            "{\"packages\":[{\"id\":\"chocolatey\",\"version\":\"2.8.0\"}]}",
            "{\"packages\":[{\"id\":\"chocolatey\",\"version\":\" \",\"sha256\":\"ee43\"}]}",
            "{\"packages\":[]}"})
    void isAvailable_noChocolateyWithVersionAndSha256_false(String catalog) {
        // setup
        body = catalog;

        // execution
        boolean available = pin.isAvailable();

        // verifications
        assertThat(available).isFalse();
    }

    @Test
    void isAvailable_feedAnswersNotFound_false() {
        // setup
        status = 404;

        // execution
        boolean available = pin.isAvailable();

        // verifications
        assertThat(available).isFalse();
    }

    @Test
    void isAvailable_feedServesMalformedJson_false() {
        // setup
        body = "{\"packages\":[";

        // execution
        boolean available = pin.isAvailable();

        // verifications
        assertThat(available).isFalse();
    }

    @Test
    void isAvailable_calledAgainWithinTenMinutes_catalogFetchedOnce() {
        // setup
        pin.isAvailable();
        when(clock.instant()).thenReturn(START.plus(Duration.ofMinutes(9)));
        body = CATALOG_290;

        // execution
        pin.isAvailable();

        // verifications
        assertThat(catalogRequests.get()).isEqualTo(1);
        assertThat(pin.scriptArgs()).containsExactly(feedUrl, "2.8.0", SHA_280);
    }

    @Test
    void isAvailable_tenMinutesAfterTheLastFetch_newVersionTaken() {
        // setup
        pin.isAvailable();
        when(clock.instant()).thenReturn(START.plus(Duration.ofMinutes(10)));
        body = CATALOG_290;

        // execution
        pin.isAvailable();

        // verifications
        assertThat(catalogRequests.get()).isEqualTo(2);
        assertThat(pin.scriptArgs()).containsExactly(feedUrl, "2.9.0", SHA_290);
    }

    @Test
    void isAvailable_feedFailsAfterAVersionWasRead_lastVersionKept() {
        // setup
        pin.isAvailable();
        when(clock.instant()).thenReturn(START.plus(Duration.ofMinutes(10)));
        status = 503;

        // execution
        boolean available = pin.isAvailable();

        // verifications
        assertThat(available).isTrue();
        assertThat(pin.scriptArgs()).containsExactly(feedUrl, "2.8.0", SHA_280);
    }

    @Test
    void isAvailable_feedFailedWithinTenMinutes_notAskedAgain() {
        // setup
        status = 503;
        pin.isAvailable();
        when(clock.instant()).thenReturn(START.plus(Duration.ofMinutes(5)));
        status = 200;

        // execution
        boolean available = pin.isAvailable();

        // verifications
        assertThat(available).isFalse();
        assertThat(catalogRequests.get()).isEqualTo(1);
    }

    @Test
    void scriptArgs_noVersionReadYet_throwsIllegalState() {
        // execution & verifications
        assertThatThrownBy(pin::scriptArgs).isInstanceOf(IllegalStateException.class);
    }

    private void serveCatalog(HttpExchange exchange) throws IOException {
        catalogRequests.incrementAndGet();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
