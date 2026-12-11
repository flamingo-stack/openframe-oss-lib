package com.openframe.client.service.mdm;

import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.MdmNotSupportedReason;
import com.openframe.sdk.fleetmdm.model.Host;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class FleetMdmEnrollmentMapperTest {

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
    private static final Instant EARLIER = Instant.parse("2026-12-01T08:00:00Z");
    private static final Instant LEFT_AT = Instant.parse("2026-12-05T09:00:00Z");

    private final FleetMdmEnrollmentMapper mapper = new FleetMdmEnrollmentMapper();

    @Test
    void next_enrolledInThisFleet_isManagedSinceNow() {
        // execution
        DeviceMdmEnrollment next = mapper.next(null, host("Windows 11 Pro 23H2", "On (manual)", "Fleet", true), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
        assertThat(next.getEnrolledAt()).isEqualTo(NOW);
        assertThat(next.getUnenrolledAt()).isNull();
    }

    @Test
    void next_stillManaged_keepsWhenItEnrolled() {
        // setup
        DeviceMdmEnrollment managed = enrollment(DeviceMdmEnrollmentState.MANAGED, EARLIER, null);

        // execution
        DeviceMdmEnrollment next = mapper.next(managed, host("Windows 11 Pro", "On (automatic)", "Fleet", true), NOW);

        // verifications
        assertThat(next).isEqualTo(managed);
    }

    @Test
    void next_anotherMdmManagesIt_isOtherMdmWithItsName() {
        // execution
        DeviceMdmEnrollment next = mapper.next(null, host("Windows 11 Enterprise", "On (automatic)", " Microsoft Intune ", false), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.OTHER_MDM);
        assertThat(next.getOtherMdmName()).isEqualTo("Microsoft Intune");
        assertThat(next.getEnrolledAt()).isNull();
    }

    @Test
    void next_offAfterBeingManaged_isUnenrolledSinceNowAndKeepsWhenItEnrolled() {
        // setup
        DeviceMdmEnrollment managed = enrollment(DeviceMdmEnrollmentState.MANAGED, EARLIER, null);

        // execution
        DeviceMdmEnrollment next = mapper.next(managed, host("Windows 11 Pro", "Off", null, false), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.UNENROLLED);
        assertThat(next.getEnrolledAt()).isEqualTo(EARLIER);
        assertThat(next.getUnenrolledAt()).isEqualTo(NOW);
    }

    @Test
    void next_stillOffAfterLeaving_keepsWhenItLeft() {
        // setup
        DeviceMdmEnrollment unenrolled = enrollment(DeviceMdmEnrollmentState.UNENROLLED, EARLIER, EARLIER);

        // execution
        DeviceMdmEnrollment next = mapper.next(unenrolled, host("Windows 11 Pro", "Off", null, false), NOW);

        // verifications
        assertThat(next).isEqualTo(unenrolled);
    }

    @Test
    void next_backInThisFleetAfterLeaving_isManagedSinceNow() {
        // setup
        DeviceMdmEnrollment unenrolled = enrollment(DeviceMdmEnrollmentState.UNENROLLED, EARLIER, EARLIER);

        // execution
        DeviceMdmEnrollment next = mapper.next(unenrolled, host("Windows 11 Pro", "On (manual)", "Fleet", true), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
        assertThat(next.getEnrolledAt()).isEqualTo(NOW);
        assertThat(next.getUnenrolledAt()).isNull();
    }

    @Test
    void next_neverEnrolled_isPending() {
        // execution
        DeviceMdmEnrollment next = mapper.next(null, host("Windows 11 Pro", "Off", null, false), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.PENDING);
    }

    @Test
    void next_fleetSaysPendingAfterBeingManaged_isPending() {
        // setup
        DeviceMdmEnrollment managed = enrollment(DeviceMdmEnrollmentState.MANAGED, EARLIER, null);

        // execution
        DeviceMdmEnrollment next = mapper.next(managed, host("Windows 11 Pro", "Pending", null, false), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.PENDING);
        assertThat(next.getEnrolledAt()).isEqualTo(EARLIER);
        assertThat(next.getUnenrolledAt()).isNull();
    }

    @Test
    void next_backInThisFleetAfterABriefPending_keepsWhenItFirstEnrolled() {
        // setup
        DeviceMdmEnrollment briefPending = enrollment(DeviceMdmEnrollmentState.PENDING, EARLIER, null);

        // execution
        DeviceMdmEnrollment next = mapper.next(briefPending, host("Windows 11 Pro", "On (manual)", "Fleet", true), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
        assertThat(next.getEnrolledAt()).isEqualTo(EARLIER);
    }

    @Test
    void next_backInThisFleetAfterLeavingAndAPending_isManagedSinceNow() {
        // setup
        DeviceMdmEnrollment pendingAfterLeaving = enrollment(DeviceMdmEnrollmentState.PENDING, EARLIER, LEFT_AT);

        // execution
        DeviceMdmEnrollment next = mapper.next(pendingAfterLeaving, host("Windows 11 Pro", "On (manual)", "Fleet", true), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
        assertThat(next.getEnrolledAt()).isEqualTo(NOW);
        assertThat(next.getUnenrolledAt()).isNull();
    }

    @Test
    void next_offAfterABriefPending_isUnenrolledSinceNowAndKeepsWhenItEnrolled() {
        // setup
        DeviceMdmEnrollment briefPending = enrollment(DeviceMdmEnrollmentState.PENDING, EARLIER, null);

        // execution
        DeviceMdmEnrollment next = mapper.next(briefPending, host("Windows 11 Pro", "Off", null, false), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.UNENROLLED);
        assertThat(next.getEnrolledAt()).isEqualTo(EARLIER);
        assertThat(next.getUnenrolledAt()).isEqualTo(NOW);
    }

    @Test
    void next_anotherMdmTakesAManagedPc_keepsItsEnrollmentHistory() {
        // setup
        DeviceMdmEnrollment managed = enrollment(DeviceMdmEnrollmentState.MANAGED, EARLIER, null);

        // execution
        DeviceMdmEnrollment next = mapper.next(managed, host("Windows 11 Pro", "On (automatic)", "Microsoft Intune", false), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.OTHER_MDM);
        assertThat(next.getEnrolledAt()).isEqualTo(EARLIER);
        assertThat(next.getUnenrolledAt()).isNull();
    }

    @Test
    void next_backInThisFleetFromAnotherMdm_isManagedSinceNow() {
        // setup
        DeviceMdmEnrollment otherMdm = enrollment(DeviceMdmEnrollmentState.OTHER_MDM, EARLIER, null);

        // execution
        DeviceMdmEnrollment next = mapper.next(otherMdm, host("Windows 11 Pro", "On (manual)", "Fleet", true), NOW);

        // verifications
        assertThat(next.getEnrolledAt()).isEqualTo(NOW);
    }

    @Test
    void next_hostWithoutMdmBlock_isPending() {
        // setup
        Host host = new Host();
        host.setOsVersion("Windows 10 Pro 22H2");

        // execution
        DeviceMdmEnrollment next = mapper.next(null, host, NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.PENDING);
    }

    @ParameterizedTest
    @CsvSource({
            "Windows 11 Home 23H2, WINDOWS_HOME",
            "Windows 10 Home Single Language 22H2, WINDOWS_HOME",
            "Windows Server 2022 Datacenter 21H2, WINDOWS_SERVER",
            "Windows Server 2019 Standard (Server Core), WINDOWS_SERVER"
    })
    void next_editionThatCannotEnroll_isNotSupportedWithTheReason(String osVersion, MdmNotSupportedReason reason) {
        // execution
        DeviceMdmEnrollment next = mapper.next(null, host(osVersion, "On (manual)", "Fleet", true), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.NOT_SUPPORTED);
        assertThat(next.getNotSupportedReason()).isEqualTo(reason);
    }

    @Test
    void next_editionNamedLikeAWordInside_isNotNotSupported() {
        // execution
        DeviceMdmEnrollment next = mapper.next(null, host("Windows 11 Homeless Edition", "On (manual)", "Fleet", true), NOW);

        // verifications
        assertThat(next.getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
    }

    private static Host host(String osVersion, String enrollmentStatus, String mdmName, boolean connectedToFleet) {
        Host host = new Host();
        host.setPlatform("windows");
        host.setOsVersion(osVersion);
        ReflectionTestUtils.setField(host, "mdm", new Host.Mdm(connectedToFleet, enrollmentStatus, mdmName));
        return host;
    }

    private static DeviceMdmEnrollment enrollment(DeviceMdmEnrollmentState state, Instant enrolledAt, Instant unenrolledAt) {
        return DeviceMdmEnrollment.builder()
                .state(state)
                .enrolledAt(enrolledAt)
                .unenrolledAt(unenrolledAt)
                .build();
    }
}
