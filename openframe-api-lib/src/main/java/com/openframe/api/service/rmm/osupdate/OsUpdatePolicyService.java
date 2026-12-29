package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesCriteria;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAssignableDevicesScope;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceChange;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilterOption;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyFilterInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.exception.OsUpdatePolicyNotFoundException;
import com.openframe.api.mapper.OsUpdatePolicyResponseMapper;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.mapper.OsUpdatePolicyTurnOnResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.nats.osupdate.OsUpdatePolicyStateService;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_POLICY_CREATE;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_POLICY_DELETE;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_POLICY_DEVICES_ADD;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_POLICY_DEVICES_REMOVE;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_POLICY_TURN_ON_ALL;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_POLICY_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.MACHINE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.TARGET_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.TARGET_NAMES;
import static org.apache.commons.lang3.StringUtils.isBlank;

@Slf4j
@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyService {

    private static final String DEVICE_COUNT_SORT_FIELD = "deviceCount";

    private final TenantIdProvider tenantIdProvider;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final OsUpdatePolicyValidator osUpdatePolicyValidator;
    private final OsUpdatePolicyDeviceChecker osUpdatePolicyDeviceChecker;
    private final OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper;
    private final DeviceService deviceService;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdatePolicyTurnOnPlanner osUpdatePolicyTurnOnPlanner;
    private final OsUpdatePolicyTurnOnResponseMapper osUpdatePolicyTurnOnResponseMapper;
    private final OsUpdatePolicyDeviceAssigner osUpdatePolicyDeviceAssigner;
    private final OsUpdateSettingsService osUpdateSettingsService;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final OrganizationRepository organizationRepository;
    private final OsUpdateDeliveryRefresher osUpdateDeliveryRefresher;
    private final OsUpdatePolicyStateService osUpdatePolicyStateService;

    public List<OsUpdatePolicyResponse> listPolicies() {
        return listPolicies(null, null);
    }

    // filterInput null = every policy. Sortable field: deviceCount. No sort, or another field = the earliest created
    // first, which also orders the policies of the same device count.
    public List<OsUpdatePolicyResponse> listPolicies(OsUpdatePolicyFilterInput filterInput, SortInput sortInput) {
        List<OsProductType> osProductTypes = osProductTypesOf(filterInput);
        boolean withoutOsProductType = isWithoutOsProductType(filterInput);
        List<String> organizationIds = organizationIdsOf(filterInput);
        List<OsUpdatePolicy> osUpdatePolicies = findPolicies().stream()
                .filter(osUpdatePolicy -> isOfOsProductTypes(osUpdatePolicy, osProductTypes, withoutOsProductType))
                .filter(osUpdatePolicy -> isOfOrganizations(osUpdatePolicy, organizationIds))
                .toList();
        List<OsUpdatePolicyResponse> osUpdatePolicyResponses = toResponses(osUpdatePolicies);
        if (!isDeviceCountSort(sortInput)) {
            return osUpdatePolicyResponses;
        }
        Comparator<OsUpdatePolicyResponse> byDeviceCount =
                Comparator.comparingInt(OsUpdatePolicyResponse::getDeviceCount);
        Comparator<OsUpdatePolicyResponse> order =
                sortInput.getDirection() == SortDirection.ASC ? byDeviceCount : byDeviceCount.reversed();
        return osUpdatePolicyResponses.stream()
                .sorted(order)
                .toList();
    }

    // The options of each filter count the policies of the filter without that filter, so the dropdown keeps every
    // value it can switch to. The organization options are the organizations a policy names and the ones of the
    // filter; a policy of every organization is counted in each.
    public OsUpdatePolicyFilters getPolicyFilters(OsUpdatePolicyFilterInput filterInput) {
        List<OsProductType> osProductTypes = osProductTypesOf(filterInput);
        boolean withoutOsProductType = isWithoutOsProductType(filterInput);
        List<String> organizationIds = organizationIdsOf(filterInput);
        List<OsUpdatePolicy> osUpdatePolicies = findPolicies();
        List<OsUpdatePolicy> ofOrganizations = osUpdatePolicies.stream()
                .filter(osUpdatePolicy -> isOfOrganizations(osUpdatePolicy, organizationIds))
                .toList();
        Map<OsProductType, Long> policyCountByOsProductType = ofOrganizations.stream()
                .map(OsUpdatePolicy::getOsProductType)
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        long withoutOsProductTypeCount = ofOrganizations.stream()
                .filter(osUpdatePolicy -> osUpdatePolicy.getOsProductType() == null)
                .count();
        List<OsUpdatePolicy> ofOsProductTypes = osUpdatePolicies.stream()
                .filter(osUpdatePolicy -> isOfOsProductTypes(osUpdatePolicy, osProductTypes, withoutOsProductType))
                .toList();
        List<OsUpdateFilterOption> organizationOptions = toOrganizationOptions(ofOsProductTypes, organizationIds);
        long filteredCount = ofOsProductTypes.stream()
                .filter(osUpdatePolicy -> isOfOrganizations(osUpdatePolicy, organizationIds))
                .count();
        return osUpdateResponseMapper.toOsUpdatePolicyFilters(
                policyCountByOsProductType, withoutOsProductTypeCount, organizationOptions, filteredCount);
    }

    public OsUpdatePolicyResponse getPolicy(String id) {
        OsUpdatePolicy osUpdatePolicy = requirePolicy(id);
        return toResponse(osUpdatePolicy);
    }

    public Optional<OsUpdatePolicyResponse> findPolicy(String id) {
        return osUpdatePolicyRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), id)
                .map(this::toResponse);
    }

    // Null = no policy names the device.
    public OsUpdatePolicyResponse findPolicyOfDevice(String machineId) {
        deviceService.verifyExists(machineId);
        String tenantId = tenantIdProvider.getTenantId();
        return deviceOsStateRepository.findByTenantIdAndMachineId(tenantId, machineId)
                .map(DeviceOsState::getOsUpdatePolicyId)
                .flatMap(osUpdatePolicyId -> osUpdatePolicyRepository.findByTenantIdAndId(tenantId, osUpdatePolicyId))
                .map(this::toResponse)
                .orElse(null);
    }

    // By device; a device no policy names is absent.
    public Map<String, OsUpdatePolicyResponse> findPoliciesOfDevices(Collection<String> machineIds) {
        String tenantId = tenantIdProvider.getTenantId();
        Map<String, String> osUpdatePolicyIdByMachineId =
                deviceOsStateRepository.findByTenantIdAndMachineIdIn(tenantId, machineIds).stream()
                        .filter(deviceOsState -> deviceOsState.getOsUpdatePolicyId() != null)
                        .collect(Collectors.toMap(DeviceOsState::getMachineId, DeviceOsState::getOsUpdatePolicyId));
        if (osUpdatePolicyIdByMachineId.isEmpty()) {
            return Map.of();
        }
        List<OsUpdatePolicy> namedOsUpdatePolicies = findPolicies().stream()
                .filter(osUpdatePolicy -> osUpdatePolicyIdByMachineId.containsValue(osUpdatePolicy.getId()))
                .toList();
        Map<String, OsUpdatePolicyResponse> osUpdatePolicyById = toResponses(namedOsUpdatePolicies).stream()
                .collect(Collectors.toMap(OsUpdatePolicyResponse::getId, Function.identity()));
        return osUpdatePolicyIdByMachineId.entrySet().stream()
                .filter(entry -> osUpdatePolicyById.containsKey(entry.getValue()))
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> osUpdatePolicyById.get(entry.getValue())));
    }

    public CountedGenericQueryResult<Machine> queryAssignableDevices(
            OsUpdatePolicyAssignableDevicesScope osUpdatePolicyAssignableDevicesScope,
            DeviceFilterCriteria deviceFilterCriteria, CursorPaginationCriteria cursorPaginationCriteria,
            String search, SortInput sortInput) {
        List<String> assignableMachineIds = findAssignableMachineIds(osUpdatePolicyAssignableDevicesScope);
        return deviceService.queryDevicesAmong(
                assignableMachineIds, deviceFilterCriteria, cursorPaginationCriteria, search, sortInput);
    }

    public DeviceFilters getAssignableDeviceFilters(
            OsUpdatePolicyAssignableDevicesScope osUpdatePolicyAssignableDevicesScope,
            DeviceFilterCriteria deviceFilterCriteria, String search) {
        List<String> assignableMachineIds = findAssignableMachineIds(osUpdatePolicyAssignableDevicesScope);
        return deviceService.getDeviceFiltersAmong(assignableMachineIds, deviceFilterCriteria, search);
    }

    public OsUpdatePolicyDeviceCounts countDevices(List<String> organizationIds) {
        List<DeviceOsState> windowsDeviceOsStates = findWindowsDeviceOsStates(organizationIds);
        List<OsUpdatePolicy> osUpdatePolicies = findPolicies();
        List<String> assignableMachineIds =
                osUpdatePolicyDeviceChecker.selectAssignableMachineIds(windowsDeviceOsStates);
        Set<String> noPolicyMachineIds = new HashSet<>(assignableMachineIds);
        Map<String, OsUpdatePolicy> osUpdatePolicyById = osUpdatePolicies.stream()
                .collect(Collectors.toMap(OsUpdatePolicy::getId, Function.identity()));
        Set<String> enabledPolicyIds = new HashSet<>();
        int enabledPolicyDeviceCount = 0;
        int disabledPolicyDeviceCount = 0;
        int noPolicyDeviceCount = 0;
        int notManageableDeviceCount = 0;
        for (DeviceOsState windowsDeviceOsState : windowsDeviceOsStates) {
            String machineId = windowsDeviceOsState.getMachineId();
            String osUpdatePolicyId = windowsDeviceOsState.getOsUpdatePolicyId();
            OsUpdatePolicy osUpdatePolicy = osUpdatePolicyById.get(osUpdatePolicyId);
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
        boolean moveDevices = osUpdatePolicyInput.isMoveDevices();
        OsUpdatePolicyAssignableDevicesScope osUpdatePolicyAssignableDevicesScope =
                OsUpdatePolicyAssignableDevicesScope.builder()
                        .withDevicesOfOtherPolicies(moveDevices)
                        .build();
        List<String> allAssignableMachineIds = findAllAssignableMachineIds(
                osUpdatePolicyAllAssignableDevicesCriteria, osUpdatePolicyAssignableDevicesScope);
        boolean allAssignableDevicesAsked = osUpdatePolicyAllAssignableDevicesCriteria != null;
        List<OsUpdatePolicy> osUpdatePolicies = findPolicies();
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = OsUpdatePolicyValidationContext.builder()
                .osUpdatePolicyInput(osUpdatePolicyInput)
                .allAssignableDevicesAsked(allAssignableDevicesAsked)
                .allAssignableMachineIds(allAssignableMachineIds)
                .otherOsUpdatePolicies(osUpdatePolicies)
                .moveDevices(moveDevices)
                .build();
        validate(osUpdatePolicyValidationContext, List.of());
        Instant now = Instant.now();
        OsUpdatePolicy osUpdatePolicy = OsUpdatePolicy.builder()
                .tenantId(tenantIdProvider.getTenantId())
                .createdAt(now)
                .build();
        return save(osUpdatePolicy, osUpdatePolicyInput, allAssignableMachineIds, List.of(), now);
    }

    // Replaces the policy as a whole; machineIds null = the devices stay as they are, one that joined the policy by
    // itself meanwhile too. osUpdatePolicyAllAssignableDevicesCriteria: as in createPolicy.
    @Audited(action = OS_UPDATE_POLICY_UPDATE, targetId = "#id")
    public OsUpdatePolicyResponse updatePolicy(
            String id, OsUpdatePolicyInput osUpdatePolicyInput,
            OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria) {
        OsUpdatePolicy osUpdatePolicy = requirePolicy(id);
        List<String> storedMachineIds = findMachineIds(id);
        OsUpdatePolicyInput withTheDevices = osUpdatePolicyInput.getMachineIds() != null
                ? osUpdatePolicyInput
                : osUpdatePolicyInput.toBuilder().machineIds(storedMachineIds).build();
        return update(osUpdatePolicy, withTheDevices, storedMachineIds, osUpdatePolicyAllAssignableDevicesCriteria);
    }

    // Replaces the settings as a whole and changes the devices by osUpdatePolicyDeviceChange; the machineIds of
    // the input are not read. A device the change does not name keeps its place, one that joined the policy by
    // itself meanwhile too: only the devices removed here leave. osUpdatePolicyAllAssignableDevicesCriteria: as
    // in createPolicy.
    @Audited(action = OS_UPDATE_POLICY_UPDATE, targetId = "#id")
    public OsUpdatePolicyResponse updatePolicy(
            String id, OsUpdatePolicyInput osUpdatePolicyInput, OsUpdatePolicyDeviceChange osUpdatePolicyDeviceChange,
            OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria) {
        OsUpdatePolicy osUpdatePolicy = requirePolicy(id);
        List<String> storedMachineIds = findMachineIds(id);
        List<String> addMachineIds = listOrEmpty(osUpdatePolicyDeviceChange.getAddMachineIds());
        List<String> removeMachineIds = listOrEmpty(osUpdatePolicyDeviceChange.getRemoveMachineIds());
        osUpdatePolicyValidator.verifyDevicesToRemove(removeMachineIds, storedMachineIds);
        List<String> machineIds = changeMachineIds(storedMachineIds, addMachineIds, removeMachineIds);
        OsUpdatePolicyInput withTheDevices = osUpdatePolicyInput.toBuilder()
                .machineIds(machineIds)
                .build();
        return update(osUpdatePolicy, withTheDevices, storedMachineIds, osUpdatePolicyAllAssignableDevicesCriteria);
    }

    // WARNING: the policy itself is not saved: saving it would put back the settings read here over a concurrent
    // updatePolicy.
    @Audited(action = OS_UPDATE_POLICY_DEVICES_ADD, targetId = "#id", compare = false,
            details = @AuditDetail(key = MACHINE_IDS, value = "#machineIds"))
    public OsUpdatePolicyResponse addDevices(String id, List<String> machineIds) {
        OsUpdatePolicy osUpdatePolicy = requirePolicy(id);
        List<String> storedMachineIds = findMachineIds(id);
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = OsUpdatePolicyValidationContext.builder()
                .otherOsUpdatePolicies(findOtherPolicies(id))
                .build();
        OsUpdatePolicyValidationContext withTheAddedDevices =
                withAddedDevices(osUpdatePolicyValidationContext, machineIds, storedMachineIds);
        osUpdatePolicyValidator.verifyAddedDevices(withTheAddedDevices);
        osUpdatePolicyDeviceAssigner.assignDevices(id, withTheAddedDevices.getAddedMachineIds());
        return toResponse(osUpdatePolicy);
    }

    @Audited(action = OS_UPDATE_POLICY_DEVICES_REMOVE, targetId = "#id", compare = false,
            details = @AuditDetail(key = MACHINE_IDS, value = "#machineIds"))
    public OsUpdatePolicyResponse removeDevices(String id, List<String> machineIds) {
        OsUpdatePolicy osUpdatePolicy = requirePolicy(id);
        osUpdatePolicyDeviceAssigner.releaseDevices(id, machineIds);
        return toResponse(osUpdatePolicy);
    }

    // WARNING: the devices lose the policy before it is deleted: a failure in between leaves the policy with a
    // part of its devices, deleting it again finishes it.
    @Audited(action = OS_UPDATE_POLICY_DELETE, targetId = "#id")
    public void deletePolicy(String id) {
        OsUpdatePolicy osUpdatePolicy = requirePolicy(id);
        List<String> storedMachineIds = findMachineIds(id);
        osUpdatePolicyDeviceAssigner.releaseDevices(id, storedMachineIds);
        osUpdatePolicyRepository.delete(osUpdatePolicy);
    }

    // "Turn On for All": what turnOnForAll would do now with the Windows devices no policy names.
    // organizationIds: only the devices of these organizations; null or empty = of every organization.
    public OsUpdatePolicyTurnOnPreviewResponse previewTurnOnForAll(List<String> organizationIds) {
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = planTurnOnForAll(organizationIds);
        List<String> storedPolicyIds = osUpdatePolicyTurnOnPlan.getTargets().stream()
                .map(OsUpdatePolicyTurnOnTarget::getOsUpdatePolicy)
                .map(OsUpdatePolicy::getId)
                .filter(Objects::nonNull)
                .toList();
        Map<String, List<String>> machineIdsByPolicyId = findMachineIdsByPolicyId(storedPolicyIds);
        return osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan, machineIdsByPolicyId);
    }

    // "Turn On for All": the policies the devices joined, the new ones too. Empty = no device to place.
    // WARNING: the devices are saved policy by policy and one by one. When a device changed since the plan was
    // made, the save fails: the devices saved before it keep their policies, asking again places the rest.
    @Audited(action = OS_UPDATE_POLICY_TURN_ON_ALL, compare = false, storeIf = "!#result.isEmpty()",
            details = {
                    @AuditDetail(key = ORGANIZATION_IDS, value = "#organizationIds"),
                    @AuditDetail(key = TARGET_IDS, value = "#result.![id]"),
                    @AuditDetail(key = TARGET_NAMES, value = "#result.![name]")})
    public List<OsUpdatePolicyResponse> turnOnForAll(List<String> organizationIds) {
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = planTurnOnForAll(organizationIds);
        Instant now = Instant.now();
        List<OsUpdatePolicy> osUpdatePolicies = osUpdatePolicyTurnOnPlan.getTargets().stream()
                .map(osUpdatePolicyTurnOnTarget -> saveWithAddedDevices(osUpdatePolicyTurnOnTarget, now))
                .toList();
        return toResponses(osUpdatePolicies);
    }

    private OsUpdatePolicyTurnOnPlan planTurnOnForAll(List<String> organizationIds) {
        List<DeviceOsState> askedDeviceOsStates = findWindowsDeviceOsStates(organizationIds);
        List<OsUpdatePolicy> osUpdatePolicies = findPolicies();
        OsUpdateIncidentSettings incidentDefaults = osUpdateSettingsService.findIncidentDefaults();
        return osUpdatePolicyTurnOnPlanner.plan(askedDeviceOsStates, osUpdatePolicies, incidentDefaults);
    }

    // A policy without an id is new: made with the defaults, it is saved before the added devices get its id.
    // A stored policy is saved only when it is disabled: Turn On for All turns it on.
    private OsUpdatePolicy saveWithAddedDevices(OsUpdatePolicyTurnOnTarget osUpdatePolicyTurnOnTarget, Instant now) {
        OsUpdatePolicy osUpdatePolicy = osUpdatePolicyTurnOnTarget.getOsUpdatePolicy();
        List<String> addedMachineIds = osUpdatePolicyTurnOnTarget.getAddedMachineIds();
        boolean stored = osUpdatePolicy.getId() != null;
        OsUpdatePolicy storedOsUpdatePolicy = stored ? enable(osUpdatePolicy, now) : saveNewPolicy(osUpdatePolicy, now);
        String id = storedOsUpdatePolicy.getId();
        osUpdatePolicyDeviceAssigner.assignDevices(id, addedMachineIds);
        return storedOsUpdatePolicy;
    }

    private OsUpdatePolicy enable(OsUpdatePolicy osUpdatePolicy, Instant now) {
        if (osUpdatePolicy.isEnabled()) {
            return osUpdatePolicy;
        }
        osUpdatePolicy.setEnabled(true);
        osUpdatePolicy.setUpdatedAt(now);
        OsUpdatePolicy enabledOsUpdatePolicy = osUpdatePolicyRepository.save(osUpdatePolicy);
        List<String> machineIds = findMachineIds(enabledOsUpdatePolicy.getId());
        osUpdatePolicyStateService.sendToDevices(machineIds);
        return enabledOsUpdatePolicy;
    }

    private OsUpdatePolicy saveNewPolicy(OsUpdatePolicy osUpdatePolicy, Instant now) {
        String tenantId = tenantIdProvider.getTenantId();
        osUpdatePolicy.setTenantId(tenantId);
        osUpdatePolicy.setCreatedAt(now);
        osUpdatePolicy.setUpdatedAt(now);
        return osUpdatePolicyRepository.save(osUpdatePolicy);
    }

    private OsUpdatePolicyResponse update(
            OsUpdatePolicy osUpdatePolicy, OsUpdatePolicyInput osUpdatePolicyInput, List<String> storedMachineIds,
            OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria) {
        List<OsUpdatePolicy> otherOsUpdatePolicies = findOtherPolicies(osUpdatePolicy.getId());
        boolean moveDevices = osUpdatePolicyInput.isMoveDevices();
        OsUpdatePolicyAssignableDevicesScope osUpdatePolicyAssignableDevicesScope =
                OsUpdatePolicyAssignableDevicesScope.builder()
                        .withDevicesOfOtherPolicies(moveDevices)
                        .osUpdatePolicyId(osUpdatePolicy.getId())
                        .build();
        List<String> allAssignableMachineIds = findAllAssignableMachineIds(
                osUpdatePolicyAllAssignableDevicesCriteria, osUpdatePolicyAssignableDevicesScope);
        boolean allAssignableDevicesAsked = osUpdatePolicyAllAssignableDevicesCriteria != null;
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = OsUpdatePolicyValidationContext.builder()
                .osUpdatePolicyInput(osUpdatePolicyInput)
                .allAssignableDevicesAsked(allAssignableDevicesAsked)
                .allAssignableMachineIds(allAssignableMachineIds)
                .otherOsUpdatePolicies(otherOsUpdatePolicies)
                .moveDevices(moveDevices)
                .build();
        validate(osUpdatePolicyValidationContext, storedMachineIds);
        Instant now = Instant.now();
        return save(osUpdatePolicy, osUpdatePolicyInput, allAssignableMachineIds, storedMachineIds, now);
    }

    // The stored devices in their order, then the added ones; each once.
    private static List<String> changeMachineIds(List<String> storedMachineIds, List<String> addMachineIds,
                                                 List<String> removeMachineIds) {
        Set<String> machineIds = new LinkedHashSet<>(storedMachineIds);
        machineIds.addAll(addMachineIds);
        removeMachineIds.forEach(machineIds::remove);
        return new ArrayList<>(machineIds);
    }

    private static List<String> listOrEmpty(List<String> values) {
        return values == null ? List.of() : values;
    }

    // WARNING: the policy and its devices are saved separately: a failure in between leaves the policy with a
    // part of its devices, saving it again finishes it.
    private OsUpdatePolicyResponse save(OsUpdatePolicy osUpdatePolicy, OsUpdatePolicyInput osUpdatePolicyInput,
                                        List<String> allAssignableMachineIds, List<String> storedMachineIds,
                                        Instant now) {
        Long restartDeadlineSeconds = osUpdatePolicyInput.getRestartDeadlineSeconds();
        // The countdown runs at the deadline: without a deadline it is not kept.
        Integer restartCountdownSeconds =
                restartDeadlineSeconds == null ? null : osUpdatePolicyInput.getRestartCountdownSeconds();
        boolean enabledChanged = osUpdatePolicy.isEnabled() != osUpdatePolicyInput.isEnabled();
        osUpdatePolicy.setName(osUpdatePolicyInput.getName());
        osUpdatePolicy.setEnabled(osUpdatePolicyInput.isEnabled());
        osUpdatePolicy.setRestartDeadlineSeconds(restartDeadlineSeconds);
        osUpdatePolicy.setRestartCountdownSeconds(restartCountdownSeconds);
        osUpdatePolicy.setInstallWindow(osUpdatePolicyInput.getInstallWindow());
        osUpdatePolicy.setDaysAfterRelease(osUpdatePolicyInput.getDaysAfterRelease());
        osUpdatePolicy.setIncidentSettings(osUpdatePolicyInput.getIncidentSettings());
        osUpdatePolicy.setOrganizationIds(osUpdatePolicyInput.getOrganizationIds());
        osUpdatePolicy.setOsProductType(osUpdatePolicyInput.getOsProductType());
        osUpdatePolicy.setUpdatedAt(now);
        OsUpdatePolicy savedOsUpdatePolicy = osUpdatePolicyRepository.save(osUpdatePolicy);
        List<String> givenMachineIds = osUpdatePolicyInput.getMachineIds();
        List<String> machineIds = mergeMachineIds(givenMachineIds, allAssignableMachineIds);
        String id = savedOsUpdatePolicy.getId();
        if (osUpdatePolicyInput.isMoveDevices()) {
            osUpdatePolicyDeviceAssigner.replaceAndMoveDevices(id, machineIds, storedMachineIds);
        } else {
            osUpdatePolicyDeviceAssigner.replaceDevices(id, machineIds, storedMachineIds);
        }
        // The devices added or removed here get their state from the assigner.
        if (enabledChanged) {
            osUpdatePolicyStateService.sendToDevices(storedMachineIds);
        }
        osUpdatePolicyDeviceAssigner.holdDeadlineRestartsAgain(savedOsUpdatePolicy, storedMachineIds);
        if (!savedOsUpdatePolicy.isEnabled()) {
            osUpdateDeliveryRefresher.withdrawOfPolicy(
                    machineIds, OsUpdateDeliveryRefresher.POLICY_TURNED_OFF);
        }
        return osUpdatePolicyResponseMapper.toResponse(savedOsUpdatePolicy, machineIds);
    }

    // Add All Devices: the devices of queryAssignableDevices that match the filter and search asked for.
    // WARNING: read before the save, not with it: a device another policy takes in between fails the save, and
    // a device that becomes assignable in between is left out.
    private List<String> findAllAssignableMachineIds(
            OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria,
            OsUpdatePolicyAssignableDevicesScope osUpdatePolicyAssignableDevicesScope) {
        if (osUpdatePolicyAllAssignableDevicesCriteria == null) {
            return List.of();
        }
        List<String> assignableMachineIds = findAssignableMachineIds(osUpdatePolicyAssignableDevicesScope);
        DeviceFilterCriteria deviceFilterCriteria = osUpdatePolicyAllAssignableDevicesCriteria.getDeviceFilterCriteria();
        String search = osUpdatePolicyAllAssignableDevicesCriteria.getSearch();
        return deviceService.findDeviceIdsAmong(assignableMachineIds, deviceFilterCriteria, search);
    }

    private List<String> findAssignableMachineIds(
            OsUpdatePolicyAssignableDevicesScope osUpdatePolicyAssignableDevicesScope) {
        String tenantId = tenantIdProvider.getTenantId();
        List<DeviceOsState> deviceOsStates =
                deviceOsStateRepository.findByTenantIdAndPlatform(tenantId, OsPlatform.WINDOWS);
        List<DeviceOsState> deviceOsStatesOfExistingDevices = keepOfExistingDevices(deviceOsStates);
        if (osUpdatePolicyAssignableDevicesScope.isWithDevicesOfOtherPolicies()) {
            return osUpdatePolicyDeviceChecker.selectAssignableOrMovableMachineIds(
                    deviceOsStatesOfExistingDevices, osUpdatePolicyAssignableDevicesScope.getOsUpdatePolicyId());
        }
        return osUpdatePolicyDeviceChecker.selectAssignableMachineIds(deviceOsStatesOfExistingDevices);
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
        OsUpdatePolicyValidationContext withTheAddedDevices =
                withAddedDevices(osUpdatePolicyValidationContext, machineIds, storedMachineIds);
        osUpdatePolicyValidator.validate(withTheAddedDevices);
    }

    private OsUpdatePolicyValidationContext withAddedDevices(
            OsUpdatePolicyValidationContext osUpdatePolicyValidationContext, List<String> machineIds,
            List<String> storedMachineIds) {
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
        return osUpdatePolicyValidationContext.toBuilder()
                .addedMachineIds(addedMachineIds)
                .addedMachines(addedMachines)
                .addedDeviceOsStates(addedDeviceOsStates)
                .build();
    }

    // No organization = the devices of every organization.
    private List<DeviceOsState> findWindowsDeviceOsStates(List<String> organizationIds) {
        String tenantId = tenantIdProvider.getTenantId();
        List<DeviceOsState> deviceOsStates = CollectionUtils.isEmpty(organizationIds)
                ? deviceOsStateRepository.findByTenantIdAndPlatform(tenantId, OsPlatform.WINDOWS)
                : deviceOsStateRepository.findByTenantIdAndPlatformAndOrganizationIdIn(
                        tenantId, OsPlatform.WINDOWS, organizationIds);
        return keepOfExistingDevices(deviceOsStates);
    }

    // WARNING: an archived or pending-deletion device keeps its OS state, and a deleted one can get it back from a
    // report that raced the delete: only the status of the machine leaves them out.
    private List<DeviceOsState> keepOfExistingDevices(List<DeviceOsState> deviceOsStates) {
        List<String> machineIds = deviceOsStates.stream()
                .map(DeviceOsState::getMachineId)
                .toList();
        Set<String> goneMachineIds =
                deviceService.findMachineIdsWithStatusIn(machineIds, OsUpdatePolicyDeviceChecker.GONE_STATUSES);
        return deviceOsStates.stream()
                .filter(deviceOsState -> !goneMachineIds.contains(deviceOsState.getMachineId()))
                .toList();
    }

    private static boolean isEnabledPolicy(OsUpdatePolicy osUpdatePolicy) {
        return osUpdatePolicy != null && osUpdatePolicy.isEnabled();
    }

    private static boolean isDisabledPolicy(OsUpdatePolicy osUpdatePolicy) {
        return osUpdatePolicy != null && !osUpdatePolicy.isEnabled();
    }

    private OsUpdatePolicyResponse toResponse(OsUpdatePolicy osUpdatePolicy) {
        String id = osUpdatePolicy.getId();
        List<String> machineIds = findMachineIds(id);
        return osUpdatePolicyResponseMapper.toResponse(osUpdatePolicy, machineIds);
    }

    private List<OsUpdatePolicyResponse> toResponses(List<OsUpdatePolicy> osUpdatePolicies) {
        List<String> ids = osUpdatePolicies.stream().map(OsUpdatePolicy::getId).toList();
        Map<String, List<String>> machineIdsByPolicyId = findMachineIdsByPolicyId(ids);
        return osUpdatePolicies.stream()
                .map(osUpdatePolicy -> toResponse(osUpdatePolicy, machineIdsByPolicyId))
                .toList();
    }

    private OsUpdatePolicyResponse toResponse(OsUpdatePolicy osUpdatePolicy,
                                              Map<String, List<String>> machineIdsByPolicyId) {
        String id = osUpdatePolicy.getId();
        List<String> machineIds = machineIdsByPolicyId.getOrDefault(id, List.of());
        return osUpdatePolicyResponseMapper.toResponse(osUpdatePolicy, machineIds);
    }

    private List<String> findMachineIds(String id) {
        List<String> ids = List.of(id);
        return findMachineIdsByPolicyId(ids).getOrDefault(id, List.of());
    }

    // The devices each policy names. No entry = the policy names none.
    private Map<String, List<String>> findMachineIdsByPolicyId(Collection<String> ids) {
        String tenantId = tenantIdProvider.getTenantId();
        List<DeviceOsState> deviceOsStates = deviceOsStateRepository.findByTenantIdAndOsUpdatePolicyIdIn(tenantId, ids);
        return deviceOsStates.stream().collect(Collectors.groupingBy(
                DeviceOsState::getOsUpdatePolicyId,
                Collectors.mapping(DeviceOsState::getMachineId, Collectors.toList())));
    }

    private List<OsUpdatePolicy> findOtherPolicies(String id) {
        return findPolicies().stream()
                .filter(other -> !other.getId().equals(id))
                .toList();
    }

    private List<OsUpdateFilterOption> toOrganizationOptions(List<OsUpdatePolicy> osUpdatePolicies,
                                                             List<String> requestedOrganizationIds) {
        long everyOrganizationPolicyCount = osUpdatePolicies.stream()
                .filter(osUpdatePolicy -> organizationIdsOf(osUpdatePolicy).isEmpty())
                .count();
        Map<String, Long> policyCountByOrganizationId = new HashMap<>();
        osUpdatePolicies.stream()
                .flatMap(osUpdatePolicy -> organizationIdsOf(osUpdatePolicy).stream().distinct())
                .forEach(organizationId -> policyCountByOrganizationId.merge(organizationId, 1L, Long::sum));
        requestedOrganizationIds.forEach(
                organizationId -> policyCountByOrganizationId.putIfAbsent(organizationId, 0L));
        if (policyCountByOrganizationId.isEmpty()) {
            return List.of();
        }
        policyCountByOrganizationId.replaceAll(
                (organizationId, policyCount) -> policyCount + everyOrganizationPolicyCount);
        List<Organization> organizations =
                organizationRepository.findByOrganizationIdIn(policyCountByOrganizationId.keySet());
        return osUpdateResponseMapper.toOrganizationOptions(policyCountByOrganizationId, organizations);
    }

    private static boolean isDeviceCountSort(SortInput sortInput) {
        if (sortInput == null || isBlank(sortInput.getField())) {
            return false;
        }
        String field = sortInput.getField().trim();
        if (!DEVICE_COUNT_SORT_FIELD.equals(field)) {
            log.warn("Invalid sort field requested for OS update policies: {}, using default", field);
            return false;
        }
        return true;
    }

    private static List<OsProductType> osProductTypesOf(OsUpdatePolicyFilterInput filterInput) {
        return filterInput == null || filterInput.getOsProductTypes() == null
                ? List.of()
                : filterInput.getOsProductTypes();
    }

    private static boolean isWithoutOsProductType(OsUpdatePolicyFilterInput filterInput) {
        return filterInput != null && Boolean.TRUE.equals(filterInput.getWithoutOsProductType());
    }

    private static List<String> organizationIdsOf(OsUpdatePolicyFilterInput filterInput) {
        return filterInput == null || filterInput.getOrganizationIds() == null
                ? List.of()
                : filterInput.getOrganizationIds();
    }

    // Empty = of every organization.
    private static List<String> organizationIdsOf(OsUpdatePolicy osUpdatePolicy) {
        return osUpdatePolicy.getOrganizationIds() == null ? List.of() : osUpdatePolicy.getOrganizationIds();
    }

    // osProductTypes empty and not withoutOsProductType = every policy. A policy with no product type is of none of
    // osProductTypes, only of withoutOsProductType.
    private static boolean isOfOsProductTypes(OsUpdatePolicy osUpdatePolicy, List<OsProductType> osProductTypes,
                                              boolean withoutOsProductType) {
        OsProductType osProductType = osUpdatePolicy.getOsProductType();
        if (osProductType == null) {
            return withoutOsProductType || osProductTypes.isEmpty();
        }
        return osProductTypes.isEmpty() && !withoutOsProductType || osProductTypes.contains(osProductType);
    }

    // organizationIds empty = every policy. A policy of every organization takes the devices of each.
    private static boolean isOfOrganizations(OsUpdatePolicy osUpdatePolicy, List<String> organizationIds) {
        List<String> policyOrganizationIds = organizationIdsOf(osUpdatePolicy);
        return organizationIds.isEmpty()
                || policyOrganizationIds.isEmpty()
                || policyOrganizationIds.stream().anyMatch(organizationIds::contains);
    }

    private List<OsUpdatePolicy> findPolicies() {
        return osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(tenantIdProvider.getTenantId());
    }

    private OsUpdatePolicy requirePolicy(String id) {
        return osUpdatePolicyRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), id)
                .orElseThrow(() -> new OsUpdatePolicyNotFoundException("OS update policy not found: " + id));
    }
}
