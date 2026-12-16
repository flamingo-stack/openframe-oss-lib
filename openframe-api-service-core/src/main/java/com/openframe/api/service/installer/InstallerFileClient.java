package com.openframe.api.service.installer;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;

@Component
@Slf4j
public class InstallerFileClient {

    private static final String MACHINE_ID_HEADER = "x-machine-id";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);
    private static final int MAX_FILE_BYTES = 64 * 1024 * 1024;

    private final RestClient restClient;
    private final int maxFileBytes;

    public InstallerFileClient() {
        this(MAX_FILE_BYTES);
    }

    InstallerFileClient(int maxFileBytes) {
        this(maxFileBytes, READ_TIMEOUT);
    }

    InstallerFileClient(int maxFileBytes, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
        this.maxFileBytes = maxFileBytes;
    }

    public byte[] fetch(String url) {
        URI uri = URI.create(url);
        String machineId = UUID.randomUUID().toString();
        log.info("Fetching the installer file from {}{}", uri.getHost(), uri.getPath());
        return restClient.get()
                .uri(uri)
                .header(MACHINE_ID_HEADER, machineId)
                .exchange((request, response) -> read(response));
    }

    private byte[] read(ClientHttpResponse response) {
        try {
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new IllegalStateException("Installer file source answered " + response.getStatusCode().value());
            }
            byte[] content = response.getBody().readNBytes(maxFileBytes + 1);
            if (content.length > maxFileBytes) {
                throw new IllegalStateException("Installer file is larger than " + maxFileBytes + " bytes");
            }
            return content;
        } catch (IOException e) {
            throw new UncheckedIOException("Installer file could not be read", e);
        }
    }
}
