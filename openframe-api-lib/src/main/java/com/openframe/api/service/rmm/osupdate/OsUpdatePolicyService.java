package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyCommand;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.exception.OsUpdatePolicyNotFoundException;
import com.openframe.api.mapper.OsUpdatePolicyResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.audit.Audited;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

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
    private final OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper;
    private final DeviceService deviceService;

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

    @Audited(action = OS_UPDATE_POLICY_CREATE, targetId = "#result.id", targetName = "#osUpdatePolicyCommand.name")
    public OsUpdatePolicyResponse createPolicy(OsUpdatePolicyCommand osUpdatePolicyCommand) {
        osUpdatePolicyValidator.validate(osUpdatePolicyCommand, findPolicies());
        Instant now = Instant.now();
        OsUpdatePolicy osUpdatePolicy = OsUpdatePolicy.builder()
                .tenantId(tenantIdProvider.getTenantId())
                .createdAt(now)
                .build();
        return save(osUpdatePolicy, osUpdatePolicyCommand, now);
    }

    // Replaces the policy as a whole.
    @Audited(action = OS_UPDATE_POLICY_UPDATE, targetId = "#id")
    public OsUpdatePolicyResponse updatePolicy(String id, OsUpdatePolicyCommand osUpdatePolicyCommand) {
        OsUpdatePolicy osUpdatePolicy = requirePolicy(id);
        List<OsUpdatePolicy> otherOsUpdatePolicies = findPolicies().stream()
                .filter(other -> !other.getId().equals(id))
                .toList();
        osUpdatePolicyValidator.validate(osUpdatePolicyCommand, otherOsUpdatePolicies);
        return save(osUpdatePolicy, osUpdatePolicyCommand, Instant.now());
    }

    @Audited(action = OS_UPDATE_POLICY_DELETE, targetId = "#id")
    public void deletePolicy(String id) {
        osUpdatePolicyRepository.delete(requirePolicy(id));
    }

    private OsUpdatePolicyResponse save(OsUpdatePolicy osUpdatePolicy, OsUpdatePolicyCommand osUpdatePolicyCommand,
                                        Instant now) {
        osUpdatePolicy.setName(osUpdatePolicyCommand.getName());
        osUpdatePolicy.setMachineIds(osUpdatePolicyCommand.getMachineIds());
        osUpdatePolicy.setUpdatedAt(now);
        return osUpdatePolicyResponseMapper.toResponse(osUpdatePolicyRepository.save(osUpdatePolicy));
    }

    private List<OsUpdatePolicy> findPolicies() {
        return osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(tenantIdProvider.getTenantId());
    }

    private OsUpdatePolicy requirePolicy(String id) {
        return osUpdatePolicyRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), id)
                .orElseThrow(() -> new OsUpdatePolicyNotFoundException("OS update policy not found: " + id));
    }
}
