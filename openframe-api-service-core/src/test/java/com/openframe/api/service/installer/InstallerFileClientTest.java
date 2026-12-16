package com.openframe.api.service.installer;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InstallerFileClientTest {

    private static final String FILE_PATH = "/v0/api/assets/download";
    private static final String SIGNED_PATH = "/signed/OpenFrame-Setup.exe";
    private static final String MACHINE_ID_HEADER = "x-machine-id";
    private static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
    private static final byte[] FILE = {77, 90, 1, 2, 3};
    private static final int SMALL_LIMIT = 5;
    private static final Duration SHORT_READ_TIMEOUT = Duration.ofMillis(200);
    private static final int ANNOUNCED_LENGTH = 10;

    private final List<String> machineIds = new CopyOnWriteArrayList<>();
    private final CountDownLatch testFinished = new CountDownLatch(1);

    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        testFinished.countDown();
        server.stop(0);
    }

    @Test
    void fetch_fileServed_returnsItsBytes() {
        // setup
        serve(FILE_PATH, 200, FILE);
        InstallerFileClient client = new InstallerFileClient();

        // execution
        byte[] file = client.fetch(baseUrl + FILE_PATH + "?agent=installer&platform=windows");

        // verifications
        assertThat(file).isEqualTo(FILE);
    }

    @Test
    void fetch_anyCall_sendsARandomMachineId() {
        // setup
        serve(FILE_PATH, 200, FILE);
        InstallerFileClient client = new InstallerFileClient();
        client.fetch(baseUrl + FILE_PATH);

        // execution
        client.fetch(baseUrl + FILE_PATH);

        // verifications
        assertThat(machineIds)
                .hasSize(2)
                .doesNotHaveDuplicates()
                .allMatch(machineId -> machineId.matches(UUID_PATTERN));
    }

    @Test
    void fetch_redirectToTheSignedUrl_followsItAndReturnsTheFile() {
        // setup
        redirect(FILE_PATH, SIGNED_PATH);
        serve(SIGNED_PATH, 200, FILE);
        InstallerFileClient client = new InstallerFileClient();

        // execution
        byte[] file = client.fetch(baseUrl + FILE_PATH);

        // verifications
        assertThat(file).isEqualTo(FILE);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404, 500, 502})
    void fetch_sourceAnswersWithAnError_throwsWithTheStatus(int status) {
        // setup
        serve(FILE_PATH, status, FILE);
        InstallerFileClient client = new InstallerFileClient();
        String url = baseUrl + FILE_PATH;

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> client.fetch(url));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Installer file source answered " + status);
    }

    @Test
    void fetch_fileExactlyAtTheSizeLimit_returnsIt() {
        // setup
        serve(FILE_PATH, 200, FILE);
        InstallerFileClient client = new InstallerFileClient(SMALL_LIMIT);

        // execution
        byte[] file = client.fetch(baseUrl + FILE_PATH);

        // verifications
        assertThat(file).isEqualTo(FILE);
    }

    @Test
    void fetch_fileOneByteOverTheSizeLimit_throws() {
        // setup
        serve(FILE_PATH, 200, new byte[SMALL_LIMIT + 1]);
        InstallerFileClient client = new InstallerFileClient(SMALL_LIMIT);
        String url = baseUrl + FILE_PATH;

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> client.fetch(url));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Installer file is larger than 5 bytes");
    }

    @Test
    void fetch_sourceDoesNotAnswerInTime_throwsATimeout() {
        // setup
        hang(FILE_PATH);
        InstallerFileClient client = new InstallerFileClient(SMALL_LIMIT, SHORT_READ_TIMEOUT);
        String url = baseUrl + FILE_PATH;

        // execution
        ResourceAccessException ex = assertThrows(ResourceAccessException.class, () -> client.fetch(url));

        // verifications
        assertThat(ex).hasRootCauseInstanceOf(HttpTimeoutException.class);
    }

    @Test
    void fetch_bodyCutShort_throwsUnreadable() {
        // setup
        serveCutShort(FILE_PATH);
        InstallerFileClient client = new InstallerFileClient();
        String url = baseUrl + FILE_PATH;

        // execution
        UncheckedIOException ex = assertThrows(UncheckedIOException.class, () -> client.fetch(url));

        // verifications
        assertThat(ex).hasMessage("Installer file could not be read");
    }

    private void serveCutShort(String path) {
        server.createContext(path, exchange -> {
            exchange.sendResponseHeaders(200, ANNOUNCED_LENGTH);
            exchange.getResponseBody().write(FILE, 0, 2);
            exchange.getResponseBody().flush();
            exchange.close();
        });
    }

    private void hang(String path) {
        server.createContext(path, exchange -> {
            awaitTestFinished();
            exchange.close();
        });
    }

    private void awaitTestFinished() {
        try {
            testFinished.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void serve(String path, int status, byte[] body) {
        server.createContext(path, exchange -> {
            recordMachineId(exchange);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
    }

    private void redirect(String path, String location) {
        server.createContext(path, exchange -> {
            exchange.getResponseHeaders().add("Location", location);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
    }

    private void recordMachineId(HttpExchange exchange) {
        machineIds.add(exchange.getRequestHeaders().getFirst(MACHINE_ID_HEADER));
    }
}
