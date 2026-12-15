package com.openframe.data.service.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BitLockerFactsTest {

    @Test
    void bitLockerOn_readsOsqueryProtectionStatus() {
        assertThat(BitLockerFacts.bitLockerOn(0)).isFalse();
        assertThat(BitLockerFacts.bitLockerOn(1)).isTrue();
        assertThat(BitLockerFacts.bitLockerOn(2)).isNull();
        assertThat(BitLockerFacts.bitLockerOn(null)).isNull();
    }

    @Test
    void conversionStatus_readsOsqueryConversionStatus() {
        assertThat(BitLockerFacts.conversionStatus(0)).isEqualTo(BitLockerConversionStatus.FULLY_DECRYPTED);
        assertThat(BitLockerFacts.conversionStatus(2)).isEqualTo(BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS);
        assertThat(BitLockerFacts.conversionStatus(5)).isEqualTo(BitLockerConversionStatus.DECRYPTION_PAUSED);
        assertThat(BitLockerFacts.conversionStatus(6)).isNull();
        assertThat(BitLockerFacts.conversionStatus(-1)).isNull();
        assertThat(BitLockerFacts.conversionStatus(null)).isNull();
    }
}
