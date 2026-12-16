package com.openframe.data.document.device.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HostMdmFactsTest {

    @Test
    void bitLockerOn_readsOsqueryProtectionStatus() {
        assertThat(protection(0).bitLockerOn()).contains(false);
        assertThat(protection(1).bitLockerOn()).contains(true);
        assertThat(protection(2).bitLockerOn()).isEmpty();
        assertThat(protection(null).bitLockerOn()).isEmpty();
    }

    @Test
    void conversionStatus_readsOsqueryConversionStatus() {
        assertThat(conversion(0).conversionStatus()).contains(BitLockerConversionStatus.FULLY_DECRYPTED);
        assertThat(conversion(2).conversionStatus()).contains(BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS);
        assertThat(conversion(5).conversionStatus()).contains(BitLockerConversionStatus.DECRYPTION_PAUSED);
        assertThat(conversion(6).conversionStatus()).isEmpty();
        assertThat(conversion(-1).conversionStatus()).isEmpty();
        assertThat(conversion(null).conversionStatus()).isEmpty();
    }

    @Test
    void managedBy_fleetOrAnotherMdmOnlyWhenEnrolled() {
        assertThat(HostMdmFacts.builder().enrolled(true).mdmName("Fleet").build().managedByFleet()).isTrue();
        assertThat(HostMdmFacts.builder().enrolled(true).mdmName("Intune").build().managedByAnotherMdm()).isTrue();
        assertThat(HostMdmFacts.builder().enrolled(false).mdmName("Intune").build().managedByAnotherMdm()).isFalse();
        assertThat(HostMdmFacts.builder().enrolled(true).mdmName(" ").build().otherMdmName()).isEmpty();
    }

    private static HostMdmFacts protection(Integer status) {
        return HostMdmFacts.builder().bitLockerProtectionStatus(status).build();
    }

    private static HostMdmFacts conversion(Integer status) {
        return HostMdmFacts.builder().bitLockerConversionStatus(status).build();
    }
}
