package com.openframe.api.service.device;

import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.dto.device.mdm.MdmActionUnavailableReason;
import com.openframe.api.dto.device.mdm.MdmDeviceAction;
import com.openframe.api.dto.device.mdm.MdmDeviceActionAvailability;
import com.openframe.api.dto.device.mdm.MdmEnrollmentState;
import com.openframe.api.dto.device.mdm.MdmPlatform;
import com.openframe.api.dto.device.mdm.MdmStatus;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MdmNotSupportedReason;
import com.openframe.data.document.rmm.script.OsType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class DeviceMdmServiceTest {

    private static final Instant ENROLLED_AT = Instant.parse("2026-12-01T08:00:00Z");

    private final DeviceMdmService service = new DeviceMdmService();

    @Test
    void mdmOf_deviceThatIsNotWindows_isNull() {
        // setup
        Machine mac = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));
        mac.setOsType(OsType.MAC_OS);

        // execution / verifications
        assertThat(service.mdmOf(mac)).isNull();
    }

    @Test
    void mdmOf_managedPc_isEnrolledWithLockAndWipeAvailable() {
        // setup
        DeviceMdmEnrollment managed = enrollment(DeviceMdmEnrollmentState.MANAGED);
        managed.setEnrolledAt(ENROLLED_AT);

        // execution
        DeviceMdmResponse mdm = service.mdmOf(windows(managed));

        // verifications
        assertThat(mdm.getState()).isEqualTo(MdmEnrollmentState.MANAGED);
        assertThat(mdm.getStatus()).isEqualTo(MdmStatus.ENROLLED);
        assertThat(mdm.getPlatform()).isEqualTo(MdmPlatform.WINDOWS);
        assertThat(mdm.getEnrolledAt()).isEqualTo(ENROLLED_AT);
        assertThat(mdm.getProfiles()).isEmpty();
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(MdmDeviceAction.LOCK, true, null),
                new MdmDeviceActionAvailability(MdmDeviceAction.WIPE, true, null));
    }

    @Test
    void mdmOf_neverSynced_isPendingAndNotInMdm() {
        // execution
        DeviceMdmResponse mdm = service.mdmOf(windows(null));

        // verifications
        assertThat(mdm.getState()).isEqualTo(MdmEnrollmentState.PENDING);
        assertThat(mdm.getStatus()).isEqualTo(MdmStatus.PENDING);
        assertThat(mdm.getActions()).extracting(MdmDeviceActionAvailability::getUnavailableReason)
                .containsOnly(MdmActionUnavailableReason.NOT_IN_MDM);
    }

    @ParameterizedTest
    @CsvSource({
            "PENDING, PENDING, PENDING",
            "UNENROLLED, UNENROLLED, PENDING",
            "NOT_SUPPORTED, NOT_SUPPORTED, NOT_SUPPORTED",
            "OTHER_MDM, OTHER_MDM, OTHER_MDM"
    })
    void mdmOf_pcNotManaged_showsItsStateAndBlocksEveryAction(DeviceMdmEnrollmentState stored,
                                                              MdmEnrollmentState state, MdmStatus status) {
        // execution
        DeviceMdmResponse mdm = service.mdmOf(windows(enrollment(stored)));

        // verifications
        assertThat(mdm.getState()).isEqualTo(state);
        assertThat(mdm.getStatus()).isEqualTo(status);
        assertThat(mdm.getActions()).extracting(MdmDeviceActionAvailability::isAvailable).containsOnly(false);
        assertThat(mdm.getActions()).extracting(MdmDeviceActionAvailability::getUnavailableReason)
                .containsOnly(MdmActionUnavailableReason.NOT_IN_MDM);
    }

    @Test
    void mdmOf_otherMdmOrNotSupported_carriesTheDetails() {
        // setup
        DeviceMdmEnrollment intune = enrollment(DeviceMdmEnrollmentState.OTHER_MDM);
        intune.setOtherMdmName("Microsoft Intune");
        DeviceMdmEnrollment home = enrollment(DeviceMdmEnrollmentState.NOT_SUPPORTED);
        home.setNotSupportedReason(MdmNotSupportedReason.WINDOWS_HOME);

        // execution / verifications
        assertThat(service.mdmOf(windows(intune)).getOtherMdmName()).isEqualTo("Microsoft Intune");
        assertThat(service.mdmOf(windows(home)).getNotSupportedReason()).isEqualTo(MdmNotSupportedReason.WINDOWS_HOME);
    }

    @Test
    void mdmOf_lockPending_winsOverEnrolledAndBlocksActions() {
        // setup
        Machine machine = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));
        DeviceLock lock = DeviceLock.builder().state(DeviceLockState.LOCK_PENDING).build();
        machine.setLock(lock);

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(MdmStatus.LOCK_PENDING);
        assertThat(mdm.getState()).isEqualTo(MdmEnrollmentState.MANAGED);
        assertThat(mdm.getLock()).isSameAs(lock);
        assertThat(mdm.getActions()).extracting(MdmDeviceActionAvailability::getUnavailableReason)
                .containsOnly(MdmActionUnavailableReason.ACTION_PENDING);
    }

    @Test
    void mdmOf_locked_isLockedAndBlocksActionsAsLocked() {
        // setup
        Machine machine = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setLock(DeviceLock.builder().state(DeviceLockState.LOCKED).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(MdmStatus.LOCKED);
        assertThat(mdm.getActions()).extracting(MdmDeviceActionAvailability::getUnavailableReason)
                .containsOnly(MdmActionUnavailableReason.LOCKED);
    }

    @Test
    void mdmOf_wipePending_winsOverALockAndBlocksActions() {
        // setup
        Machine machine = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setLock(DeviceLock.builder().state(DeviceLockState.LOCKED).build());
        DeviceWipe wipe = DeviceWipe.builder().state(DeviceWipeState.WIPE_PENDING).build();
        machine.setWipe(wipe);

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(MdmStatus.WIPE_PENDING);
        assertThat(mdm.getWipe()).isSameAs(wipe);
        assertThat(mdm.getActions()).extracting(MdmDeviceActionAvailability::getUnavailableReason)
                .containsOnly(MdmActionUnavailableReason.ACTION_PENDING);
    }

    @Test
    void mdmOf_wiped_isWipedWhateverFleetLastSaid() {
        // setup
        Machine machine = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getState()).isEqualTo(MdmEnrollmentState.WIPED);
        assertThat(mdm.getStatus()).isEqualTo(MdmStatus.WIPED);
        assertThat(mdm.getActions()).extracting(MdmDeviceActionAvailability::getUnavailableReason)
                .containsOnly(MdmActionUnavailableReason.WIPED);
    }

    @Test
    void mdmOf_wipedWhileALockIsStillRecorded_isWipedNotLocked() {
        // setup
        Machine machine = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setLock(DeviceLock.builder().state(DeviceLockState.LOCKED).build());
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(MdmStatus.WIPED);
        assertThat(mdm.getState()).isEqualTo(MdmEnrollmentState.WIPED);
        assertThat(mdm.getActions()).extracting(MdmDeviceActionAvailability::getUnavailableReason)
                .containsOnly(MdmActionUnavailableReason.WIPED);
    }

    @Test
    void mdmOf_failedWipe_fallsBackToTheEnrollment() {
        // setup
        Machine machine = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.FAILED).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(MdmStatus.ENROLLED);
        assertThat(mdm.getActions()).extracting(MdmDeviceActionAvailability::isAvailable).containsOnly(true);
    }

    private static Machine windows(DeviceMdmEnrollment enrollment) {
        Machine machine = new Machine();
        machine.setMachineId("m-1");
        machine.setOsType(OsType.WINDOWS);
        machine.setMdmEnrollment(enrollment);
        return machine;
    }

    private static DeviceMdmEnrollment enrollment(DeviceMdmEnrollmentState state) {
        return DeviceMdmEnrollment.builder().state(state).build();
    }
}
