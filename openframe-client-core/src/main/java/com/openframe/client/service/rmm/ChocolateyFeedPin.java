package com.openframe.client.service.rmm;

import com.openframe.core.choco.ChocoFeedCatalog;
import com.openframe.core.jackson.Jackson2Compatibility;
import com.openframe.core.rest.PackageSearchRestClientFactory;
import com.openframe.data.config.PackageManagerProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Component
public class ChocolateyFeedPin {

    private static final String CATALOG_PATH = "/catalog.json";
    private static final String CHOCOLATEY_ID = "chocolatey";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Duration MAX_AGE = Duration.ofMinutes(10);
    private static final JsonMapper JSON_MAPPER = Jackson2Compatibility.jsonMapper();

    private final PackageManagerProperties packageManagerProperties;
    private final Clock clock;

    private ChocoFeedCatalog.Package pinned;
    private Instant lastAttempt;

    @Autowired
    public ChocolateyFeedPin(PackageManagerProperties packageManagerProperties) {
        this(packageManagerProperties, Clock.systemUTC());
    }

    ChocolateyFeedPin(PackageManagerProperties packageManagerProperties, Clock clock) {
        this.packageManagerProperties = packageManagerProperties;
        this.clock = clock;
    }

    public synchronized boolean isAvailable() {
        if (isStale()) {
            refresh();
        }
        return pinned != null;
    }

    public synchronized List<String> scriptArgs() {
        if (pinned == null) {
            throw new IllegalStateException("no Chocolatey version is known from the feed catalog");
        }
        String feedUrl = packageManagerProperties.getChoco().getFeedUrl();
        String version = pinned.getVersion();
        String sha256 = pinned.getSha256();
        return List.of(feedUrl, version, sha256);
    }

    private boolean isStale() {
        if (lastAttempt == null) {
            return true;
        }
        Instant refreshAt = lastAttempt.plus(MAX_AGE);
        Instant now = clock.instant();
        return !now.isBefore(refreshAt);
    }

    private void refresh() {
        lastAttempt = clock.instant();
        try {
            ChocoFeedCatalog catalog = fetchCatalog();
            Optional<ChocoFeedCatalog.Package> found = chocolateyIn(catalog);
            if (found.isEmpty()) {
                log.warn("Chocolatey feed catalog has no chocolatey package with a version and sha256");
                return;
            }
            pinned = found.get();
            log.info("Chocolatey from the feed catalog: version={}", pinned.getVersion());
        } catch (RestClientException | JacksonException e) {
            log.warn("Could not read the Chocolatey feed catalog, keeping version={}",
                    pinned == null ? null : pinned.getVersion(), e);
        }
    }

    private ChocoFeedCatalog fetchCatalog() {
        String feedDirectory = packageManagerProperties.getChoco().feedDirectory();
        RestClient feed = PackageSearchRestClientFactory.create(feedDirectory, TIMEOUT);
        byte[] body = feed.get().uri(CATALOG_PATH).retrieve().body(byte[].class);
        if (body == null) {
            return new ChocoFeedCatalog();
        }
        return JSON_MAPPER.readValue(body, ChocoFeedCatalog.class);
    }

    private static Optional<ChocoFeedCatalog.Package> chocolateyIn(ChocoFeedCatalog catalog) {
        return catalog.getPackages().stream()
                .filter(pkg -> CHOCOLATEY_ID.equalsIgnoreCase(pkg.getId()))
                .filter(pkg -> hasText(pkg.getVersion()) && hasText(pkg.getSha256()))
                .findFirst();
    }
}
