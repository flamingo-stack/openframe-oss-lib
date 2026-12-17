package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class DeviceMdmStatusesTest {

    @ParameterizedTest
    @EnumSource(value = OsType.class, names = "WINDOWS", mode = EnumSource.Mode.EXCLUDE)
    void of_notAWindowsPc_notSupported(OsType osType) {
        // setup
        Machine machine = windowsPc(DeviceMdmEnrollmentState.MANAGED);
        machine.setOsType(osType);
        machine.setLock(DeviceLock.builder().state(DeviceLockState.LOCKED).build());

        // execution / verifications
        assertThat(DeviceMdmStatuses.of(machine)).isEqualTo(DeviceMdmStatus.NOT_SUPPORTED);
    }

    @Test
    void of_noOsType_notSupported() {
        // setup
        Machine machine = windowsPc(DeviceMdmEnrollmentState.MANAGED);
        machine.setOsType(null);

        // execution / verifications
        assertThat(DeviceMdmStatuses.of(machine)).isEqualTo(DeviceMdmStatus.NOT_SUPPORTED);
    }

    @ParameterizedTest
    @CsvSource({
            "WIPED, LOCKED, WIPED",
            "WIPE_PENDING, LOCK_PENDING, WIPE_PENDING",
            "FAILED, LOCK_PENDING, LOCK_PENDING",
            "FAILED, LOCKED, LOCKED",
            "FAILED, LOCK_FAILED, ENROLLED"
    })
    void of_pendingOrFinishedRequests_wipeBeforeLockBeforeEnrollment(DeviceWipeState wipe, DeviceLockState lock,
                                                                     DeviceMdmStatus expected) {
        // setup
        Machine machine = windowsPc(DeviceMdmEnrollmentState.MANAGED);
        machine.setWipe(DeviceWipe.builder().state(wipe).build());
        machine.setLock(DeviceLock.builder().state(lock).build());

        // execution / verifications
        assertThat(DeviceMdmStatuses.of(machine)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "MANAGED, ENROLLED",
            "PENDING, PENDING",
            "UNENROLLED, PENDING",
            "NOT_SUPPORTED, NOT_SUPPORTED",
            "OTHER_MDM, OTHER_MDM",
            "ENROLLMENT_FAILED, ENROLLMENT_FAILED"
    })
    void of_noRequest_statusOfTheEnrollment(DeviceMdmEnrollmentState enrollment, DeviceMdmStatus expected) {
        // execution / verifications
        assertThat(DeviceMdmStatuses.of(windowsPc(enrollment))).isEqualTo(expected);
    }

    @Test
    void of_noEnrollmentYet_pending() {
        // setup
        Machine withoutState = windowsPc(null);
        Machine withoutEnrollment = windowsPc(null);
        withoutEnrollment.setMdmEnrollment(null);

        // execution / verifications
        assertThat(DeviceMdmStatuses.of(withoutState)).isEqualTo(DeviceMdmStatus.PENDING);
        assertThat(DeviceMdmStatuses.of(withoutEnrollment)).isEqualTo(DeviceMdmStatus.PENDING);
    }

    private static Machine windowsPc(DeviceMdmEnrollmentState state) {
        Machine machine = new Machine();
        machine.setOsType(OsType.WINDOWS);
        DeviceMdmEnrollment enrollment = new DeviceMdmEnrollment();
        enrollment.setState(state);
        machine.setMdmEnrollment(enrollment);
        return machine;
    }
}
