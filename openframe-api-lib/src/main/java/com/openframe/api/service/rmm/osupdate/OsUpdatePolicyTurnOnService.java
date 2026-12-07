package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.api.mapper.OsUpdatePolicyResponseMapper;
import com.openframe.api.mapper.OsUpdatePolicyTurnOnResponseMapper;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// "Turn On for All": every device no policy names joins one.
@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyTurnOnService {

    private final TenantIdProvider tenantIdProvider;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdatePolicyTurnOnPlanner osUpdatePolicyTurnOnPlanner;
    private final OsUpdatePolicyTurnOnResponseMapper osUpdatePolicyTurnOnResponseMapper;
    private final OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper;

    // What turnOn would do now. organizationIds: only the devices of these organizations; null or empty = of
    // every organization.
    public OsUpdatePolicyTurnOnPreviewResponse preview(List<String> organizationIds) {
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(organizationIds);
        return osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan);
    }

    // The policies the devices joined, the new ones too. Empty = no device to place.
    // WARNING: the policies are saved one by one. A policy or a device that changed since the plan was made fails
    // with OS_UPDATE_POLICY_CONFLICT: the policies saved before it keep their devices, asking again places the rest.
    public List<OsUpdatePolicyResponse> turnOn(List<String> organizationIds) {
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(organizationIds);
        Instant now = Instant.now();
        return osUpdatePolicyTurnOnPlan.getTargets().stream()
                .map(osUpdatePolicyTurnOnTarget -> save(osUpdatePolicyTurnOnTarget, now))
                .map(osUpdatePolicyResponseMapper::toResponse)
                .toList();
    }

    // WARNING: deleted devices are not filtered out here: deleting a device removes its OS state.
    private OsUpdatePolicyTurnOnPlan plan(List<String> organizationIds) {
        String tenantId = tenantIdProvider.getTenantId();
        List<DeviceOsState> tenantDeviceOsStates =
                deviceOsStateRepository.findPlacementFieldsByTenantIdAndPlatform(tenantId, OsPlatform.WINDOWS);
        List<DeviceOsState> askedDeviceOsStates = selectOfOrganizations(tenantDeviceOsStates, organizationIds);
        List<OsUpdatePolicy> osUpdatePolicies = osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(tenantId);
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

    private OsUpdatePolicy save(OsUpdatePolicyTurnOnTarget osUpdatePolicyTurnOnTarget, Instant now) {
        OsUpdatePolicy osUpdatePolicy = osUpdatePolicyTurnOnTarget.getOsUpdatePolicy();
        boolean stored = osUpdatePolicy.getId() != null;
        if (stored) {
            List<String> machineIds = mergeMachineIds(osUpdatePolicy, osUpdatePolicyTurnOnTarget.getAddedMachineIds());
            osUpdatePolicy.setMachineIds(machineIds);
        } else {
            osUpdatePolicy.setTenantId(tenantIdProvider.getTenantId());
            osUpdatePolicy.setCreatedAt(now);
        }
        osUpdatePolicy.setUpdatedAt(now);
        try {
            return osUpdatePolicyRepository.save(osUpdatePolicy);
        } catch (DuplicateKeyException | OptimisticLockingFailureException changedMeanwhile) {
            throw new OsUpdatePolicyConflictException("The policies or their devices changed meanwhile: ask again");
        }
    }

    // A policy stored before the device list moved to the top level has no list.
    private List<String> mergeMachineIds(OsUpdatePolicy osUpdatePolicy, List<String> addedMachineIds) {
        List<String> machineIds = new ArrayList<>();
        if (osUpdatePolicy.getMachineIds() != null) {
            machineIds.addAll(osUpdatePolicy.getMachineIds());
        }
        machineIds.addAll(addedMachineIds);
        return machineIds;
    }
}
