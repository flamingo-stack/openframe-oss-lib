package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyCommand;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.api.exception.OsUpdatePolicyNotFoundException;
import com.openframe.api.mapper.OsUpdatePolicyResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.audit.Audited;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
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
        verifyAddedDevices(osUpdatePolicyCommand.getMachineIds());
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
        List<OsUpdatePolicy> otherOsUpdatePolicies = findOtherPolicies(id);
        osUpdatePolicyValidator.validate(osUpdatePolicyCommand, otherOsUpdatePolicies);
        // A device the policy already names stays, whatever became of it since.
        List<String> storedMachineIds = osUpdatePolicy.getMachineIds() == null
                ? List.of() : osUpdatePolicy.getMachineIds();
        List<String> addedMachineIds = osUpdatePolicyCommand.getMachineIds().stream()
                .filter(machineId -> !storedMachineIds.contains(machineId))
                .toList();
        verifyAddedDevices(addedMachineIds);
        return save(osUpdatePolicy, osUpdatePolicyCommand, Instant.now());
    }

    @Audited(action = OS_UPDATE_POLICY_DELETE, targetId = "#id")
    public void deletePolicy(String id) {
        osUpdatePolicyRepository.delete(requirePolicy(id));
    }

    private OsUpdatePolicyResponse save(OsUpdatePolicy osUpdatePolicy, OsUpdatePolicyCommand osUpdatePolicyCommand,
                                        Instant now) {
        Long restartDeadlineSeconds = osUpdatePolicyCommand.getRestartDeadlineSeconds();
        // The countdown runs at the deadline: without a deadline it is not kept.
        Integer restartCountdownSeconds =
                restartDeadlineSeconds == null ? null : osUpdatePolicyCommand.getRestartCountdownSeconds();
        osUpdatePolicy.setName(osUpdatePolicyCommand.getName());
        osUpdatePolicy.setEnabled(osUpdatePolicyCommand.isEnabled());
        osUpdatePolicy.setRestartDeadlineSeconds(restartDeadlineSeconds);
        osUpdatePolicy.setRestartCountdownSeconds(restartCountdownSeconds);
        osUpdatePolicy.setInstallWindow(osUpdatePolicyCommand.getInstallWindow());
        osUpdatePolicy.setDaysAfterRelease(osUpdatePolicyCommand.getDaysAfterRelease());
        osUpdatePolicy.setSecurityOnly(osUpdatePolicyCommand.isSecurityOnly());
        osUpdatePolicy.setMachineIds(osUpdatePolicyCommand.getMachineIds());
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

    private void verifyAddedDevices(List<String> addedMachineIds) {
        if (addedMachineIds.isEmpty()) {
            return;
        }
        List<Machine> addedMachines = deviceService.findByMachineIds(addedMachineIds);
        osUpdatePolicyValidator.validateAddedDevices(addedMachineIds, addedMachines);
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
