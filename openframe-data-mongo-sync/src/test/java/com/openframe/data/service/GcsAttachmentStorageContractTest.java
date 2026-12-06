package com.openframe.data.service;

import com.google.cloud.NoCredentials;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

@Execution(CONCURRENT)
class GcsAttachmentStorageContractTest {

    private static final String FILE_PATH = "upload/file";
    private static final byte[] CONTENT = "sample".getBytes(UTF_8);
    private static final String JSON = "application/json";
    private static final String NOT_FOUND = """
            {"error":{"code":404,"message":"Object not found"}}
            """;
    private static final String PRECONDITION_FAILED = """
            {"error":{"code":412,"message":"Object already exists"}}
            """;
    private static final String SUCCESSFUL_COPY = """
            {"done":true,"totalBytesRewritten":"6","objectSize":"6",
             "resource":{"bucket":"bucket","name":"tenant/ticket/file","generation":"12","size":"6"}}
            """;

    private final AtomicReference<MediaRead> mediaRead = new AtomicReference<>();
    private final AtomicReference<String> deletedGeneration = new AtomicReference<>();
    private volatile long objectSize = CONTENT.length;
    private volatile byte[] media = CONTENT;
    private volatile boolean sourceMissing;
    private volatile boolean sourceMissingAtCopy;
    private HttpServer server;
    private GcsPresignedUrlService service;

    @BeforeEach
    void startStorageProvider() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handleStorageRequest);
        server.start();
        Storage storage = StorageOptions.newBuilder()
                .setHost("http://127.0.0.1:" + server.getAddress().getPort())
                .setProjectId("attachment-contract-test")
                .setCredentials(NoCredentials.getInstance())
                .build()
                .getService();
        service = new GcsPresignedUrlService("bucket", "tenant", true, storage);
    }

    @AfterEach
    void stopStorageProvider() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void requestsOnlyTheBoundedRangeFromTheVerifiedGeneration() {
        // execution
        byte[] file = service.readFile(FILE_PATH, 10L);

        // verifications
        assertThat(file).isEqualTo(CONTENT);
        assertThat(mediaRead.get().query()).contains("generation=7");
        assertThat(mediaRead.get().range()).isEqualTo("bytes=0-10");
    }

    @Test
    void rejectsMediaLargerThanTheDeclaredMetadataWithoutReadingPastTheOverflowByte() {
        // setup
        media = "longer than ten bytes".getBytes(UTF_8);

        // execution and verifications
        assertThatThrownBy(() -> service.readFile(FILE_PATH, 10L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("File exceeds the allowed size");
        assertThat(mediaRead.get().range()).isEqualTo("bytes=0-10");
    }

    @Test
    void identifiesMissingCopySource() {
        // setup
        sourceMissing = true;

        // execution and verifications
        assertThatThrownBy(() -> service.copyImmutableDownload(FILE_PATH, "ticket/file", "text/plain"))
                .isInstanceOf(GcsCopySourceNotFoundException.class)
                .hasMessage("Immutable copy source is unavailable");
    }

    @Test
    void deletesOnlyTheCreatedCopyGeneration() {
        // execution
        OptionalLong copiedGeneration = service.copyImmutableDownloadGeneration(FILE_PATH, "ticket/file", "text/plain");
        service.deleteFileGeneration("ticket/file", copiedGeneration.orElseThrow());

        // verifications
        assertThat(copiedGeneration).hasValue(12);
        assertThat(deletedGeneration.get()).contains("generation=12", "ifGenerationMatch=12");
    }

    @Test
    void identifiesSourceThatDisappearsAfterMetadataLookup() {
        sourceMissingAtCopy = true;

        assertThatThrownBy(() -> service.copyImmutableDownload(FILE_PATH, "ticket/file", "text/plain"))
                .isInstanceOf(GcsCopySourceNotFoundException.class)
                .hasMessage("Immutable copy source is unavailable");
    }

    @Test
    void identifiesLargerExistingObjectAsAnImmutableConflictWithoutReadingIt() {
        // setup
        objectSize = CONTENT.length + 1;

        // execution and verifications
        assertThatThrownBy(() -> service.writeFileIfAbsent(FILE_PATH, "text/plain", CONTENT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Immutable file already contains different bytes");
        assertThat(mediaRead.get()).isNull();
    }

    private void handleStorageRequest(HttpExchange request) throws IOException {
        if ("DELETE".equals(request.getRequestMethod())) {
            respondWithDelete(request);
            return;
        }
        if ("POST".equals(request.getRequestMethod())) {
            respondToWrite(request);
            return;
        }
        String query = request.getRequestURI().getQuery();
        if (query != null && query.contains("alt=media")) {
            respondWithMedia(request, query);
            return;
        }
        respondWithMetadata(request);
    }

    private void respondWithDelete(HttpExchange request) throws IOException {
        deletedGeneration.set(request.getRequestURI().getQuery());
        try (request) {
            request.sendResponseHeaders(204, -1);
        }
    }

    private void respondToWrite(HttpExchange request) throws IOException {
        if (request.getRequestURI().getPath().contains("/rewriteTo/")) {
            respondToRewrite(request);
            return;
        }
        respond(request, 412, JSON, PRECONDITION_FAILED.getBytes(UTF_8));
    }

    private void respondToRewrite(HttpExchange request) throws IOException {
        if (sourceMissingAtCopy) {
            respond(request, 404, JSON, NOT_FOUND.getBytes(UTF_8));
            return;
        }
        respond(request, 200, JSON, SUCCESSFUL_COPY.getBytes(UTF_8));
    }

    private void respondWithMetadata(HttpExchange request) throws IOException {
        if (sourceMissing) {
            respond(request, 404, JSON, NOT_FOUND.getBytes(UTF_8));
            return;
        }
        String metadata = """
                {"bucket":"bucket","name":"tenant/upload/file","generation":"7","size":"%d"}
                """.formatted(objectSize);
        respond(request, 200, JSON, metadata.getBytes(UTF_8));
    }

    private void respondWithMedia(HttpExchange request, String query) throws IOException {
        String range = request.getRequestHeaders().getFirst("Range");
        mediaRead.set(new MediaRead(query, range));
        if (range == null) {
            respond(request, 200, "text/plain", media);
            return;
        }
        int lastByte = Math.min(Integer.parseInt(range.substring("bytes=0-".length())), media.length - 1);
        request.getResponseHeaders().set("Content-Range", "bytes 0-" + lastByte + "/" + media.length);
        respond(request, 206, "text/plain", Arrays.copyOf(media, lastByte + 1));
    }

    private static void respond(HttpExchange request, int status, String contentType, byte[] body) throws IOException {
        request.getResponseHeaders().set("Content-Type", contentType);
        request.sendResponseHeaders(status, body.length);
        try (request) {
            request.getResponseBody().write(body);
        }
    }

    private record MediaRead(String query, String range) {
    }
}
