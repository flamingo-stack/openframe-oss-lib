package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class WindowsMdmMachinesTest {

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING", "ONLINE", "OFFLINE", "MANAGED"})
    void isInMdm_enrolledWindowsPcInTheOrganization_inMdm(DeviceStatus status) {
        // execution / verifications
        assertThat(WindowsMdmMachines.isInMdm(machine(OsType.WINDOWS, status, DeviceMdmEnrollmentState.MANAGED))).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING_DELETION", "DELETED", "ARCHIVED", "WIPED"})
    void isInMdm_pcLeftTheOrganization_notInMdm(DeviceStatus status) {
        // execution / verifications
        assertThat(WindowsMdmMachines.isInMdm(machine(OsType.WINDOWS, status, DeviceMdmEnrollmentState.MANAGED))).isFalse();
    }

    @Test
    void isInMdm_notWindowsNotEnrolledOrWiped_notInMdm() {
        // setup
        Machine wiped = machine(OsType.WINDOWS, DeviceStatus.ONLINE, DeviceMdmEnrollmentState.MANAGED);
        wiped.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());

        // execution / verifications
        assertThat(WindowsMdmMachines.isInMdm(machine(OsType.MAC_OS, DeviceStatus.ONLINE, DeviceMdmEnrollmentState.MANAGED)))
                .isFalse();
        assertThat(WindowsMdmMachines.isInMdm(machine(OsType.WINDOWS, DeviceStatus.ONLINE, DeviceMdmEnrollmentState.PENDING)))
                .isFalse();
        assertThat(WindowsMdmMachines.isInMdm(machine(OsType.WINDOWS, DeviceStatus.ONLINE, null))).isFalse();
        assertThat(WindowsMdmMachines.isInMdm(wiped)).isFalse();
    }

    @Test
    void inMdm_theSameRuleAsAQueryOfTheTenant() {
        // execution
        Document query = WindowsMdmMachines.inMdm("tenant-1").getCriteriaObject();

        // verifications
        assertThat(query.get("tenantId")).isEqualTo("tenant-1");
        assertThat(query.get("osType")).isEqualTo("WINDOWS");
        assertThat(query.get("status", Document.class).get("$in"))
                .isEqualTo(WindowsDiskEncryptionHosts.IN_ORGANIZATION.stream().map(Enum::name).toList());
        assertThat(query.get("mdmEnrollment.state")).isEqualTo("MANAGED");
        assertThat(query.get("wipe.state", Document.class).get("$ne")).isEqualTo("WIPED");
    }

    @Test
    void inMdm_withoutATenant_theSameRuleForEveryTenant() {
        // execution
        Document query = WindowsMdmMachines.inMdm().getCriteriaObject();

        // verifications
        assertThat(query).doesNotContainKey("tenantId");
        assertThat(query.get("osType")).isEqualTo("WINDOWS");
        assertThat(query.get("mdmEnrollment.state")).isEqualTo("MANAGED");
        assertThat(query.get("wipe.state", Document.class).get("$ne")).isEqualTo("WIPED");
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
