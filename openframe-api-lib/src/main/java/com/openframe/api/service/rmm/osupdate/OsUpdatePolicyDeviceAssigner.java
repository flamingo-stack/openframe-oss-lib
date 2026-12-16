package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.nats.osupdate.OsUpdateRestartPromptService;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// The policy of a device is stored with the device: DeviceOsState.osUpdatePolicyId.
@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyDeviceAssigner {

    private final TenantIdProvider tenantIdProvider;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final OsUpdatePolicyValidator osUpdatePolicyValidator;
    private final OsUpdateRestartPromptService osUpdateRestartPromptService;

    // machineIds: the devices the policy names from now on. storedMachineIds: the devices it names now.
    public void replaceDevices(String osUpdatePolicyId, List<String> machineIds, List<String> storedMachineIds) {
        Set<String> wantedMachineIds = new HashSet<>(machineIds);
        Set<String> namedMachineIds = new HashSet<>(storedMachineIds);
        List<String> addedMachineIds = machineIds.stream()
                .filter(machineId -> !namedMachineIds.contains(machineId))
                .toList();
        List<String> removedMachineIds = storedMachineIds.stream()
                .filter(machineId -> !wantedMachineIds.contains(machineId))
                .toList();
        assignDevices(osUpdatePolicyId, addedMachineIds);
        releaseDevices(osUpdatePolicyId, removedMachineIds);
    }

    public void assignDevices(String osUpdatePolicyId, Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return;
        }
        List<DeviceOsState> deviceOsStates = findDeviceOsStates(machineIds);
        verifyNoDeviceOfAnotherPolicy(osUpdatePolicyId, deviceOsStates);
        deviceOsStates.forEach(deviceOsState -> deviceOsState.setOsUpdatePolicyId(osUpdatePolicyId));
        holdDeadlineRestartsAgain(deviceOsStates);
        saveDeviceOsStates(deviceOsStates);
    }

    // Only the devices the policy still names: a device another policy took meanwhile keeps that policy.
    public void releaseDevices(String osUpdatePolicyId, Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return;
        }
        List<DeviceOsState> deviceOsStates = findDeviceOsStates(machineIds).stream()
                .filter(deviceOsState -> osUpdatePolicyId.equals(deviceOsState.getOsUpdatePolicyId()))
                .toList();
        deviceOsStates.forEach(deviceOsState -> deviceOsState.setOsUpdatePolicyId(null));
        holdDeadlineRestartsAgain(deviceOsStates);
        saveDeviceOsStates(deviceOsStates);
    }

    // The restart deadline or countdown of the policy changed: the devices it still names hold their restart again.
    public void holdDeadlineRestartsAgain(String osUpdatePolicyId, Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return;
        }
        List<DeviceOsState> deviceOsStates = findDeviceOsStates(machineIds).stream()
                .filter(deviceOsState -> osUpdatePolicyId.equals(deviceOsState.getOsUpdatePolicyId()))
                .filter(deviceOsState -> deviceOsState.getRestartPrompt() != null)
                .toList();
        holdDeadlineRestartsAgain(deviceOsStates);
        saveDeviceOsStates(deviceOsStates);
    }

    private void holdDeadlineRestartsAgain(List<DeviceOsState> deviceOsStates) {
        deviceOsStates.forEach(osUpdateRestartPromptService::holdDeadlineRestartAgain);
    }

    // The validator and the planner read the devices before the save: a device another policy took in between
    // is caught here, a device that changes after this read fails the save on its version.
    private void verifyNoDeviceOfAnotherPolicy(String osUpdatePolicyId, List<DeviceOsState> deviceOsStates) {
        List<DeviceOsState> deviceOsStatesOfAnotherPolicy = deviceOsStates.stream()
                .filter(deviceOsState -> isOfAnotherPolicy(deviceOsState, osUpdatePolicyId))
                .toList();
        if (deviceOsStatesOfAnotherPolicy.isEmpty()) {
            return;
        }
        List<OsUpdatePolicy> otherOsUpdatePolicies = findOtherPolicies(osUpdatePolicyId);
        osUpdatePolicyValidator.verifyNoDeviceOfAnotherPolicy(deviceOsStatesOfAnotherPolicy, otherOsUpdatePolicies);
        throw new OsUpdatePolicyConflictException("Another policy already names one of the devices");
    }

    private static boolean isOfAnotherPolicy(DeviceOsState deviceOsState, String osUpdatePolicyId) {
        String namingOsUpdatePolicyId = deviceOsState.getOsUpdatePolicyId();
        boolean named = namingOsUpdatePolicyId != null;
        boolean ofThisPolicy = osUpdatePolicyId.equals(namingOsUpdatePolicyId);
        return named && !ofThisPolicy;
    }

    // WARNING: the devices are saved one by one. A device that reported or joined a policy since it was read
    // fails the save: the devices saved before it are stored.
    private void saveDeviceOsStates(List<DeviceOsState> deviceOsStates) {
        try {
            deviceOsStateRepository.saveAll(deviceOsStates);
        } catch (OptimisticLockingFailureException changedMeanwhile) {
            throw new OsUpdatePolicyConflictException("A device changed meanwhile: ask again");
        }
    }

    private List<DeviceOsState> findDeviceOsStates(Collection<String> machineIds) {
        String tenantId = tenantIdProvider.getTenantId();
        return deviceOsStateRepository.findByTenantIdAndMachineIdIn(tenantId, machineIds);
    }

    private List<OsUpdatePolicy> findOtherPolicies(String osUpdatePolicyId) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdatePolicy> osUpdatePolicies = osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(tenantId);
        return osUpdatePolicies.stream()
                .filter(other -> !other.getId().equals(osUpdatePolicyId))
                .toList();
    }
}
