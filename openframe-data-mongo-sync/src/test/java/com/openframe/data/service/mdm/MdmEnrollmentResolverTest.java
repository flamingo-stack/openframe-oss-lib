package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.MdmNotSupportedReason;
import com.openframe.data.document.device.mdm.HostMdmFacts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class MdmEnrollmentResolverTest {

    private static final Instant EARLIER = Instant.parse("2026-12-14T08:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    @Test
    void resolve_firstEnrollmentInFleet_isManagedSinceTheRowTime() {
        HostMdmFacts facts = facts().enrolled(true).mdmName("Fleet").lastCheckInAt(NOW).build();

        DeviceMdmEnrollment enrollment = MdmEnrollmentResolver.resolve(facts, null);

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
        assertThat(enrollment.getEnrolledAt()).isEqualTo(NOW);
        assertThat(enrollment.getUnenrolledAt()).isNull();
        assertThat(enrollment.getLastCheckInAt()).isEqualTo(NOW);
        assertThat(enrollment.getFleetUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void resolve_stillManaged_keepsTheFirstEnrollmentTime() {
        DeviceMdmEnrollment previous = managedSince(EARLIER);

        DeviceMdmEnrollment enrollment = MdmEnrollmentResolver.resolve(
                facts().enrolled(true).mdmName("Fleet").build(), previous);

        assertThat(enrollment.getEnrolledAt()).isEqualTo(EARLIER);
    }

    @Test
    void resolve_managedPcLeavesMdm_isUnenrolledAtTheRowTime() {
        DeviceMdmEnrollment enrollment = MdmEnrollmentResolver.resolve(
                facts().enrolled(false).mdmName("").build(), managedSince(EARLIER));

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.UNENROLLED);
        assertThat(enrollment.getEnrolledAt()).isEqualTo(EARLIER);
        assertThat(enrollment.getUnenrolledAt()).isEqualTo(NOW);
    }

    @Test
    void resolve_anotherMdm_namesIt() {
        DeviceMdmEnrollment enrollment = MdmEnrollmentResolver.resolve(
                facts().enrolled(true).mdmName(" Microsoft Intune ").build(), null);

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.OTHER_MDM);
        assertThat(enrollment.getOtherMdmName()).isEqualTo("Microsoft Intune");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Core", "CoreN", "coresinglelanguage", "CoreCountrySpecific"})
    void resolve_windowsHomeEvenWithAnotherMdm_isNotSupported(String editionId) {
        DeviceMdmEnrollment enrollment = MdmEnrollmentResolver.resolve(
                facts().enrolled(true).mdmName("Microsoft Intune").editionId(editionId).enrollError("refused").build(),
                null);

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.NOT_SUPPORTED);
        assertThat(enrollment.getNotSupportedReason()).isEqualTo(MdmNotSupportedReason.WINDOWS_HOME);
        assertThat(enrollment.getEnrollmentError()).isNull();
    }

    @Test
    void resolve_windowsServerEvenEnrolled_isNotSupported() {
        DeviceMdmEnrollment enrollment = MdmEnrollmentResolver.resolve(
                facts().server(true).editionId("ServerStandard").enrolled(true).mdmName("Fleet").build(), null);

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.NOT_SUPPORTED);
        assertThat(enrollment.getNotSupportedReason()).isEqualTo(MdmNotSupportedReason.WINDOWS_SERVER);
    }

    @Test
    void resolve_enrollmentRefused_carriesTheError() {
        DeviceMdmEnrollment enrollment = MdmEnrollmentResolver.resolve(
                facts().enrolled(false).editionId("Professional").enrollError("0x80180014 device not allowed").build(),
                null);

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.ENROLLMENT_FAILED);
        assertThat(enrollment.getEnrollmentError()).isEqualTo("0x80180014 device not allowed");
    }

    @Test
    void resolve_notEnrolledYet_isPending() {
        DeviceMdmEnrollment enrollment = MdmEnrollmentResolver.resolve(facts().enrollError("").build(), null);

        assertThat(enrollment.getState()).isEqualTo(DeviceMdmEnrollmentState.PENDING);
        assertThat(enrollment.getEnrolledAt()).isNull();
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
