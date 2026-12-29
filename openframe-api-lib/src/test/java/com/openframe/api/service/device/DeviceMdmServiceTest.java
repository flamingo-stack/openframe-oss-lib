package com.openframe.api.service.device;

import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.DiskEncryptionResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.LockResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.WipeResponse;
import com.openframe.api.dto.device.mdm.MdmActionUnavailableReason;
import com.openframe.api.dto.device.mdm.MdmDeviceActionAvailability;
import com.openframe.api.dto.device.mdm.MdmEnrollmentState;
import com.openframe.api.dto.device.mdm.MdmPlatform;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.api.mapper.DeviceMdmResponseMapper;
import com.openframe.api.service.mdm.DeviceMdmService;
import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MdmNotSupportedReason;
import com.openframe.data.document.rmm.script.OsType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;

import static com.openframe.api.dto.device.mdm.MdmActionUnavailableReason.ACTION_PENDING;
import static com.openframe.api.dto.device.mdm.MdmActionUnavailableReason.LOCKED;
import static com.openframe.api.dto.device.mdm.MdmActionUnavailableReason.NOT_ENCRYPTED;
import static com.openframe.api.dto.device.mdm.MdmActionUnavailableReason.NOT_IN_MDM;
import static com.openframe.api.dto.device.mdm.MdmActionUnavailableReason.WIPED;
import static com.openframe.api.dto.device.mdm.MdmDeviceAction.LOCK;
import static com.openframe.api.dto.device.mdm.MdmDeviceAction.UNLOCK;
import static com.openframe.api.dto.device.mdm.MdmDeviceAction.VIEW_RECOVERY_KEY;
import static com.openframe.api.dto.device.mdm.MdmDeviceAction.WIPE;
import static org.assertj.core.api.Assertions.assertThat;

class DeviceMdmServiceTest {

    private static final Instant ENROLLED_AT = Instant.parse("2026-12-01T08:00:00Z");
    private static final Instant REQUESTED_AT = Instant.parse("2026-12-02T09:00:00Z");
    private static final Instant ANSWERED_AT = Instant.parse("2026-12-02T09:05:00Z");

    private final DeviceMdmService service = new DeviceMdmService(new DeviceMdmResponseMapper());

    @Test
    void isMdmPlatform_windowsPc_isTrue() {
        // execution / verifications
        assertThat(service.isMdmPlatform(windows(null))).isTrue();
    }

    @Test
    void isMdmPlatform_deviceThatIsNotWindows_isFalse() {
        // setup
        Machine mac = windows(null);
        mac.setOsType(OsType.MAC_OS);

        // execution / verifications
        assertThat(service.isMdmPlatform(mac)).isFalse();
    }

