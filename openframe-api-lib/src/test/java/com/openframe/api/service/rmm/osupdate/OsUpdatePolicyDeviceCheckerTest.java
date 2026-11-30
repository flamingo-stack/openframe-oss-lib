package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCheckResult;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

class OsUpdatePolicyDeviceCheckerTest {

    private final OsUpdatePolicyDeviceChecker osUpdatePolicyDeviceChecker = new OsUpdatePolicyDeviceChecker();

    @Test
    void checkDevices_devicesOfEveryKind_eachGetsItsResultInTheOrderAsked() {
        // setup
        List<String> machineIds = List.of("machine-8", "machine-1", "machine-2", "machine-3", "machine-4",
                "machine-5", "machine-6", "machine-7");
        List<Machine> machines = List.of(
                machine("machine-1", DeviceStatus.ONLINE), machine("machine-3", DeviceStatus.DELETED),
                machine("machine-4", DeviceStatus.OFFLINE), machine("machine-5", DeviceStatus.ONLINE),
                machine("machine-6", DeviceStatus.ONLINE), machine("machine-7", DeviceStatus.ONLINE),
                machine("machine-8", DeviceStatus.ONLINE));
        DeviceOsState stateWithoutManageability = deviceOsState("machine-7", OsPlatform.WINDOWS, null);
        stateWithoutManageability.setManageability(null);
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsState("machine-1", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-3", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-5", OsPlatform.MACOS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-6", OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE),
                stateWithoutManageability,
                deviceOsState("machine-8", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE));
        List<OsUpdatePolicy> otherOsUpdatePolicies = List.of(
                policy("Laptops", List.of("machine-8")), policy("Old shape", null));

        // execution
        Map<String, OsUpdatePolicyDeviceCheckResult> resultByMachineId =
                osUpdatePolicyDeviceChecker.checkDevices(machineIds, machines, deviceOsStates, otherOsUpdatePolicies);

        // verifications
        assertThat(resultByMachineId).containsExactly(
                entry("machine-8", OsUpdatePolicyDeviceCheckResult.IN_ANOTHER_POLICY),
                entry("machine-1", OsUpdatePolicyDeviceCheckResult.ASSIGNABLE),
                entry("machine-2", OsUpdatePolicyDeviceCheckResult.UNKNOWN),
                entry("machine-3", OsUpdatePolicyDeviceCheckResult.UNKNOWN),
                entry("machine-4", OsUpdatePolicyDeviceCheckResult.NO_OS_REPORT),
                entry("machine-5", OsUpdatePolicyDeviceCheckResult.NOT_WINDOWS),
                entry("machine-6", OsUpdatePolicyDeviceCheckResult.NOT_MANAGEABLE),
                entry("machine-7", OsUpdatePolicyDeviceCheckResult.NOT_MANAGEABLE));
    }

    @Test
    void checkDevices_devicesFailingSeveralChecks_theFirstOfTheChainWins() {
        // setup
        List<String> machineIds = List.of("machine-1", "machine-2", "machine-3", "machine-4");
        List<Machine> machines = List.of(
                machine("machine-1", DeviceStatus.DELETED), machine("machine-2", DeviceStatus.ONLINE),
                machine("machine-3", DeviceStatus.ONLINE), machine("machine-4", DeviceStatus.ONLINE));
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsState("machine-1", OsPlatform.MACOS, OsUpdateManageabilityState.NOT_MANAGEABLE),
                deviceOsState("machine-3", OsPlatform.MACOS, OsUpdateManageabilityState.NOT_MANAGEABLE),
                deviceOsState("machine-4", OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE));
        List<OsUpdatePolicy> otherOsUpdatePolicies = List.of(
                policy("Laptops", List.of("machine-1", "machine-2", "machine-3", "machine-4")));

        // execution
        Map<String, OsUpdatePolicyDeviceCheckResult> resultByMachineId =
                osUpdatePolicyDeviceChecker.checkDevices(machineIds, machines, deviceOsStates, otherOsUpdatePolicies);

        // verifications
        assertThat(resultByMachineId).containsExactly(
                entry("machine-1", OsUpdatePolicyDeviceCheckResult.UNKNOWN),
                entry("machine-2", OsUpdatePolicyDeviceCheckResult.NO_OS_REPORT),
                entry("machine-3", OsUpdatePolicyDeviceCheckResult.NOT_WINDOWS),
                entry("machine-4", OsUpdatePolicyDeviceCheckResult.NOT_MANAGEABLE));
    }

    @Test
    void checkDevices_noDevice_noResult() {
        // execution
        Map<String, OsUpdatePolicyDeviceCheckResult> resultByMachineId =
                osUpdatePolicyDeviceChecker.checkDevices(List.of(), List.of(), List.of(), List.of());

        // verifications
        assertThat(resultByMachineId).isEmpty();
    }

    @Test
    void selectAssignableMachineIds_statesOfEveryKind_manageableWindowsDevicesNoPolicyNames() {
        // setup
        DeviceOsState stateWithoutManageability = deviceOsState("machine-6", OsPlatform.WINDOWS, null);
        stateWithoutManageability.setManageability(null);
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsState("machine-1", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-2", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-3", OsPlatform.MACOS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-4", OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE),
                deviceOsState("machine-5", OsPlatform.WINDOWS, null),
                stateWithoutManageability,
                deviceOsState("machine-7", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE));
        List<OsUpdatePolicy> osUpdatePolicies = List.of(
                policy("Laptops", List.of("machine-2")), policy("Old shape", null));

        // execution
        List<String> assignableMachineIds =
                osUpdatePolicyDeviceChecker.selectAssignableMachineIds(deviceOsStates, osUpdatePolicies);

        // verifications
        assertThat(assignableMachineIds).containsExactly("machine-1", "machine-7");
    }

    @Test
    void selectAssignableMachineIds_noStateReported_noDevice() {
        // execution
        List<String> assignableMachineIds =
                osUpdatePolicyDeviceChecker.selectAssignableMachineIds(List.of(), List.of());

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
                .machineId(machineId).platform(osPlatform).manageability(osUpdateManageability)
                .build();
    }

    private static OsUpdatePolicy policy(String name, List<String> machineIds) {
        return OsUpdatePolicy.builder().id(name).name(name).machineIds(machineIds).build();
    }
}
