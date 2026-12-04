package com.openframe.data.service;

import com.google.cloud.ReadChannel;
import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.HttpMethod;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;
import com.google.cloud.storage.StorageOptions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.channels.Channels;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Signs GCS file URLs and protects attachment contents with bounded reads and immutable copies.
 */
@Service
@Slf4j
@ConditionalOnProperty(name = "storage.s3.disabled", havingValue = "false")
public class GcsPresignedUrlService {

    public static final String CONTENT_LENGTH_RANGE_HEADER = "x-goog-content-length-range";
    private static final String INLINE_DISPOSITION = "inline";
    private static final String ATTACHMENT_DISPOSITION = "attachment";
    private static final String ENCODED_FILE_NAME_PARAMETER = "; filename*=UTF-8''";
    private static final String RESPONSE_CONTENT_DISPOSITION = "response-content-disposition";
    private static final String RESPONSE_CONTENT_TYPE = "response-content-type";
    private static final String COPY_ORIGIN_PATH = "immutable-copy-origin-path";
    private static final String COPY_ORIGIN_GENERATION = "immutable-copy-origin-generation";
    private static final String FILE_EXCEEDS_SIZE_LIMIT = "File exceeds the allowed size";
    private static final String IMMUTABLE_FILE_CONFLICT = "Immutable file already contains different bytes";
    private static final int NOT_FOUND = 404;
    private static final int PRECONDITION_FAILED = 412;

    private final Storage storage;
    private final String bucketName;
    private final String prefix;
    private final boolean prefixEnabled;

    @Autowired
    public GcsPresignedUrlService(
            @Value("${storage.s3.bucket}") String bucketName,
            @Value("${storage.s3.prefix:}") String prefix,
            @Value("${storage.s3.prefix-enabled:false}") boolean prefixEnabled) {
        this(bucketName, prefix, prefixEnabled, StorageOptions.getDefaultInstance().getService());
    }

    GcsPresignedUrlService(String bucketName, String prefix, boolean prefixEnabled, Storage storage) {
        this.bucketName = bucketName;
        this.prefix = prefix;
        this.prefixEnabled = prefixEnabled;
        this.storage = storage;
        log.info("GcsPresignedUrlService initialized for bucket: {}, prefix: '{}', prefixEnabled: {}",
                bucketName, prefix, prefixEnabled);
    }

    public String generateUploadUrl(String path, String contentType, Duration expiration) {
        String fullPath = withPrefix(path);
        BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, fullPath)
                .setContentType(contentType)
                .build();

        String url = storage.signUrl(
                blobInfo,
                expiration.toMinutes(),
                TimeUnit.MINUTES,
                Storage.SignUrlOption.httpMethod(HttpMethod.PUT),
                Storage.SignUrlOption.withContentType(),
                Storage.SignUrlOption.withV4Signature()
        ).toString();

