package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesCriteria;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.api.exception.OsUpdatePolicyNotFoundException;
import com.openframe.api.mapper.OsUpdatePolicyResponseMapper;
import com.openframe.api.mapper.OsUpdatePolicyTurnOnResponseMapper;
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
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
    private final OsUpdatePolicyTurnOnPlanner osUpdatePolicyTurnOnPlanner;
    private final OsUpdatePolicyTurnOnResponseMapper osUpdatePolicyTurnOnResponseMapper;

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

    public CountedGenericQueryResult<Machine> queryAssignableDevices(DeviceFilterCriteria deviceFilterCriteria,
                                                                     CursorPaginationCriteria cursorPaginationCriteria,
                                                                     String search, SortInput sortInput) {
        List<String> assignableMachineIds = findAssignableMachineIds();
        return deviceService.queryDevicesAmong(
                assignableMachineIds, deviceFilterCriteria, cursorPaginationCriteria, search, sortInput);
    }

    public DeviceFilters getAssignableDeviceFilters(DeviceFilterCriteria deviceFilterCriteria, String search) {
        List<String> assignableMachineIds = findAssignableMachineIds();
        return deviceService.getDeviceFiltersAmong(assignableMachineIds, deviceFilterCriteria, search);
    }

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

    // osUpdatePolicyAllAssignableDevicesCriteria: Add All Devices. Null = only the devices of the input.
    @Audited(action = OS_UPDATE_POLICY_CREATE, targetId = "#result.id", targetName = "#osUpdatePolicyInput.name")
    public OsUpdatePolicyResponse createPolicy(
            OsUpdatePolicyInput osUpdatePolicyInput,
            OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria) {
        List<String> allAssignableMachineIds = findAllAssignableMachineIds(osUpdatePolicyAllAssignableDevicesCriteria);
        boolean allAssignableDevicesAsked = osUpdatePolicyAllAssignableDevicesCriteria != null;
        List<OsUpdatePolicy> osUpdatePolicies = findPolicies();
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = OsUpdatePolicyValidationContext.builder()
                .osUpdatePolicyInput(osUpdatePolicyInput)
                .allAssignableDevicesAsked(allAssignableDevicesAsked)
                .allAssignableMachineIds(allAssignableMachineIds)
                .otherOsUpdatePolicies(osUpdatePolicies)
                .build();
        validate(osUpdatePolicyValidationContext, List.of());
        Instant now = Instant.now();
        OsUpdatePolicy osUpdatePolicy = OsUpdatePolicy.builder()
                .tenantId(tenantIdProvider.getTenantId())
                .createdAt(now)
                .build();
        return save(osUpdatePolicy, osUpdatePolicyInput, allAssignableMachineIds, now);
    }

    // Replaces the policy as a whole. osUpdatePolicyAllAssignableDevicesCriteria: as in createPolicy.
    @Audited(action = OS_UPDATE_POLICY_UPDATE, targetId = "#id")
    public OsUpdatePolicyResponse updatePolicy(
            String id, OsUpdatePolicyInput osUpdatePolicyInput,
            OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria) {
        OsUpdatePolicy osUpdatePolicy = requirePolicy(id);
        List<OsUpdatePolicy> otherOsUpdatePolicies = findOtherPolicies(id);
        List<String> storedMachineIds = osUpdatePolicy.getMachineIds() == null
                ? List.of() : osUpdatePolicy.getMachineIds();
        List<String> allAssignableMachineIds = findAllAssignableMachineIds(osUpdatePolicyAllAssignableDevicesCriteria);
        boolean allAssignableDevicesAsked = osUpdatePolicyAllAssignableDevicesCriteria != null;
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = OsUpdatePolicyValidationContext.builder()
                .osUpdatePolicyInput(osUpdatePolicyInput)
                .allAssignableDevicesAsked(allAssignableDevicesAsked)
                .allAssignableMachineIds(allAssignableMachineIds)
                .otherOsUpdatePolicies(otherOsUpdatePolicies)
                .build();
        validate(osUpdatePolicyValidationContext, storedMachineIds);
        return save(osUpdatePolicy, osUpdatePolicyInput, allAssignableMachineIds, Instant.now());
    }

    @Audited(action = OS_UPDATE_POLICY_DELETE, targetId = "#id")
    public void deletePolicy(String id) {
        osUpdatePolicyRepository.delete(requirePolicy(id));
    }

    // "Turn On for All": what turnOnForAll would do now with the Windows devices no policy names.
    // organizationIds: only the devices of these organizations; null or empty = of every organization.
    public OsUpdatePolicyTurnOnPreviewResponse previewTurnOnForAll(List<String> organizationIds) {
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = planTurnOnForAll(organizationIds);
        return osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan);
    }

    // "Turn On for All": the policies the devices joined, the new ones too. Empty = no device to place.
    // WARNING: the policies are saved one by one. When a policy or a device changed since the plan was made, the
    // save fails: the policies saved before it keep their devices, asking again places the rest.
    public List<OsUpdatePolicyResponse> turnOnForAll(List<String> organizationIds) {
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = planTurnOnForAll(organizationIds);
        Instant now = Instant.now();
        return osUpdatePolicyTurnOnPlan.getTargets().stream()
                .map(osUpdatePolicyTurnOnTarget -> saveWithAddedDevices(osUpdatePolicyTurnOnTarget, now))
                .map(osUpdatePolicyResponseMapper::toResponse)
                .toList();
    }

    // WARNING: deleted devices are not filtered out here: deleting a device removes its OS state.
    private OsUpdatePolicyTurnOnPlan planTurnOnForAll(List<String> organizationIds) {
        String tenantId = tenantIdProvider.getTenantId();
        List<DeviceOsState> tenantDeviceOsStates =
                deviceOsStateRepository.findPlacementFieldsByTenantIdAndPlatform(tenantId, OsPlatform.WINDOWS);
        List<DeviceOsState> askedDeviceOsStates = selectOfOrganizations(tenantDeviceOsStates, organizationIds);
        List<OsUpdatePolicy> osUpdatePolicies = findPolicies();
        return osUpdatePolicyTurnOnPlanner.plan(askedDeviceOsStates, tenantDeviceOsStates, osUpdatePolicies);
    }

    private List<DeviceOsState> selectOfOrganizations(List<DeviceOsState> deviceOsStates,
                                                      List<String> organizationIds) {
        if (CollectionUtils.isEmpty(organizationIds)) {
            return deviceOsStates;
        }
        // A set: a device in no organization is asked about with null, which an immutable list refuses.
        Set<String> askedOrganizationIds = new HashSet<>(organizationIds);
        return deviceOsStates.stream()
                .filter(deviceOsState -> askedOrganizationIds.contains(deviceOsState.getOrganizationId()))
                .toList();
    }

    // A policy without an id is new: made with the defaults, it names only the added devices.
    private OsUpdatePolicy saveWithAddedDevices(OsUpdatePolicyTurnOnTarget osUpdatePolicyTurnOnTarget, Instant now) {
        OsUpdatePolicy osUpdatePolicy = osUpdatePolicyTurnOnTarget.getOsUpdatePolicy();
        boolean stored = osUpdatePolicy.getId() != null;
        if (stored) {
            List<String> machineIds = mergeMachineIds(
                    osUpdatePolicy.getMachineIds(), osUpdatePolicyTurnOnTarget.getAddedMachineIds());
            osUpdatePolicy.setMachineIds(machineIds);
        } else {
            osUpdatePolicy.setTenantId(tenantIdProvider.getTenantId());
            osUpdatePolicy.setCreatedAt(now);
        }
        osUpdatePolicy.setUpdatedAt(now);
        try {
            return saveUnlessDeviceTaken(osUpdatePolicy);
        } catch (OptimisticLockingFailureException changedMeanwhile) {
            throw new OsUpdatePolicyConflictException("The policy changed meanwhile: ask again");
        }
    }

    private OsUpdatePolicyResponse save(OsUpdatePolicy osUpdatePolicy, OsUpdatePolicyInput osUpdatePolicyInput,
                                        List<String> allAssignableMachineIds, Instant now) {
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
        osUpdatePolicy.setIncidentSettings(osUpdatePolicyInput.getIncidentSettings());
        List<String> givenMachineIds = osUpdatePolicyInput.getMachineIds();
        List<String> machineIds = mergeMachineIds(givenMachineIds, allAssignableMachineIds);
        osUpdatePolicy.setMachineIds(machineIds);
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

    // Add All Devices: the devices of queryAssignableDevices that match the filter and search asked for.
    // WARNING: read before the save, not with it: a device another policy takes in between fails the save on the
    // unique index, and a device that becomes assignable in between is left out.
    private List<String> findAllAssignableMachineIds(
            OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria) {
        if (osUpdatePolicyAllAssignableDevicesCriteria == null) {
            return List.of();
        }
        List<String> assignableMachineIds = findAssignableMachineIds();
        DeviceFilterCriteria deviceFilterCriteria = osUpdatePolicyAllAssignableDevicesCriteria.getDeviceFilterCriteria();
        String search = osUpdatePolicyAllAssignableDevicesCriteria.getSearch();
        return deviceService.findDeviceIdsAmong(assignableMachineIds, deviceFilterCriteria, search);
    }

    private List<String> findAssignableMachineIds() {
        String tenantId = tenantIdProvider.getTenantId();
        List<DeviceOsState> deviceOsStates =
                deviceOsStateRepository.findByTenantIdAndPlatform(tenantId, OsPlatform.WINDOWS);
        List<OsUpdatePolicy> osUpdatePolicies = findPolicies();
        return osUpdatePolicyDeviceChecker.selectAssignableMachineIds(deviceOsStates, osUpdatePolicies);
    }

    // Each device once: a device of machineIds can match Add All Devices as well.
    private List<String> mergeMachineIds(List<String> givenMachineIds, List<String> allAssignableMachineIds) {
        Set<String> mergedMachineIds = new LinkedHashSet<>();
        if (givenMachineIds != null) {
            mergedMachineIds.addAll(givenMachineIds);
        }
        mergedMachineIds.addAll(allAssignableMachineIds);
        return new ArrayList<>(mergedMachineIds);
    }

    // A device the stored policy already names stays, whatever became of it since: only the added ones are checked.
    // The context comes without the added devices: they are read here.
    private void validate(OsUpdatePolicyValidationContext osUpdatePolicyValidationContext,
                          List<String> storedMachineIds) {
        OsUpdatePolicyInput osUpdatePolicyInput = osUpdatePolicyValidationContext.getOsUpdatePolicyInput();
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
        OsUpdatePolicyValidationContext withTheAddedDevices = osUpdatePolicyValidationContext.toBuilder()
                .addedMachineIds(addedMachineIds)
                .addedMachines(addedMachines)
                .addedDeviceOsStates(addedDeviceOsStates)
                .build();
        osUpdatePolicyValidator.validate(withTheAddedDevices);
    }

    // WARNING: deleted devices are not filtered out here: deleting a device removes its OS state
    // (DeletedMachineCleanup). No organization = the devices of every organization.
    private List<DeviceOsState> findWindowsDeviceOsStates(List<String> organizationIds) {
        String tenantId = tenantIdProvider.getTenantId();
        if (CollectionUtils.isEmpty(organizationIds)) {
            return deviceOsStateRepository.findByTenantIdAndPlatform(tenantId, OsPlatform.WINDOWS);
        }
        return deviceOsStateRepository.findByTenantIdAndPlatformAndOrganizationIdIn(
                tenantId, OsPlatform.WINDOWS, organizationIds);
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
