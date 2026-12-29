package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class MdmMachinesTest {

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING", "ONLINE", "OFFLINE", "MANAGED"})
    void isInMdm_enrolledPcOrMacInTheOrganization_inMdm(DeviceStatus status) {
        // execution / verifications
        assertThat(MdmMachines.isInMdm(machine(OsType.WINDOWS, status, DeviceMdmEnrollmentState.MANAGED))).isTrue();
        assertThat(MdmMachines.isInMdm(machine(OsType.MAC_OS, status, DeviceMdmEnrollmentState.MANAGED))).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING_DELETION", "DELETED", "ARCHIVED", "WIPED"})
    void isInMdm_pcLeftTheOrganization_notInMdm(DeviceStatus status) {
        // execution / verifications
        assertThat(MdmMachines.isInMdm(machine(OsType.WINDOWS, status, DeviceMdmEnrollmentState.MANAGED))).isFalse();
    }

    @Test
    void isInMdm_unknownOsNotEnrolledOrWiped_notInMdm() {
        // setup
        Machine wiped = machine(OsType.WINDOWS, DeviceStatus.ONLINE, DeviceMdmEnrollmentState.MANAGED);
        wiped.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());

        // execution / verifications
        assertThat(MdmMachines.isInMdm(machine(null, DeviceStatus.ONLINE, DeviceMdmEnrollmentState.MANAGED))).isFalse();
        assertThat(MdmMachines.isInMdm(machine(OsType.WINDOWS, DeviceStatus.ONLINE, DeviceMdmEnrollmentState.PENDING)))
                .isFalse();
        assertThat(MdmMachines.isInMdm(machine(OsType.WINDOWS, DeviceStatus.ONLINE, null))).isFalse();
        assertThat(MdmMachines.isInMdm(wiped)).isFalse();
    }

    private static Machine machine(OsType osType, DeviceStatus status, DeviceMdmEnrollmentState enrollmentState) {
        Machine machine = new Machine();
        machine.setMachineId("pc-1");
        machine.setOsType(osType);
        machine.setStatus(status);
        if (enrollmentState != null) {
            machine.setMdmEnrollment(DeviceMdmEnrollment.builder().state(enrollmentState).build());
        }
        return machine;
    }
}
