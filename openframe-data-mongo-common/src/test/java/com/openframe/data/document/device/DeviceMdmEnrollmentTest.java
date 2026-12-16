package com.openframe.data.document.device;

import com.openframe.data.document.device.mdm.HostMdmFacts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class DeviceMdmEnrollmentTest {

    private static final Instant EARLIER = Instant.parse("2026-12-14T08:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    @Test
    void after_firstEnrollmentInFleet_isManagedSinceTheRowTime() {
        HostMdmFacts facts = facts().enrolled(true).mdmName("Fleet").lastCheckInAt(NOW).build();

        DeviceMdmEnrollment enrollment = new DeviceMdmEnrollment().after(facts);

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
        assertThat(enrollment.getEnrolledAt()).isEqualTo(NOW);
        assertThat(enrollment.getUnenrolledAt()).isNull();
        assertThat(enrollment.getLastCheckInAt()).isEqualTo(NOW);
        assertThat(enrollment.getFleetUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void after_stillManaged_keepsTheFirstEnrollmentTime() {
        DeviceMdmEnrollment enrollment = managedSince(EARLIER).after(facts().enrolled(true).mdmName("Fleet").build());

        assertThat(enrollment.getEnrolledAt()).isEqualTo(EARLIER);
    }

    @Test
    void after_managedPcLeavesMdm_isUnenrolledAtTheRowTime() {
        DeviceMdmEnrollment enrollment = managedSince(EARLIER).after(facts().enrolled(false).mdmName("").build());

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.UNENROLLED);
        assertThat(enrollment.getEnrolledAt()).isEqualTo(EARLIER);
        assertThat(enrollment.getUnenrolledAt()).isEqualTo(NOW);
    }

    @Test
    void after_unenrolledPcStillOut_keepsTheTimeItLeft() {
        DeviceMdmEnrollment unenrolled = managedSince(EARLIER).after(facts().enrolled(false).build());

        DeviceMdmEnrollment enrollment = unenrolled.after(HostMdmFacts.builder().enrolled(false)
                .fleetUpdatedAt(NOW.plusSeconds(60)).build());

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.UNENROLLED);
        assertThat(enrollment.getUnenrolledAt()).isEqualTo(NOW);
    }

    @Test
    void after_anotherMdm_namesIt() {
        DeviceMdmEnrollment enrollment = new DeviceMdmEnrollment()
                .after(facts().enrolled(true).mdmName(" Microsoft Intune ").build());

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.OTHER_MDM);
        assertThat(enrollment.getOtherMdmName()).isEqualTo("Microsoft Intune");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Core", "CoreN", "coresinglelanguage", "CoreCountrySpecific"})
    void after_windowsHomeEvenWithAnotherMdm_isNotSupported(String editionId) {
        DeviceMdmEnrollment enrollment = new DeviceMdmEnrollment().after(
                facts().enrolled(true).mdmName("Microsoft Intune").editionId(editionId).enrollError("refused").build());

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.NOT_SUPPORTED);
        assertThat(enrollment.getNotSupportedReason()).isEqualTo(MdmNotSupportedReason.WINDOWS_HOME);
        assertThat(enrollment.getOtherMdmName()).isNull();
        assertThat(enrollment.getEnrollmentError()).isNull();
    }

    @Test
    void after_windowsServerEvenEnrolled_isNotSupported() {
        DeviceMdmEnrollment enrollment = new DeviceMdmEnrollment().after(
                facts().server(true).editionId("ServerStandard").enrolled(true).mdmName("Fleet").build());

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.NOT_SUPPORTED);
        assertThat(enrollment.getNotSupportedReason()).isEqualTo(MdmNotSupportedReason.WINDOWS_SERVER);
        assertThat(enrollment.getEnrolledAt()).isNull();
    }

    @Test
    void after_enrollmentRefused_carriesTheError() {
        DeviceMdmEnrollment enrollment = new DeviceMdmEnrollment().after(
                facts().enrolled(false).editionId("Professional").enrollError("0x80180014 device not allowed").build());

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.ENROLLMENT_FAILED);
        assertThat(enrollment.getEnrollmentError()).isEqualTo("0x80180014 device not allowed");
    }

    @Test
    void after_notEnrolledYet_isPending() {
        DeviceMdmEnrollment enrollment = new DeviceMdmEnrollment().after(facts().enrollError(" ").build());

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.PENDING);
        assertThat(enrollment.getEnrolledAt()).isNull();
        assertThat(enrollment.getEnrollmentError()).isNull();
    }

    private static HostMdmFacts.HostMdmFactsBuilder facts() {
        return HostMdmFacts.builder().fleetUpdatedAt(NOW);
    }

    private static DeviceMdmEnrollment managedSince(Instant enrolledAt) {
        return DeviceMdmEnrollment.builder()
                .state(DeviceMdmEnrollmentState.MANAGED)
                .enrolledAt(enrolledAt)
                .fleetUpdatedAt(enrolledAt)
                .build();
    }
}
