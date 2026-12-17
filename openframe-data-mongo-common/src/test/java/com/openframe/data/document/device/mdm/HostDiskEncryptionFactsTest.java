package com.openframe.data.document.device.mdm;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class HostDiskEncryptionFactsTest {

    private static final Instant STORED_AT = Instant.parse("2026-12-14T08:00:00Z");

    @Test
    void storedKey_isReadWithItsIdAndError() {
        HostDiskEncryptionFacts facts = facts(false);

        assertThat(facts.encryptionRequired()).isTrue();
        assertThat(facts.recoveryKeyStoredAt()).contains(STORED_AT);
        assertThat(facts.recoveryKeyId()).contains("{A1B2}");
        assertThat(facts.error()).contains("TPM not ready");
    }

    @Test
    void removedRow_isNoLongerRequiredAndHasNoKey() {
        HostDiskEncryptionFacts facts = facts(true);

        assertThat(facts.encryptionRequired()).isFalse();
        assertThat(facts.recoveryKeyStoredAt()).isEmpty();
        assertThat(facts.recoveryKeyId()).isEmpty();
        assertThat(facts.error()).isEmpty();
    }

    @Test
    void blankErrorAndKeyId_areEmpty() {
        HostDiskEncryptionFacts facts = HostDiskEncryptionFacts.builder().clientError(" ").keyProtectorId("").build();

        assertThat(facts.error()).isEmpty();
        assertThat(facts.recoveryKeyId()).isEmpty();
    }

    private static HostDiskEncryptionFacts facts(boolean removed) {
        return HostDiskEncryptionFacts.builder()
                .required(true)
                .clientError(" TPM not ready ")
                .keyStoredAt(STORED_AT)
                .keyProtectorId("{A1B2}")
                .removed(removed)
                .build();
    }
}
