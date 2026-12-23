package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyDeviceCheckerTest {

    private final OsUpdatePolicyDeviceChecker osUpdatePolicyDeviceChecker = new OsUpdatePolicyDeviceChecker();

    @Test
    void selectAssignableMachineIdsAmong_devicesOfEveryKind_manageableWindowsDevicesNoPolicyNamesInTheOrderAsked() {
        // setup
        List<String> machineIds = List.of("machine-9", "machine-8", "machine-1", "machine-2", "machine-3",
                "machine-4", "machine-5", "machine-6", "machine-7");
        List<Machine> machines = List.of(
                machine("machine-1", DeviceStatus.ONLINE), machine("machine-3", DeviceStatus.DELETED),
                machine("machine-4", DeviceStatus.OFFLINE), machine("machine-5", DeviceStatus.ONLINE),
                machine("machine-6", DeviceStatus.ONLINE), machine("machine-7", DeviceStatus.ONLINE),
                machine("machine-8", DeviceStatus.ONLINE), machine("machine-9", DeviceStatus.OFFLINE));
        DeviceOsState stateWithoutManageability = deviceOsState("machine-7", OsPlatform.WINDOWS, null);
        stateWithoutManageability.setManageability(null);
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsState("machine-1", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-3", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-5", OsPlatform.MACOS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-6", OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE),
                stateWithoutManageability,
                deviceOsStateOfAPolicy("machine-8"),
                deviceOsState("machine-9", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE));

        // execution
        List<String> assignableMachineIds =
                osUpdatePolicyDeviceChecker.selectAssignableMachineIdsAmong(machineIds, machines, deviceOsStates, false);

        // verifications
        assertThat(assignableMachineIds).containsExactly("machine-9", "machine-1");
    }

    @Test
    void selectAssignableMachineIdsAmong_moveDevices_deviceOfAPolicyAssignable_notManageableOneNot() {
        // setup
        List<Machine> machines =
                List.of(machine("machine-1", DeviceStatus.ONLINE), machine("machine-2", DeviceStatus.ONLINE));
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsStateOfAPolicy("machine-1"),
                deviceOsState("machine-2", OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE));

        // execution
        List<String> assignableMachineIds = osUpdatePolicyDeviceChecker.selectAssignableMachineIdsAmong(
                List.of("machine-1", "machine-2"), machines, deviceOsStates, true);

        // verifications
        assertThat(assignableMachineIds).containsExactly("machine-1");
    }

    @Test
    void selectAssignableOrMovableMachineIds_policyGiven_devicesOfNoPolicyAndOfOthersWithoutItsOwn() {
        // setup
        DeviceOsState ownDeviceOsState = deviceOsStateOfAPolicy("machine-1");
        ownDeviceOsState.setOsUpdatePolicyId("policy-own");
        DeviceOsState otherDeviceOsState = deviceOsStateOfAPolicy("machine-2");
        otherDeviceOsState.setOsUpdatePolicyId("policy-other");
        List<DeviceOsState> deviceOsStates = List.of(ownDeviceOsState, otherDeviceOsState,
                deviceOsState("machine-3", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-4", OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE));

        // execution
        List<String> ofTheStoredPolicy =
                osUpdatePolicyDeviceChecker.selectAssignableOrMovableMachineIds(deviceOsStates, "policy-own");
        List<String> ofANewPolicy =
                osUpdatePolicyDeviceChecker.selectAssignableOrMovableMachineIds(deviceOsStates, null);

        // verifications
        assertThat(ofTheStoredPolicy).containsExactly("machine-2", "machine-3");
        assertThat(ofANewPolicy).containsExactly("machine-1", "machine-2", "machine-3");
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"ARCHIVED", "PENDING_DELETION", "WIPED"})
    void selectAssignableMachineIdsAmong_frozenDevice_notAssignable(DeviceStatus deviceStatus) {
        // setup
        List<Machine> machines = List.of(machine("machine-1", deviceStatus));
        List<DeviceOsState> deviceOsStates =
                List.of(deviceOsState("machine-1", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE));

        // execution
        List<String> assignableMachineIds = osUpdatePolicyDeviceChecker.selectAssignableMachineIdsAmong(
                List.of("machine-1"), machines, deviceOsStates, false);

        // verifications
        assertThat(assignableMachineIds).isEmpty();
    }

    @Test
    void selectAssignableMachineIdsAmong_noDevice_noDevice() {
        // execution
        List<String> assignableMachineIds =
                osUpdatePolicyDeviceChecker.selectAssignableMachineIdsAmong(List.of(), List.of(), List.of(), false);

        // verifications
        assertThat(assignableMachineIds).isEmpty();
    }

    @Test
    void selectAssignableMachineIds_statesOfEveryKind_manageableWindowsDevicesNoPolicyNames() {
        // setup
        DeviceOsState stateWithoutManageability = deviceOsState("machine-6", OsPlatform.WINDOWS, null);
        stateWithoutManageability.setManageability(null);
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsState("machine-1", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsStateOfAPolicy("machine-2"),
                deviceOsState("machine-3", OsPlatform.MACOS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-4", OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE),
                deviceOsState("machine-5", OsPlatform.WINDOWS, null),
                stateWithoutManageability,
                deviceOsState("machine-7", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE));

        // execution
        List<String> assignableMachineIds = osUpdatePolicyDeviceChecker.selectAssignableMachineIds(deviceOsStates);

        // verifications
        assertThat(assignableMachineIds).containsExactly("machine-1", "machine-7");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = false)
    void selectAssignableMachineIds_agentCannotInstallOsUpdates_notAssignable(Boolean osUpdateInstall) {
        // setup
        DeviceOsState deviceOsState =
                deviceOsState("machine-1", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE);
        deviceOsState.setOsUpdateInstall(osUpdateInstall);

        // execution
        List<String> assignableMachineIds =
                osUpdatePolicyDeviceChecker.selectAssignableMachineIds(List.of(deviceOsState));

        // verifications
        assertThat(assignableMachineIds).isEmpty();
    }

    @Test
    void selectAssignableMachineIds_noStateReported_noDevice() {
        // execution
        List<String> assignableMachineIds = osUpdatePolicyDeviceChecker.selectAssignableMachineIds(List.of());

        // verifications
        assertThat(assignableMachineIds).isEmpty();
    }

    private static Machine machine(String machineId, DeviceStatus deviceStatus) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setStatus(deviceStatus);
        return machine;
    }

    private static DeviceOsState deviceOsState(String machineId, OsPlatform osPlatform,
                                               OsUpdateManageabilityState osUpdateManageabilityState) {
        OsUpdateManageability osUpdateManageability =
                OsUpdateManageability.builder().state(osUpdateManageabilityState).build();
        return DeviceOsState.builder()
                .machineId(machineId).platform(osPlatform).manageability(osUpdateManageability).osUpdateInstall(true)
                .build();
    }

    private static DeviceOsState deviceOsStateOfAPolicy(String machineId) {
        DeviceOsState deviceOsState =
                deviceOsState(machineId, OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE);
        deviceOsState.setOsUpdatePolicyId("policy-laptops");
        return deviceOsState;
    }
}
