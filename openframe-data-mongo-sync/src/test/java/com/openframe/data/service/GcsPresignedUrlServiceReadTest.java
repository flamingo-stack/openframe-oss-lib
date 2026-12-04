package com.openframe.data.service;

import com.google.cloud.ReadChannel;
import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;
import com.google.cloud.storage.CopyWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Captor;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.ReadableByteChannel;
import java.time.Duration;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

@ExtendWith(MockitoExtension.class)
class GcsPresignedUrlServiceReadTest {

    private static final BlobId SENT_ID = BlobId.of("bucket", "tenant/ready/file", 9L);
    private static final BlobId TICKET_ID = BlobId.of("bucket", "tenant/ticket/file");
    private static final Map<String, String> DRAFT_ORIGIN = Map.of(
            "immutable-copy-origin-path", "tenant/draft/file", "immutable-copy-origin-generation", "7");

    @Mock
    private Storage storage;
    @Mock
    private Blob blob;
    @Mock
    private Blob ticketBlob;
    @Mock
    private ReadChannel reader;
    @Mock
    private CopyWriter copyWriter;
    @Captor
    private ArgumentCaptor<Storage.CopyRequest> copyRequestCaptor;
    @Captor
    private ArgumentCaptor<BlobInfo> blobInfoCaptor;
    @Captor
    private ArgumentCaptor<Storage.SignUrlOption[]> signOptionsCaptor;

    private GcsPresignedUrlService service;

    @BeforeEach
    void setUp() {
        service = new GcsPresignedUrlService("bucket", "tenant", true, storage);
    }

