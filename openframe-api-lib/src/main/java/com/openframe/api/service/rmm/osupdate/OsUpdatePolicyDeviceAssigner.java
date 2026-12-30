package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateRestartPrompt;
import com.openframe.data.nats.osupdate.OsUpdatePolicyStateService;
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
import java.util.Objects;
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
    private final OsUpdateDeliveryRefresher osUpdateDeliveryRefresher;
    private final OsUpdatePolicyStateService osUpdatePolicyStateService;

    // machineIds: the devices the policy names from now on. storedMachineIds: the devices it names now.
    public void replaceDevices(String osUpdatePolicyId, List<String> machineIds, List<String> storedMachineIds) {
        List<String> addedMachineIds = selectMissing(machineIds, storedMachineIds);
        List<String> removedMachineIds = selectMissing(storedMachineIds, machineIds);
        assignDevices(osUpdatePolicyId, addedMachineIds);
        releaseDevices(osUpdatePolicyId, removedMachineIds);
    }

    // As replaceDevices, but an added device of another policy leaves that policy instead of being refused.
    public void replaceAndMoveDevices(String osUpdatePolicyId, List<String> machineIds, List<String> storedMachineIds) {
        List<String> addedMachineIds = selectMissing(machineIds, storedMachineIds);
        List<String> removedMachineIds = selectMissing(storedMachineIds, machineIds);
        moveDevices(osUpdatePolicyId, addedMachineIds);
        releaseDevices(osUpdatePolicyId, removedMachineIds);
    }

    private static List<String> selectMissing(List<String> machineIds, List<String> presentMachineIds) {
        Set<String> presentIds = new HashSet<>(presentMachineIds);
        return machineIds.stream()
                .filter(machineId -> !presentIds.contains(machineId))
                .toList();
    }

    // A device of another policy is refused.
    public void assignDevices(String osUpdatePolicyId, Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return;
        }
        List<DeviceOsState> deviceOsStates = findDeviceOsStates(machineIds);
        List<DeviceOsState> deviceOsStatesOfAnotherPolicy = selectOfAnotherPolicy(deviceOsStates, osUpdatePolicyId);
        verifyNoDeviceOfAnotherPolicy(osUpdatePolicyId, deviceOsStatesOfAnotherPolicy);
        savePolicyOfDevices(osUpdatePolicyId, deviceOsStates);
    }

    // A device of another policy leaves that policy.
    private void moveDevices(String osUpdatePolicyId, Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return;
        }
        List<DeviceOsState> deviceOsStates = findDeviceOsStates(machineIds);
        List<DeviceOsState> deviceOsStatesOfAnotherPolicy = selectOfAnotherPolicy(deviceOsStates, osUpdatePolicyId);
        savePolicyOfDevices(osUpdatePolicyId, deviceOsStates);
        withdrawInstalls(deviceOsStatesOfAnotherPolicy, OsUpdateDeliveryRefresher.MOVED_TO_ANOTHER_POLICY);
    }

    private static List<DeviceOsState> selectOfAnotherPolicy(List<DeviceOsState> deviceOsStates,
                                                             String osUpdatePolicyId) {
        return deviceOsStates.stream()
                .filter(deviceOsState -> isOfAnotherPolicy(deviceOsState, osUpdatePolicyId))
                .toList();
    }

    private void savePolicyOfDevices(String osUpdatePolicyId, List<DeviceOsState> deviceOsStates) {
        deviceOsStates.forEach(deviceOsState -> deviceOsState.setOsUpdatePolicyId(osUpdatePolicyId));
        saveDeviceOsStates(deviceOsStates);
        sendPolicyState(deviceOsStates);
        holdDeadlineRestartsAgain(deviceOsStates);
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
        saveDeviceOsStates(deviceOsStates);
        sendPolicyState(deviceOsStates);
        holdDeadlineRestartsAgain(deviceOsStates);
        withdrawInstalls(deviceOsStates, OsUpdateDeliveryRefresher.LEFT_THE_POLICY);
    }

    private void sendPolicyState(List<DeviceOsState> deviceOsStates) {
        List<String> machineIds = toMachineIds(deviceOsStates);
        osUpdatePolicyStateService.sendToDevices(machineIds);
    }

    // The installs the policy ordered, not the ones a technician asked for.
    private void withdrawInstalls(List<DeviceOsState> deviceOsStates, String reason) {
        List<String> machineIds = toMachineIds(deviceOsStates);
        osUpdateDeliveryRefresher.withdrawOfPolicy(machineIds, reason);
    }

    private static List<String> toMachineIds(List<DeviceOsState> deviceOsStates) {
        return deviceOsStates.stream()
                .map(DeviceOsState::getMachineId)
                .toList();
    }

    // The devices the policy still names whose restart is held for another deadline or countdown than the policy's
    // hold it again. Compared with each device, not with the policy saved before: a retry finishes a change a
    // failure left half done.
    public void holdDeadlineRestartsAgain(OsUpdatePolicy osUpdatePolicy, Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return;
        }
        String osUpdatePolicyId = osUpdatePolicy.getId();
        List<DeviceOsState> deviceOsStates = findDeviceOsStates(machineIds).stream()
                .filter(deviceOsState -> osUpdatePolicyId.equals(deviceOsState.getOsUpdatePolicyId()))
                .filter(deviceOsState -> isHeldForAnotherRestart(deviceOsState, osUpdatePolicy))
                .toList();
        holdDeadlineRestartsAgain(deviceOsStates);
    }

    // WARNING: only after the device's policy is saved: a save that lost a race must leave the held restart as it is.
    private void holdDeadlineRestartsAgain(List<DeviceOsState> deviceOsStates) {
        List<DeviceOsState> promptedDeviceOsStates = deviceOsStates.stream()
                .filter(deviceOsState -> deviceOsState.getRestartPrompt() != null)
                .toList();
        if (promptedDeviceOsStates.isEmpty()) {
            return;
        }
        promptedDeviceOsStates.forEach(osUpdateRestartPromptService::holdDeadlineRestartAgain);
        saveDeviceOsStates(promptedDeviceOsStates);
    }

    private static boolean isHeldForAnotherRestart(DeviceOsState deviceOsState, OsUpdatePolicy osUpdatePolicy) {
        OsUpdateRestartPrompt restartPrompt = deviceOsState.getRestartPrompt();
        if (restartPrompt == null) {
            return false;
        }
        boolean sameDeadline =
                Objects.equals(restartPrompt.getRestartDeadlineSeconds(), osUpdatePolicy.getRestartDeadlineSeconds());
        boolean sameCountdown =
                Objects.equals(restartPrompt.getRestartCountdownSeconds(), osUpdatePolicy.getRestartCountdownSeconds());
        return !sameDeadline || !sameCountdown;
    }

    // The validator and the planner read the devices before the save: a device another policy took in between
    // is caught here, a device that changes after this read fails the save on its version.
    private void verifyNoDeviceOfAnotherPolicy(String osUpdatePolicyId,
                                               List<DeviceOsState> deviceOsStatesOfAnotherPolicy) {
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
