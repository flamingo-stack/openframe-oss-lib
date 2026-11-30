package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.api.exception.OsUpdatePolicyNotFoundException;
import com.openframe.api.mapper.OsUpdatePolicyResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.audit.Audited;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_POLICY_CREATE;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_POLICY_DELETE;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_POLICY_UPDATE;

@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyService {

    private final TenantIdProvider tenantIdProvider;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final OsUpdatePolicyValidator osUpdatePolicyValidator;
    private final OsUpdatePolicyDeviceChecker osUpdatePolicyDeviceChecker;
    private final OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper;
    private final DeviceService deviceService;
    private final DeviceOsStateRepository deviceOsStateRepository;

    public List<OsUpdatePolicyResponse> listPolicies() {
        return findPolicies().stream().map(osUpdatePolicyResponseMapper::toResponse).toList();
    }

    public OsUpdatePolicyResponse getPolicy(String id) {
        return osUpdatePolicyResponseMapper.toResponse(requirePolicy(id));
    }

    // Null = no policy names the device.
    public OsUpdatePolicyResponse findPolicyOfDevice(String machineId) {
        deviceService.verifyExists(machineId);
        List<OsUpdatePolicy> osUpdatePolicies = osUpdatePolicyRepository.findByTenantIdAndMachineIdsContaining(
                tenantIdProvider.getTenantId(), machineId);
        return osUpdatePolicies.stream()
                .findFirst()
                .map(osUpdatePolicyResponseMapper::toResponse)
                .orElse(null);
    }

    public CountedGenericQueryResult<Machine> queryAssignableDevices(CursorPaginationCriteria cursorPaginationCriteria,
                                                                     String search, SortInput sortInput) {
        String tenantId = tenantIdProvider.getTenantId();
        List<DeviceOsState> deviceOsStates = deviceOsStateRepository.findByTenantId(tenantId);
        List<OsUpdatePolicy> osUpdatePolicies = findPolicies();
        List<String> assignableMachineIds =
                osUpdatePolicyDeviceChecker.selectAssignableMachineIds(deviceOsStates, osUpdatePolicies);
        return deviceService.queryDevicesAmong(assignableMachineIds, null, cursorPaginationCriteria, search, sortInput);
    }

    // Counts the Windows devices that reported their OS, each once: with its policy if a policy names it,
    // otherwise as a device a policy can take or as one it cannot. No organization = every device.
    public OsUpdatePolicyDeviceCounts countDevices(List<String> organizationIds) {
        List<DeviceOsState> windowsDeviceOsStates = findWindowsDeviceOsStates(organizationIds);
        List<OsUpdatePolicy> osUpdatePolicies = findPolicies();
        List<String> assignableMachineIds =
                osUpdatePolicyDeviceChecker.selectAssignableMachineIds(windowsDeviceOsStates, osUpdatePolicies);
        Set<String> noPolicyMachineIds = new HashSet<>(assignableMachineIds);
        Map<String, OsUpdatePolicy> osUpdatePolicyByMachineId = toPolicyByMachineId(osUpdatePolicies);
        Set<String> enabledPolicyIds = new HashSet<>();
        int enabledPolicyDeviceCount = 0;
        int disabledPolicyDeviceCount = 0;
        int noPolicyDeviceCount = 0;
        int notManageableDeviceCount = 0;
        for (DeviceOsState windowsDeviceOsState : windowsDeviceOsStates) {
            String machineId = windowsDeviceOsState.getMachineId();
            OsUpdatePolicy osUpdatePolicy = osUpdatePolicyByMachineId.get(machineId);
            if (isEnabledPolicy(osUpdatePolicy)) {
                enabledPolicyDeviceCount++;
                enabledPolicyIds.add(osUpdatePolicy.getId());
            } else if (isDisabledPolicy(osUpdatePolicy)) {
                disabledPolicyDeviceCount++;
            } else if (noPolicyMachineIds.contains(machineId)) {
                noPolicyDeviceCount++;
            } else {
                notManageableDeviceCount++;
            }
        }
        return OsUpdatePolicyDeviceCounts.builder()
                .deviceCount(windowsDeviceOsStates.size())
                .enabledPolicyDeviceCount(enabledPolicyDeviceCount)
                .enabledPolicyCount(enabledPolicyIds.size())
                .disabledPolicyDeviceCount(disabledPolicyDeviceCount)
                .noPolicyDeviceCount(noPolicyDeviceCount)
                .notManageableDeviceCount(notManageableDeviceCount)
                .build();
    }

    @Audited(action = OS_UPDATE_POLICY_CREATE, targetId = "#result.id", targetName = "#osUpdatePolicyInput.name")
    public OsUpdatePolicyResponse createPolicy(OsUpdatePolicyInput osUpdatePolicyInput) {
        validate(osUpdatePolicyInput, List.of(), findPolicies());
        Instant now = Instant.now();
        OsUpdatePolicy osUpdatePolicy = OsUpdatePolicy.builder()
                .tenantId(tenantIdProvider.getTenantId())
                .createdAt(now)
                .build();
        return save(osUpdatePolicy, osUpdatePolicyInput, now);
    }

    // Replaces the policy as a whole.
    @Audited(action = OS_UPDATE_POLICY_UPDATE, targetId = "#id")
    public OsUpdatePolicyResponse updatePolicy(String id, OsUpdatePolicyInput osUpdatePolicyInput) {
        OsUpdatePolicy osUpdatePolicy = requirePolicy(id);
        List<OsUpdatePolicy> otherOsUpdatePolicies = findOtherPolicies(id);
        List<String> storedMachineIds = osUpdatePolicy.getMachineIds() == null
                ? List.of() : osUpdatePolicy.getMachineIds();
        validate(osUpdatePolicyInput, storedMachineIds, otherOsUpdatePolicies);
        return save(osUpdatePolicy, osUpdatePolicyInput, Instant.now());
    }

    @Audited(action = OS_UPDATE_POLICY_DELETE, targetId = "#id")
    public void deletePolicy(String id) {
        osUpdatePolicyRepository.delete(requirePolicy(id));
    }

    private OsUpdatePolicyResponse save(OsUpdatePolicy osUpdatePolicy, OsUpdatePolicyInput osUpdatePolicyInput,
                                        Instant now) {
        Long restartDeadlineSeconds = osUpdatePolicyInput.getRestartDeadlineSeconds();
        // The countdown runs at the deadline: without a deadline it is not kept.
        Integer restartCountdownSeconds =
                restartDeadlineSeconds == null ? null : osUpdatePolicyInput.getRestartCountdownSeconds();
        osUpdatePolicy.setName(osUpdatePolicyInput.getName());
        osUpdatePolicy.setEnabled(osUpdatePolicyInput.isEnabled());
        osUpdatePolicy.setRestartDeadlineSeconds(restartDeadlineSeconds);
        osUpdatePolicy.setRestartCountdownSeconds(restartCountdownSeconds);
        osUpdatePolicy.setInstallWindow(osUpdatePolicyInput.getInstallWindow());
        osUpdatePolicy.setDaysAfterRelease(osUpdatePolicyInput.getDaysAfterRelease());
        osUpdatePolicy.setSecurityOnly(osUpdatePolicyInput.isSecurityOnly());
        osUpdatePolicy.setIncidentSettings(osUpdatePolicyInput.getIncidentSettings());
        osUpdatePolicy.setMachineIds(osUpdatePolicyInput.getMachineIds());
        osUpdatePolicy.setUpdatedAt(now);
        OsUpdatePolicy savedOsUpdatePolicy = saveUnlessDeviceTaken(osUpdatePolicy);
        return osUpdatePolicyResponseMapper.toResponse(savedOsUpdatePolicy);
    }

    // The validator reads the other policies before the save; a policy saved in between is caught by the
    // unique index on the devices.
    private OsUpdatePolicy saveUnlessDeviceTaken(OsUpdatePolicy osUpdatePolicy) {
        try {
            return osUpdatePolicyRepository.save(osUpdatePolicy);
        } catch (DuplicateKeyException duplicateKeyException) {
            String id = osUpdatePolicy.getId();
            List<String> machineIds = osUpdatePolicy.getMachineIds();
            List<OsUpdatePolicy> otherOsUpdatePolicies = findOtherPolicies(id);
            osUpdatePolicyValidator.verifyNoDeviceOfAnotherPolicy(machineIds, otherOsUpdatePolicies);
            throw new OsUpdatePolicyConflictException("Another policy already names one of the devices");
        }
    }

    // A device the stored policy already names stays, whatever became of it since: only the added ones are checked.
    private void validate(OsUpdatePolicyInput osUpdatePolicyInput, List<String> storedMachineIds,
                          List<OsUpdatePolicy> otherOsUpdatePolicies) {
        List<String> machineIds = osUpdatePolicyInput.getMachineIds() == null
                ? List.of() : osUpdatePolicyInput.getMachineIds();
        List<String> addedMachineIds = machineIds.stream()
                .filter(machineId -> !storedMachineIds.contains(machineId))
                .toList();
        List<Machine> addedMachines = List.of();
        List<DeviceOsState> addedDeviceOsStates = List.of();
        if (!addedMachineIds.isEmpty()) {
            String tenantId = tenantIdProvider.getTenantId();
            addedMachines = deviceService.findByMachineIds(addedMachineIds);
            addedDeviceOsStates = deviceOsStateRepository.findByTenantIdAndMachineIdIn(tenantId, addedMachineIds);
        }
        osUpdatePolicyValidator.validate(
                osUpdatePolicyInput, otherOsUpdatePolicies, addedMachineIds, addedMachines, addedDeviceOsStates);
    }

    // WARNING: only devices that are not deleted: the device listing drops the deleted ones, and the counts must
    // match the lists they stand next to. No organization = the devices of every organization.
    private List<DeviceOsState> findWindowsDeviceOsStates(List<String> organizationIds) {
        String tenantId = tenantIdProvider.getTenantId();
        List<String> organizationIdsOrEvery = organizationIds == null ? List.of() : organizationIds;
        List<String> existingMachineIds = deviceService.findDeviceIdsOfOrganizations(organizationIdsOrEvery);
        return deviceOsStateRepository.findByTenantIdAndPlatformAndMachineIdIn(
                tenantId, OsPlatform.WINDOWS, existingMachineIds);
    }

    private static boolean isEnabledPolicy(OsUpdatePolicy osUpdatePolicy) {
        return osUpdatePolicy != null && osUpdatePolicy.isEnabled();
    }

    private static boolean isDisabledPolicy(OsUpdatePolicy osUpdatePolicy) {
        return osUpdatePolicy != null && !osUpdatePolicy.isEnabled();
    }

    // A policy stored before the device list moved to the top level has no list.
    private Map<String, OsUpdatePolicy> toPolicyByMachineId(List<OsUpdatePolicy> osUpdatePolicies) {
        Map<String, OsUpdatePolicy> osUpdatePolicyByMachineId = new HashMap<>();
        for (OsUpdatePolicy osUpdatePolicy : osUpdatePolicies) {
            List<String> machineIds = osUpdatePolicy.getMachineIds() == null
                    ? List.of() : osUpdatePolicy.getMachineIds();
            machineIds.forEach(machineId -> osUpdatePolicyByMachineId.put(machineId, osUpdatePolicy));
        }
        return osUpdatePolicyByMachineId;
    }

    // id null = a policy that is not stored yet: every policy is another one.
    private List<OsUpdatePolicy> findOtherPolicies(String id) {
        return findPolicies().stream()
                .filter(other -> !other.getId().equals(id))
                .toList();
    }

    private List<OsUpdatePolicy> findPolicies() {
        return osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(tenantIdProvider.getTenantId());
    }

    private OsUpdatePolicy requirePolicy(String id) {
        return osUpdatePolicyRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), id)
                .orElseThrow(() -> new OsUpdatePolicyNotFoundException("OS update policy not found: " + id));
    }
}