    @Test
    void mdmOf_managedPcWithItsRecoveryKey_isEnrolledWithLockWipeAndRecoveryKeyAvailable() {
        // setup
        DeviceMdmEnrollment managed = enrollment(DeviceMdmEnrollmentState.MANAGED);
        managed.setEnrolledAt(ENROLLED_AT);

        // execution
        DeviceMdmResponse mdm = service.mdmOf(encrypted(windows(managed)));

        // verifications
        assertThat(mdm.getState()).isEqualTo(MdmEnrollmentState.MANAGED);
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.ENROLLED);
        assertThat(mdm.getPlatform()).isEqualTo(MdmPlatform.WINDOWS);
        assertThat(mdm.getEnrolledAt()).isEqualTo(ENROLLED_AT);
        assertThat(mdm.getLock()).isNull();
        assertThat(mdm.getWipe()).isNull();
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK),
                notLocked(),
                new MdmDeviceActionAvailability(WIPE),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY));
    }

    @Test
    void mdmOf_managedPcWithoutARecoveryKey_greysLockAndRecoveryKeyAsNotEncrypted() {
        // setup
        Machine machine = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, NOT_ENCRYPTED),
                notLocked(),
                new MdmDeviceActionAvailability(WIPE),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY, NOT_ENCRYPTED));
    }

    @Test
    void mdmOf_recoveryKeyNotStoredYet_greysLockAndRecoveryKeyAsNotEncrypted() {
        // setup
        Machine machine = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setDiskEncryption(DeviceDiskEncryption.builder().recoveryKeyStored(false).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, NOT_ENCRYPTED),
                notLocked(),
                new MdmDeviceActionAvailability(WIPE),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY, NOT_ENCRYPTED));
    }

    @Test
    void mdmOf_keyStoredWhileTheDriveStillEncrypts_greysOnlyLockAsNotEncrypted() {
        // setup
        Machine machine = encrypted(windows(enrollment(DeviceMdmEnrollmentState.MANAGED)));
        machine.setStatus(DeviceStatus.ONLINE);
        machine.getDiskEncryption().setRequired(true);
        machine.getDiskEncryption().setBitLockerOn(false);
        machine.getDiskEncryption().setConversionStatus(BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS);

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getDiskEncryption().getState()).isEqualTo(DiskEncryptionState.ENCRYPTING);
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, NOT_ENCRYPTED),
                notLocked(),
                new MdmDeviceActionAvailability(WIPE),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY));
    }

    @Test
    void mdmOf_keyStoredAndProtectionNotReported_offersLock() {
        // setup
        Machine machine = encrypted(windows(enrollment(DeviceMdmEnrollmentState.MANAGED)));
        machine.getDiskEncryption().setBitLockerOn(null);

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getActions()).contains(new MdmDeviceActionAvailability(LOCK));
    }

    @Test
    void mdmOf_neverSynced_isPendingAndNotInMdm() {
        // execution
        DeviceMdmResponse mdm = service.mdmOf(windows(null));

        // verifications
        assertThat(mdm.getState()).isEqualTo(MdmEnrollmentState.PENDING);
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.PENDING);
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, NOT_IN_MDM),
                notLocked(),
                new MdmDeviceActionAvailability(WIPE, NOT_IN_MDM),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY, NOT_ENCRYPTED));
    }

    @ParameterizedTest
    @CsvSource({
            "PENDING, PENDING, PENDING",
            "UNENROLLED, UNENROLLED, PENDING",
            "NOT_SUPPORTED, NOT_SUPPORTED, NOT_SUPPORTED",
            "OTHER_MDM, OTHER_MDM, OTHER_MDM"
    })
    void mdmOf_pcNotManaged_showsItsStateAndBlocksLockAndWipeButNotItsRecoveryKey(DeviceMdmEnrollmentState stored,
                                                                                 MdmEnrollmentState state,
                                                                                 DeviceMdmStatus status) {
        // execution
        DeviceMdmResponse mdm = service.mdmOf(encrypted(windows(enrollment(stored))));

        // verifications
        assertThat(mdm.getState()).isEqualTo(state);
        assertThat(mdm.getStatus()).isEqualTo(status);
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, NOT_IN_MDM),
                notLocked(),
                new MdmDeviceActionAvailability(WIPE, NOT_IN_MDM),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY));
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
        Machine machine = encrypted(windows(enrollment(DeviceMdmEnrollmentState.MANAGED)));
        DeviceLock lock = DeviceLock.builder()
                .requestId("lock-1")
                .state(DeviceLockState.LOCK_PENDING)
                .message("Locked by IT")
                .requestedBy("tech@example.com")
                .requestedAt(REQUESTED_AT)
                .build();
        machine.setLock(lock);

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.LOCK_PENDING);
        assertThat(mdm.getState()).isEqualTo(MdmEnrollmentState.MANAGED);
        assertThat(mdm.getLock()).isEqualTo(LockResponse.builder()
                .state(DeviceLockState.LOCK_PENDING)
                .message("Locked by IT")
                .requestedBy("tech@example.com")
                .requestedAt(REQUESTED_AT)
                .build());
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, ACTION_PENDING),
                notLocked(),
                new MdmDeviceActionAvailability(WIPE, ACTION_PENDING),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY));
    }

    @Test
    void mdmOf_locked_offersUnlockAndTheRecoveryKeyAndBlocksCommandsAsLocked() {
        // setup
        Machine machine = encrypted(windows(enrollment(DeviceMdmEnrollmentState.MANAGED)));
        machine.setLock(DeviceLock.builder().state(DeviceLockState.LOCKED).lockedAt(ANSWERED_AT).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.LOCKED);
        assertThat(mdm.getLock().getLockedAt()).isEqualTo(ANSWERED_AT);
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, LOCKED),
                new MdmDeviceActionAvailability(UNLOCK),
                new MdmDeviceActionAvailability(WIPE, LOCKED),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY));
    }

    @Test
    void mdmOf_lockedBeforeItsEnrollmentIsSynced_stillOffersUnlock() {
        // setup
        Machine machine = windows(null);
        machine.setLock(DeviceLock.builder().state(DeviceLockState.LOCKED).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getActions()).contains(new MdmDeviceActionAvailability(UNLOCK), new MdmDeviceActionAvailability(LOCK, NOT_IN_MDM));
    }

    @Test
    void mdmOf_wipePending_winsOverALockAndBlocksActions() {
        // setup
        Machine machine = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setLock(DeviceLock.builder().state(DeviceLockState.LOCKED).build());
        DeviceWipe wipe = DeviceWipe.builder()
                .requestId("wipe-1")
                .state(DeviceWipeState.WIPE_PENDING)
                .requestedBy("tech@example.com")
                .requestedAt(REQUESTED_AT)
                .build();
        machine.setWipe(wipe);

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.WIPE_PENDING);
        assertThat(mdm.getWipe()).isEqualTo(WipeResponse.builder()
                .state(DeviceWipeState.WIPE_PENDING)
                .requestedBy("tech@example.com")
                .requestedAt(REQUESTED_AT)
                .build());
        assertThat(mdm.getActions()).contains(new MdmDeviceActionAvailability(LOCK, ACTION_PENDING), new MdmDeviceActionAvailability(WIPE, ACTION_PENDING));
    }

    @Test
    void mdmOf_wiped_isWipedWhateverFleetLastSaid() {
        // setup
        Machine machine = encrypted(windows(enrollment(DeviceMdmEnrollmentState.MANAGED)));
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).wipedAt(ANSWERED_AT).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getState()).isEqualTo(MdmEnrollmentState.WIPED);
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.WIPED);
        assertThat(mdm.getWipe().getWipedAt()).isEqualTo(ANSWERED_AT);
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, WIPED),
                new MdmDeviceActionAvailability(UNLOCK, WIPED),
                new MdmDeviceActionAvailability(WIPE, WIPED),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY, WIPED));
    }

    @Test
    void mdmOf_wipedWhileALockIsStillRecorded_isWipedNotLocked() {
        // setup
        Machine machine = encrypted(windows(enrollment(DeviceMdmEnrollmentState.MANAGED)));
        machine.setLock(DeviceLock.builder().state(DeviceLockState.LOCKED).build());
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.WIPED);
        assertThat(mdm.getState()).isEqualTo(MdmEnrollmentState.WIPED);
        assertThat(mdm.getActions()).extracting(MdmDeviceActionAvailability::getUnavailableReason)
                .containsOnly(WIPED);
    }

    @Test
    void mdmOf_failedWipe_fallsBackToTheEnrollment() {
        // setup
        Machine machine = encrypted(windows(enrollment(DeviceMdmEnrollmentState.MANAGED)));
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.FAILED).error("Refused by the PC").build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.ENROLLED);
        assertThat(mdm.getWipe().getError()).isEqualTo("Refused by the PC");
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK),
                notLocked(),
                new MdmDeviceActionAvailability(WIPE),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY));
    }

    @ParameterizedTest
    @EnumSource(DeviceMdmEnrollmentState.class)
    void mdmOf_everyStoredState_isServedUnderTheSameName(DeviceMdmEnrollmentState stored) {
        // execution
        DeviceMdmResponse mdm = service.mdmOf(windows(enrollment(stored)));

        // verifications
        assertThat(mdm.getState().name()).isEqualTo(stored.name());
    }

    @Test
    void mdmOf_managedPcFailingToEncrypt_diskEncryptionFailedWithThePcsReason() {
        // setup
        Machine machine = windows(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setStatus(DeviceStatus.ONLINE);
        machine.getMdmEnrollment().setFleetUpdatedAt(ANSWERED_AT);
        machine.setDiskEncryption(DeviceDiskEncryption.builder()
                .required(true)
                .bitLockerOn(false)
                .conversionStatus(BitLockerConversionStatus.FULLY_DECRYPTED)
                .error("TPM not found")
                .keyProtectorId("{0D1A2B3C-0000-4000-8000-000000000001}")
                .requirementUpdatedAt(REQUESTED_AT)
                .build());

        // execution
        DiskEncryptionResponse diskEncryption = service.mdmOf(machine).getDiskEncryption();

        // verifications
        assertThat(diskEncryption.getState()).isEqualTo(DiskEncryptionState.FAILED);
        assertThat(diskEncryption.getError()).isEqualTo("TPM not found");
        assertThat(diskEncryption.getBitLockerOn()).isFalse();
        assertThat(diskEncryption.getKeyProtectorId()).isEqualTo("{0D1A2B3C-0000-4000-8000-000000000001}");
        assertThat(diskEncryption.isRecoveryKeyStored()).isFalse();
        assertThat(diskEncryption.getProtectors()).isEmpty();
        assertThat(diskEncryption.getIncidentId()).isNull();
        assertThat(diskEncryption.getUpdatedAt()).isEqualTo(ANSWERED_AT);
    }

    @Test
    void mdmOf_pcNotInMdmWithAStoredKey_diskEncryptionNotManagedAndKeyStillShown() {
        // execution
        DiskEncryptionResponse diskEncryption = service.mdmOf(encrypted(windows(null))).getDiskEncryption();

        // verifications
        assertThat(diskEncryption.getState()).isEqualTo(DiskEncryptionState.NOT_MANAGED);
        assertThat(diskEncryption.isRecoveryKeyStored()).isTrue();
        assertThat(diskEncryption.getRecoveryKeyStoredAt()).isEqualTo(ENROLLED_AT);
        assertThat(diskEncryption.getError()).isNull();
    }

    @Test
    void mdmOf_recoveryKeyViewed_carriesWhenAndByWhom() {
        // setup
        Machine machine = encrypted(windows(enrollment(DeviceMdmEnrollmentState.MANAGED)));
        machine.getDiskEncryption().setRecoveryKeyLastViewedAt(ANSWERED_AT);
        machine.getDiskEncryption().setRecoveryKeyLastViewedBy("technician");

        // execution
        DiskEncryptionResponse diskEncryption = service.mdmOf(machine).getDiskEncryption();

        // verifications
        assertThat(diskEncryption.getRecoveryKeyLastViewedAt()).isEqualTo(ANSWERED_AT);
        assertThat(diskEncryption.getRecoveryKeyLastViewedByUserId()).isEqualTo("technician");
    }

    @Test
    void mdmOf_lockFailed_carriesWhenAndWhy() {
        // setup
        Machine machine = encrypted(windows(enrollment(DeviceMdmEnrollmentState.MANAGED)));
        machine.setLock(DeviceLock.builder()
                .requestId("lock-1")
                .state(DeviceLockState.LOCK_FAILED)
                .requestedBy("tech@example.com")
                .requestedAt(REQUESTED_AT)
                .failedAt(ANSWERED_AT)
                .error("BitLocker is not protecting the drive")
                .build());

        // execution
        LockResponse lock = service.mdmOf(machine).getLock();

        // verifications
        assertThat(lock.getState()).isEqualTo(DeviceLockState.LOCK_FAILED);
        assertThat(lock.getFailedAt()).isEqualTo(ANSWERED_AT);
        assertThat(lock.getError()).isEqualTo("BitLocker is not protecting the drive");
    }

    @Test
    void mdmOf_wipeFailed_carriesWhen() {
        // setup
        Machine machine = encrypted(windows(enrollment(DeviceMdmEnrollmentState.MANAGED)));
        machine.setWipe(DeviceWipe.builder()
                .requestId("wipe-1")
                .state(DeviceWipeState.FAILED)
                .requestedBy("tech@example.com")
                .requestedAt(REQUESTED_AT)
                .failedAt(ANSWERED_AT)
                .error("refused")
                .build());

        // execution
        WipeResponse wipe = service.mdmOf(machine).getWipe();

        // verifications
        assertThat(wipe.getState()).isEqualTo(DeviceWipeState.FAILED);
        assertThat(wipe.getFailedAt()).isEqualTo(ANSWERED_AT);
        assertThat(wipe.getError()).isEqualTo("refused");
    }

    private Machine windows(DeviceMdmEnrollment enrollment) {
        Machine machine = new Machine();
        machine.setMachineId("m-1");
        machine.setOsType(OsType.WINDOWS);
        machine.setMdmEnrollment(enrollment);
        return machine;
    }

    private DeviceMdmEnrollment enrollment(DeviceMdmEnrollmentState state) {
        return DeviceMdmEnrollment.builder().state(state).build();
    }

    private Machine encrypted(Machine machine) {
        machine.setDiskEncryption(DeviceDiskEncryption.builder()
                .bitLockerOn(true)
                .recoveryKeyStored(true)
                .recoveryKeyStoredAt(ENROLLED_AT)
                .build());
        return machine;
    }

    private MdmDeviceActionAvailability notLocked() {
        return new MdmDeviceActionAvailability(UNLOCK, false, null);
    }

    @Test
    void hasMdm_windowsAlwaysAndAMacOnlyWithSomethingRecorded() {
        // setup
        Machine unknownOs = windows(null);
        unknownOs.setOsType(null);
        unknownOs.setLock(DeviceLock.builder().state(DeviceLockState.LOCKED).build());
        Machine lockedMac = mac(null);
        lockedMac.setLock(DeviceLock.builder().state(DeviceLockState.LOCK_PENDING).build());
        Machine wipedMac = mac(null);
        wipedMac.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());

        // execution / verifications
        assertThat(service.hasMdm(windows(null))).isTrue();
        assertThat(service.hasMdm(mac(null))).isFalse();
        assertThat(service.hasMdm(mac(enrollment(DeviceMdmEnrollmentState.MANAGED)))).isTrue();
        assertThat(service.hasMdm(lockedMac)).isTrue();
        assertThat(service.hasMdm(wipedMac)).isTrue();
        assertThat(service.hasMdm(unknownOs)).isFalse();
    }

    @Test
    void mdmOf_managedMacNotRequiredToEncrypt_offersLockAndWipe() {
        // setup
        Machine machine = mac(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setStatus(DeviceStatus.ONLINE);

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getPlatform()).isEqualTo(MdmPlatform.MAC_OS);
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.ENROLLED);
        assertThat(mdm.getDiskEncryption().getState()).isEqualTo(DiskEncryptionState.NOT_REQUIRED);
        assertThat(mdm.getActions()).containsExactly(new MdmDeviceActionAvailability(LOCK), notLocked(),
                new MdmDeviceActionAvailability(WIPE), new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY, NOT_ENCRYPTED));
    }

    @Test
    void mdmOf_macWithItsKeyStored_encryptedAndOffersTheKey() {
        // setup
        Machine machine = mac(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setStatus(DeviceStatus.ONLINE);
        machine.setDiskEncryption(DeviceDiskEncryption.builder()
                .required(true)
                .recoveryKeyStored(true)
                .recoveryKeyStoredAt(ENROLLED_AT)
                .build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getDiskEncryption().getState()).isEqualTo(DiskEncryptionState.ENCRYPTED);
        assertThat(mdm.getDiskEncryption().getRecoveryKeyStoredAt()).isEqualTo(ENROLLED_AT);
        assertThat(mdm.getDiskEncryption().getBitLockerOn()).isNull();
        assertThat(mdm.getActions()).contains(new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY));
    }

    @ParameterizedTest
    @CsvSource({"LOCK_PENDING, LOCK_PENDING, ACTION_PENDING", "LOCKED, LOCKED, LOCKED"})
    void mdmOf_macWithALockPendingOrInForce_offersItsPin(DeviceLockState lock, DeviceMdmStatus status,
                                                         MdmActionUnavailableReason lockReason) {
        // setup
        Machine machine = mac(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setLock(DeviceLock.builder().state(lock).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(status);
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, lockReason),
                new MdmDeviceActionAvailability(UNLOCK),
                new MdmDeviceActionAvailability(WIPE, lockReason),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY, NOT_ENCRYPTED));
    }

    @Test
    void mdmOf_macWhoseLockFailed_offersLockAgainAndNoPin() {
        // setup
        Machine machine = mac(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setLock(DeviceLock.builder().state(DeviceLockState.LOCK_FAILED).error("Refused").build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.ENROLLED);
        assertThat(mdm.getLock().getError()).isEqualTo("Refused");
        assertThat(mdm.getActions()).containsExactly(new MdmDeviceActionAvailability(LOCK), notLocked(),
                new MdmDeviceActionAvailability(WIPE), new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY, NOT_ENCRYPTED));
    }

    @Test
    void mdmOf_wipedMac_offersNothing() {
        // setup
        Machine machine = mac(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, WIPED),
                new MdmDeviceActionAvailability(UNLOCK, WIPED),
                new MdmDeviceActionAvailability(WIPE, WIPED),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY, WIPED));
    }

    @Test
    void mdmOf_macWithAWipePending_offersNeitherLockNorAnotherWipe() {
        // setup
        Machine machine = mac(enrollment(DeviceMdmEnrollmentState.MANAGED));
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPE_PENDING).build());

        // execution
        DeviceMdmResponse mdm = service.mdmOf(machine);

        // verifications
        assertThat(mdm.getStatus()).isEqualTo(DeviceMdmStatus.WIPE_PENDING);
        assertThat(mdm.getActions()).containsExactly(
                new MdmDeviceActionAvailability(LOCK, MdmActionUnavailableReason.ACTION_PENDING),
                notLocked(),
                new MdmDeviceActionAvailability(WIPE, MdmActionUnavailableReason.ACTION_PENDING),
                new MdmDeviceActionAvailability(VIEW_RECOVERY_KEY, NOT_ENCRYPTED));
    }

    private Machine mac(DeviceMdmEnrollment enrollment) {
        Machine machine = windows(enrollment);
        machine.setOsType(OsType.MAC_OS);
        return machine;
    }
}