        log.debug("Generated upload URL for path: {}", fullPath);
        return url;
    }

    public String generateUploadUrl(String path, String contentType, Duration expiration, long maxSizeBytes) {
        String fullPath = withPrefix(path);
        BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, fullPath)
                .setContentType(contentType)
                .build();

        String url = storage.signUrl(
                blobInfo,
                expiration.toMinutes(),
                TimeUnit.MINUTES,
                Storage.SignUrlOption.httpMethod(HttpMethod.PUT),
                Storage.SignUrlOption.withContentType(),
                Storage.SignUrlOption.withExtHeaders(Map.of(CONTENT_LENGTH_RANGE_HEADER, contentLengthRange(maxSizeBytes))),
                Storage.SignUrlOption.withV4Signature()
        ).toString();

        log.debug("Generated size-capped upload URL for path: {} (max {} bytes)", fullPath, maxSizeBytes);
        return url;
    }

    public static String contentLengthRange(long maxSizeBytes) {
        return "0," + maxSizeBytes;
    }

    public String generateUploadUrl(String path, Duration expiration, Map<String, String> signedHeaders) {
        BlobInfo blob = BlobInfo.newBuilder(bucketName, withPrefix(path)).build();
        return storage.signUrl(blob, expiration.toMinutes(), TimeUnit.MINUTES,
                Storage.SignUrlOption.httpMethod(HttpMethod.PUT),
                Storage.SignUrlOption.withExtHeaders(signedHeaders),
                Storage.SignUrlOption.withV4Signature()).toString();
    }

    public String generateDownloadUrl(String path, Duration expiration) {
        String fullPath = withPrefix(path);
        BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, fullPath).build();

        String url = storage.signUrl(
                blobInfo,
                expiration.toMinutes(),
                TimeUnit.MINUTES,
                Storage.SignUrlOption.httpMethod(HttpMethod.GET),
                Storage.SignUrlOption.withV4Signature()
        ).toString();

        log.debug("Generated download URL for path: {}", fullPath);
        return url;
    }

    public String generateDownloadUrl(String path, Duration expiration, String fileName, String contentType) {
        return generateReadUrl(path, expiration, fileName, contentType, ATTACHMENT_DISPOSITION);
    }

    public String generatePreviewUrl(String path, Duration expiration, String fileName, String contentType) {
        return generateReadUrl(path, expiration, fileName, contentType, INLINE_DISPOSITION);
    }

    private String generateReadUrl(String path, Duration expiration, String fileName, String contentType,
                                   String disposition) {
        String encodedName = URLEncoder.encode(fileName, UTF_8).replace("+", "%20").replace("*", "%2A");
        Map<String, String> responseHeaders = Map.of(
                RESPONSE_CONTENT_DISPOSITION, disposition + ENCODED_FILE_NAME_PARAMETER + encodedName,
                RESPONSE_CONTENT_TYPE, contentType);
        return storage.signUrl(BlobInfo.newBuilder(bucketName, withPrefix(path)).build(),
                expiration.toMinutes(), TimeUnit.MINUTES,
                Storage.SignUrlOption.httpMethod(HttpMethod.GET),
                Storage.SignUrlOption.withQueryParams(responseHeaders),
                Storage.SignUrlOption.withV4Signature()).toString();
    }

    public void deleteFile(String path) {
        String fullPath = withPrefix(path);
        boolean deleted = storage.delete(BlobId.of(bucketName, fullPath));
        if (deleted) {
            log.debug("File deleted: {}", fullPath);
        } else {
            log.warn("File not found for deletion: {}", fullPath);
        }
    }

    /** Removes only the immutable object produced by a particular copy attempt. */
    public void deleteFileGeneration(String path, long generation) {
        BlobId objectId = BlobId.of(bucketName, withPrefix(path), generation);
        storage.delete(objectId, Storage.BlobSourceOption.generationMatch(generation));
    }

    public byte[] readFile(String path, long maxSizeBytes) {
        Blob blob = storage.get(BlobId.of(bucketName, withPrefix(path)));
        if (blob == null) {
            throw new IllegalArgumentException("Uploaded file not found");
        }
        long sizeLimit = Math.min(maxSizeBytes, Integer.MAX_VALUE - 1L);
        if (blob.getSize() > sizeLimit) {
            throw new IllegalArgumentException(FILE_EXCEEDS_SIZE_LIMIT);
        }
        byte[] content = readWithOverflowCheck(blob, Math.toIntExact(sizeLimit));
        if (content.length > sizeLimit) {
            throw new IllegalArgumentException(FILE_EXCEEDS_SIZE_LIMIT);
        }
        return content;
    }

    private byte[] readWithOverflowCheck(Blob blob, int sizeLimit) {
        // The extra byte distinguishes an oversized response from a file of exactly the allowed size.
        int readLimit = sizeLimit + 1;
        try (ReadChannel reader = blob.reader()) {
            reader.limit(readLimit);
            return Channels.newInputStream(reader).readNBytes(readLimit);
        } catch (IOException failure) {
            throw readFailure(failure);
        }
    }

    private StorageException readFailure(IOException failure) {
        return failure.getCause() instanceof StorageException storageFailure
                ? storageFailure : new StorageException(failure);
    }

    public boolean fileExists(String path) {
        return storage.get(BlobId.of(bucketName, withPrefix(path))) != null;
    }

    public void writeFileIfAbsent(String path, String contentType, byte[] content) {
        BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, withPrefix(path)).setContentType(contentType).build();
        try {
            storage.create(blobInfo, content, Storage.BlobTargetOption.doesNotExist());
        } catch (StorageException exception) {
            requireMatchingExistingFile(path, content, exception);
        }
    }

    public void copyImmutableFile(String sourcePath, String targetPath, String contentType) {
        Blob source = requireCopySource(sourcePath);
        Map<String, String> origin = sourceVersionMetadata(source);
        BlobInfo target = BlobInfo.newBuilder(bucketName, withPrefix(targetPath))
                .setContentType(contentType)
                .setMetadata(origin)
                .build();
        copyIfAbsent(source, target);
    }

    public void copyImmutableDownload(String sourcePath, String targetPath, String contentType) {
        copyImmutableDownloadGeneration(sourcePath, targetPath, contentType);
    }

    /** Returns the generation this call created, or empty when it reused a verified existing object. */
    public OptionalLong copyImmutableDownloadGeneration(String sourcePath, String targetPath, String contentType) {
        Blob source = requireCopySource(sourcePath);
        Map<String, String> origin = copyOrigin(source);
        BlobInfo target = BlobInfo.newBuilder(bucketName, withPrefix(targetPath))
                .setContentType(contentType)
                .setContentDisposition(ATTACHMENT_DISPOSITION)
                .setMetadata(origin)
                .build();
        try {
            Blob copied = copyIfAbsent(source, target);
            return OptionalLong.of(requireCopiedGeneration(copied));
        } catch (StorageException exception) {
            verifyExistingCopy(source, target, exception);
            return OptionalLong.empty();
        }
    }

    private long requireCopiedGeneration(Blob copied) {
        Long generation = copied.getGeneration();
        if (generation == null) {
            throw new IllegalStateException("Immutable copy generation is unavailable");
        }
        return generation;
    }

    private void verifyExistingCopy(Blob source, BlobInfo target, StorageException exception) {
        if (exception.getCode() != PRECONDITION_FAILED) {
            throw exception;
        }
        requireMatchingCopy(source, target);
    }

    private Blob requireCopySource(String path) {
        BlobId id = BlobId.of(bucketName, withPrefix(path));
        Blob source = storage.get(id);
        if (source == null) {
            throw new GcsCopySourceNotFoundException();
        }
        if (source.getGeneration() == null) {
            throw new IllegalStateException("Immutable copy source is unavailable");
        }
        return source;
    }

    private Map<String, String> sourceVersionMetadata(Blob source) {
        String generation = source.getGeneration().toString();
        return Map.of(COPY_ORIGIN_PATH, source.getName(), COPY_ORIGIN_GENERATION, generation);
    }

    private Map<String, String> copyOrigin(Blob source) {
        Map<String, String> metadata = source.getMetadata();
        if (metadata == null) {
            return sourceVersionMetadata(source);
        }
        String path = metadata.get(COPY_ORIGIN_PATH);
        String generation = metadata.get(COPY_ORIGIN_GENERATION);
        if (path == null || generation == null) {
            return sourceVersionMetadata(source);
        }
        return Map.of(COPY_ORIGIN_PATH, path, COPY_ORIGIN_GENERATION, generation);
    }

    private Blob copyIfAbsent(Blob source, BlobInfo target) {
        BlobId sourceId = source.getBlobId();
        long generation = source.getGeneration();
        Storage.CopyRequest request = Storage.CopyRequest.newBuilder()
                .setSource(sourceId)
                .setSourceOptions(Storage.BlobSourceOption.generationMatch(generation))
                .setTarget(target, Storage.BlobTargetOption.doesNotExist())
                .build();
        try {
            return storage.copy(request).getResult();
        } catch (StorageException failure) {
            throw copyFailure(failure);
        }
    }

    private RuntimeException copyFailure(StorageException failure) {
        return failure.getCode() == NOT_FOUND ? new GcsCopySourceNotFoundException(failure) : failure;
    }

    private void requireMatchingCopy(Blob source, BlobInfo target) {
        Blob existing = storage.get(target.getBlobId());
        String checksum = source.getCrc32c();
        boolean matches = existing != null && checksum != null && checksum.equals(existing.getCrc32c())
                && Objects.equals(source.getSize(), existing.getSize())
                && Objects.equals(target.getMetadata(), existing.getMetadata())
                && Objects.equals(target.getContentType(), existing.getContentType())
                && Objects.equals(target.getContentDisposition(), existing.getContentDisposition());
        if (!matches) {
            throw new IllegalStateException("Immutable copy target does not match the verified source");
        }
    }

    private void requireMatchingExistingFile(String path, byte[] content, StorageException exception) {
        if (exception.getCode() != PRECONDITION_FAILED) {
            throw exception;
        }
        Blob existing = storage.get(BlobId.of(bucketName, withPrefix(path)));
        if (existing == null) {
            throw exception;
        }
        if (!matchesExistingContent(existing, content)) {
            throw new IllegalStateException(IMMUTABLE_FILE_CONFLICT);
        }
    }

    private boolean matchesExistingContent(Blob existing, byte[] content) {
        return existing.getSize() == content.length
                && Arrays.equals(readWithOverflowCheck(existing, content.length), content);
    }

    public void moveFile(String sourcePath, String destPath) {
        BlobId sourceId = BlobId.of(bucketName, withPrefix(sourcePath));
        BlobId targetId = BlobId.of(bucketName, withPrefix(destPath));

        Storage.CopyRequest copyRequest = Storage.CopyRequest.of(sourceId, targetId);
        storage.copy(copyRequest);
        storage.delete(sourceId);

        log.debug("File moved: {} -> {}", sourceId.getName(), targetId.getName());
    }

    private String withPrefix(String path) {
        if (!prefixEnabled || prefix == null || prefix.isBlank()) {
            return path;
        }
        return prefix + "/" + path;
    }
}