    @Test
    void rejectsOversizedObjectBeforeDownloading() {
        // setup
        when(storage.get(BlobId.of("bucket", "tenant/upload/file"))).thenReturn(blob);
        when(blob.getSize()).thenReturn(11L);

        // execution
        assertThatThrownBy(() -> service.readFile("upload/file", 10L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("File exceeds the allowed size");

        // verifications
        verify(blob, never()).reader();
    }

    @Test
    void rejectsMissingObject() {
        // setup
        when(storage.get(BlobId.of("bucket", "tenant/upload/file"))).thenReturn(null);

        // execution
        assertThatThrownBy(() -> service.readFile("upload/file", 10L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Uploaded file not found");

        // verifications
        verify(storage).get(BlobId.of("bucket", "tenant/upload/file"));
    }

    @Test
    void writesPrivateOriginalWithoutReplacingExistingFile() {
        // setup
        byte[] content = "sample".getBytes(UTF_8);

        // execution
        service.writeFileIfAbsent("ready/file", "text/plain", content);

        // verifications
        verify(storage).create(blobInfoCaptor.capture(), org.mockito.ArgumentMatchers.eq(content),
                org.mockito.ArgumentMatchers.eq(Storage.BlobTargetOption.doesNotExist()));
        assertThat(blobInfoCaptor.getValue().getBlobId()).isEqualTo(BlobId.of("bucket", "tenant/ready/file"));
        assertThat(blobInfoCaptor.getValue().getContentType()).isEqualTo("text/plain");
    }

    @Test
    void generateUploadUrl_signsContentTypeAndSizeRange() throws Exception {
        // setup
        Map<String, String> headers = Map.of("Content-Type", "text/plain", "x-goog-content-length-range", "0,10");
        when(storage.signUrl(any(BlobInfo.class), eq(15L), eq(TimeUnit.MINUTES),
                any(Storage.SignUrlOption[].class))).thenReturn(URI.create("https://storage.example/file").toURL());

        // execution
        service.generateUploadUrl("upload/file", Duration.ofMinutes(15), headers);

        // verifications
        verify(storage).signUrl(blobInfoCaptor.capture(), eq(15L), eq(TimeUnit.MINUTES), signOptionsCaptor.capture());
        assertThat(signOptionsCaptor.getValue()).usingRecursiveFieldByFieldElementComparator()
                .contains(Storage.SignUrlOption.withExtHeaders(headers));
    }

    @Test
    void copyImmutableFile_sentFile_copiesWithoutOverwriting() {
        // setup
        BlobId draftId = BlobId.of("bucket", "tenant/draft/file", 7L);
        when(storage.get(BlobId.of("bucket", "tenant/draft/file"))).thenReturn(blob);
        when(blob.getBlobId()).thenReturn(draftId);
        when(blob.getGeneration()).thenReturn(7L);
        when(blob.getName()).thenReturn(draftId.getName());
        when(storage.copy(any(Storage.CopyRequest.class))).thenReturn(copyWriter);

        // execution
        service.copyImmutableFile("draft/file", "ready/file", "text/plain");

        // verifications
        verify(storage).copy(copyRequestCaptor.capture());
        Storage.CopyRequest request = copyRequestCaptor.getValue();
        assertThat(request.getSource()).isEqualTo(draftId);
        assertThat(request.getSourceOptions()).containsExactly(Storage.BlobSourceOption.generationMatch(7L));
        assertThat(request.getTarget().getName()).isEqualTo("tenant/ready/file");
        assertThat(request.getTarget().getMetadata()).isEqualTo(DRAFT_ORIGIN);
        assertThat(request.overrideInfo()).isTrue();
        assertThat(request.getTargetOptions()).containsExactly(Storage.BlobTargetOption.doesNotExist());
        verify(copyWriter).getResult();
    }

    @Test
    void copyImmutableDownload_matchingExistingCopy_reusesAcrossDifferentSentGenerations() {
        // setup
        stubTicketCopyConflict();
        when(blob.getSize()).thenReturn(7L);
        when(ticketBlob.getCrc32c()).thenReturn("checksum");
        when(ticketBlob.getSize()).thenReturn(7L);
        when(ticketBlob.getMetadata()).thenReturn(DRAFT_ORIGIN);
        when(ticketBlob.getContentType()).thenReturn("text/plain");
        when(ticketBlob.getContentDisposition()).thenReturn("attachment");

        // execution
        OptionalLong generation = service.copyImmutableDownloadGeneration("ready/file", "ticket/file", "text/plain");

        // verifications
        assertThat(generation).isEmpty();
        verify(storage).copy(copyRequestCaptor.capture());
        Storage.CopyRequest copy = copyRequestCaptor.getValue();
        assertThat(copy.getSource()).isEqualTo(SENT_ID);
        assertThat(copy.getTarget().getBlobId()).isEqualTo(TICKET_ID);
        assertThat(copy.getTarget().getMetadata()).isEqualTo(DRAFT_ORIGIN);
        assertThat(copy.getTarget().getContentDisposition()).isEqualTo("attachment");
        verify(blob, never()).reader();
        verify(ticketBlob, never()).reader();
    }

    @Test
    void copyImmutableDownload_unrelatedTarget_failsWithoutDownloading() {
        // setup
        stubTicketCopyConflict();
        when(ticketBlob.getCrc32c()).thenReturn("different-checksum");

        // execution
        var error = assertThatThrownBy(() -> service.copyImmutableDownload("ready/file", "ticket/file", "text/plain"));

        // verifications
        error.isInstanceOf(IllegalStateException.class).hasMessage("Immutable copy target does not match the verified source");
        verify(blob, never()).reader();
        verify(ticketBlob, never()).reader();
    }

    @Test
    void signsDownloadsWithSafeOriginalFileNameAndContentType() throws Exception {
        // setup
        when(storage.signUrl(any(BlobInfo.class), eq(15L), eq(java.util.concurrent.TimeUnit.MINUTES),
                any(Storage.SignUrlOption[].class))).thenReturn(java.net.URI.create("https://storage.example/file").toURL());

        // execution
        String result = service.generateDownloadUrl("ready/file", java.time.Duration.ofMinutes(15),
                "résumé report.txt", "text/plain");

        // verifications
        assertThat(result).isEqualTo("https://storage.example/file");
        verify(storage).signUrl(blobInfoCaptor.capture(), eq(15L), eq(java.util.concurrent.TimeUnit.MINUTES), signOptionsCaptor.capture());
        assertThat(blobInfoCaptor.getValue().getName()).isEqualTo("tenant/ready/file");
        assertThat(signOptionsCaptor.getValue()).usingRecursiveFieldByFieldElementComparator().contains(
                Storage.SignUrlOption.withQueryParams(java.util.Map.of(
                        "response-content-disposition", "attachment; filename*=UTF-8''r%C3%A9sum%C3%A9%20report.txt",
                        "response-content-type", "text/plain")));
    }

    @Test
    void signsPreviewsWithInlineDispositionAndExplicitContentType() throws Exception {
        // setup
        var previewUrl = URI.create("https://storage.example/preview").toURL();
        when(storage.signUrl(any(BlobInfo.class), eq(15L), eq(TimeUnit.MINUTES),
                any(Storage.SignUrlOption[].class))).thenReturn(previewUrl);

        // execution
        String result = service.generatePreviewUrl("ready/file", Duration.ofMinutes(15),
                "agent log*.csv", "text/plain; charset=utf-8");

        // verifications
        assertThat(result).isEqualTo(previewUrl.toString());
        verify(storage).signUrl(blobInfoCaptor.capture(), eq(15L), eq(TimeUnit.MINUTES),
                signOptionsCaptor.capture());
        assertThat(blobInfoCaptor.getValue().getName()).isEqualTo("tenant/ready/file");
        assertThat(signOptionsCaptor.getValue()).usingRecursiveFieldByFieldElementComparator().contains(
                Storage.SignUrlOption.withQueryParams(Map.of(
                        "response-content-disposition", "inline; filename*=UTF-8''agent%20log%2A.csv",
                        "response-content-type", "text/plain; charset=utf-8")));
    }

    @Test
    void acceptsRetryOnlyWhenImmutableBytesMatch() throws IOException {
        // setup
        byte[] content = "sample".getBytes(UTF_8);
        when(storage.create(any(BlobInfo.class), eq(content), any(Storage.BlobTargetOption[].class)))
                .thenThrow(new com.google.cloud.storage.StorageException(412, "already exists"));
        when(storage.get(BlobId.of("bucket", "tenant/ready/file"))).thenReturn(blob);
        when(blob.getSize()).thenReturn(6L);
        stubReadContent(content);

        // execution
        service.writeFileIfAbsent("ready/file", "text/plain", content);

        // verifications
        verify(reader).close();
    }

    @Test
    void rejectsReplacingExistingImmutableBytes() throws IOException {
        // setup
        byte[] content = "sample".getBytes(UTF_8);
        when(storage.create(any(BlobInfo.class), eq(content), any(Storage.BlobTargetOption[].class)))
                .thenThrow(new com.google.cloud.storage.StorageException(412, "already exists"));
        when(storage.get(BlobId.of("bucket", "tenant/ready/file"))).thenReturn(blob);
        when(blob.getSize()).thenReturn(6L);
        stubReadContent("edited".getBytes(UTF_8));

        // execution
        assertThatThrownBy(() -> service.writeFileIfAbsent("ready/file", "text/plain", content))
                .isInstanceOf(IllegalStateException.class).hasMessage("Immutable file already contains different bytes");

        // verifications
        verify(reader).close();
    }

    @Test
    void reportsMissingRecoveryObject() {
        // setup
        when(storage.get(BlobId.of("bucket", "tenant/ready/file"))).thenReturn(null);

        // execution
        boolean result = service.fileExists("ready/file");

        // verifications
        assertThat(result).isFalse();
    }

    private void stubReadContent(byte[] content) throws IOException {
        ReadableByteChannel contents = Channels.newChannel(new ByteArrayInputStream(content));
        when(blob.reader()).thenReturn(reader);
        when(reader.read(any(ByteBuffer.class))).thenAnswer(call -> contents.read(call.getArgument(0)));
    }

    private void stubTicketCopyConflict() {
        BlobId unversionedSentId = BlobId.of("bucket", "tenant/ready/file");
        when(storage.get(unversionedSentId)).thenReturn(blob);
        when(blob.getGeneration()).thenReturn(9L);
        when(blob.getBlobId()).thenReturn(SENT_ID);
        when(blob.getMetadata()).thenReturn(DRAFT_ORIGIN);
        when(blob.getCrc32c()).thenReturn("checksum");
        when(storage.copy(any(Storage.CopyRequest.class))).thenThrow(new StorageException(412, "Target exists"));
        when(storage.get(TICKET_ID)).thenReturn(ticketBlob);
    }
}
