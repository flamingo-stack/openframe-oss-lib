package com.openframe.data.document.device;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class MachineTest {

    @Test
    void deviceName_nickname_returnsTheNickname() {
        assertThat(machine("Reception PC", "Anna's laptop", "DESKTOP-4F2K").deviceName()).isEqualTo("Reception PC");
    }

    @Test
    void deviceName_noNickname_returnsTheDisplayName() {
        assertThat(machine(null, "Anna's laptop", "DESKTOP-4F2K").deviceName()).isEqualTo("Anna's laptop");
    }

    @Test
    void deviceName_blankNicknameAndDisplayName_returnsTheHostname() {
        assertThat(machine(" ", "", "DESKTOP-4F2K").deviceName()).isEqualTo("DESKTOP-4F2K");
    }

    @Test
    void deviceName_noNameAtAll_returnsNull() {
        assertThat(machine(null, null, null).deviceName()).isNull();
    }

    @Test
    void mdmChecks_noLockAndNoWipe_areAllFalse() {
        // setup
        Machine machine = new Machine();

        // execution / verifications
        assertThat(machine.isLockPending()).isFalse();
        assertThat(machine.isLocked()).isFalse();
        assertThat(machine.isWipePending()).isFalse();
        assertThat(machine.isWiped()).isFalse();
        assertThat(machine.hasPendingMdmAction()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(DeviceLockState.class)
    void lockChecks_followTheLockState(DeviceLockState state) {
        // setup
        Machine machine = new Machine();
        machine.setLock(DeviceLock.builder().state(state).build());

        // execution / verifications
        assertThat(machine.isLockPending()).isEqualTo(state == DeviceLockState.LOCK_PENDING);
        assertThat(machine.isLocked()).isEqualTo(state == DeviceLockState.LOCKED);
        assertThat(machine.hasPendingMdmAction()).isEqualTo(state == DeviceLockState.LOCK_PENDING);
    }

    @ParameterizedTest
    @EnumSource(DeviceWipeState.class)
    void wipeChecks_followTheWipeState(DeviceWipeState state) {
        // setup
        Machine machine = new Machine();
        machine.setWipe(DeviceWipe.builder().state(state).build());

        // execution / verifications
        assertThat(machine.isWipePending()).isEqualTo(state == DeviceWipeState.WIPE_PENDING);
        assertThat(machine.isWiped()).isEqualTo(state == DeviceWipeState.WIPED);
        assertThat(machine.hasPendingMdmAction()).isEqualTo(state == DeviceWipeState.WIPE_PENDING);
    }

    @Test
    void isMdmManaged_enrollmentNotSynced_isFalse() {
        // execution / verifications
        assertThat(new Machine().isMdmManaged()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(DeviceMdmEnrollmentState.class)
    void isMdmManaged_syncedEnrollment_isTrueOnlyWhenManaged(DeviceMdmEnrollmentState state) {
        // setup
        Machine machine = new Machine();
        machine.setMdmEnrollment(DeviceMdmEnrollment.builder().state(state).build());

        // execution / verifications
        assertThat(machine.isMdmManaged()).isEqualTo(state == DeviceMdmEnrollmentState.MANAGED);
    }

    @Test
    void isBitLockerReportedOff_noDiskEncryptionReported_isFalse() {
        // execution / verifications
        assertThat(new Machine().isBitLockerReportedOff()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, false", ", false"})
    void isBitLockerReportedOff_onlyWhenThePcReportedItOff(Boolean bitLockerOn, boolean expected) {
        // setup
        Machine machine = new Machine();
        machine.setDiskEncryption(DeviceDiskEncryption.builder().bitLockerOn(bitLockerOn).build());

        // execution / verifications
        assertThat(machine.isBitLockerReportedOff()).isEqualTo(expected);
    }

    @Test
    void hasRecoveryKeyStored_noDiskEncryptionReported_isFalse() {
        // execution / verifications
        assertThat(new Machine().hasRecoveryKeyStored()).isFalse();
    }

    @Test
    void hasRecoveryKeyStored_keyStored_isTrue() {
        // setup
        Machine machine = new Machine();
        machine.setDiskEncryption(DeviceDiskEncryption.builder().recoveryKeyStored(true).build());

        // execution / verifications
        assertThat(machine.hasRecoveryKeyStored()).isTrue();
    }

    @Test
    void hasRecoveryKeyStored_encryptionReportedWithoutAKey_isFalse() {
        // setup
        Machine machine = new Machine();
        machine.setDiskEncryption(DeviceDiskEncryption.builder().recoveryKeyStored(false).build());

        // execution / verifications
        assertThat(machine.hasRecoveryKeyStored()).isFalse();
    }

    private static Machine machine(String nickname, String displayName, String hostname) {
        Machine machine = new Machine();
        machine.setNickname(nickname);
        machine.setDisplayName(displayName);
        machine.setHostname(hostname);
        return machine;
    }
}
