package com.openframe.data.document.mdm;

import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings.Resync;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class WindowsDiskEncryptionSettingsTest {

    private static final String DIGEST = "digest-1";
    private static final Instant RESYNCED_AT = Instant.parse("2026-12-15T10:00:00Z");
    private static final Instant BEFORE = RESYNCED_AT.minusSeconds(1);

    @Test
    void isResynced_neverResynced_isFalse() {
        // setup
        WindowsDiskEncryptionSettings settings = WindowsDiskEncryptionSettings.builder().generation(5L).build();

        // execution / verifications
        assertThat(settings.isResynced(DIGEST, BEFORE)).isFalse();
    }

    @Test
    void isResynced_sameSetAndGenerationAfterTheBound_isTrue() {
        // setup
        WindowsDiskEncryptionSettings settings = resynced(DIGEST, 5L, 5L);

        // execution / verifications
        assertThat(settings.isResynced(DIGEST, BEFORE)).isTrue();
    }

    @Test
    void isResynced_differentSet_isFalse() {
        // setup
        WindowsDiskEncryptionSettings settings = resynced("digest-2", 5L, 5L);

        // execution / verifications
        assertThat(settings.isResynced(DIGEST, BEFORE)).isFalse();
    }

    @Test
    void isResynced_savedSinceTheResync_isFalse() {
        // setup
        WindowsDiskEncryptionSettings settings = resynced(DIGEST, 4L, 5L);

        // execution / verifications
        assertThat(settings.isResynced(DIGEST, BEFORE)).isFalse();
    }

    @Test
    void isResynced_resyncedAtTheBound_isFalse() {
        // setup
        WindowsDiskEncryptionSettings settings = resynced(DIGEST, 5L, 5L);

        // execution / verifications
        assertThat(settings.isResynced(DIGEST, RESYNCED_AT)).isFalse();
    }

    @Test
    void markResynced_storesTheSetWithTheCurrentGeneration() {
        // setup
        WindowsDiskEncryptionSettings settings = WindowsDiskEncryptionSettings.builder().generation(7L).build();

        // execution
        settings.markResynced(DIGEST, RESYNCED_AT);

        // verifications
        assertThat(settings.getLastResync()).isEqualTo(Resync.builder()
                .hostIdsDigest(DIGEST)
                .generation(7L)
                .at(RESYNCED_AT)
                .build());
    }

    private static WindowsDiskEncryptionSettings resynced(String digest, long resyncedGeneration, long generation) {
        return WindowsDiskEncryptionSettings.builder()
                .generation(generation)
                .lastResync(Resync.builder().hostIdsDigest(digest).generation(resyncedGeneration).at(RESYNCED_AT).build())
                .build();
    }
}
