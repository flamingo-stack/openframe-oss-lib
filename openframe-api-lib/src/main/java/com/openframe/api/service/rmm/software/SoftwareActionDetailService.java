package com.openframe.api.service.rmm.software;

import com.openframe.api.dto.rmm.software.SoftwareActionDeviceFilterInput;
import com.openframe.api.dto.rmm.software.SoftwareActionDeviceFilters;
import com.openframe.api.dto.rmm.software.SoftwareActionDeviceResponse;
import com.openframe.api.dto.rmm.software.SoftwareFilterOption;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.schedule.DeviceOnlineDispatchStatus;
import com.openframe.data.document.rmm.schedule.SoftwareScheduleMachineAssigned;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.software.PackageUpdateDeviceState;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareActionKind;
import com.openframe.data.document.rmm.software.SoftwareActionStatus;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.rmm.PackageUpdateDeviceStateRepository;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.repository.rmm.SoftwareBundleOnlineDispatchRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleMachineAssignedRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleOnlineDispatchRepository;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Service
@ConditionalOnProperty(name = "openframe.rmm.software.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SoftwareActionDetailService {

    private static final List<Function<SoftwareActionDeviceResponse, String>> SEARCHABLE = List.of(
            SoftwareActionDeviceResponse::getHostname,
            SoftwareActionDeviceResponse::getMachineId,
            SoftwareActionDeviceResponse::getOrganizationName,
            SoftwareActionDetailService::statusLabel,
            SoftwareActionDeviceResponse::getStdout,
            SoftwareActionDeviceResponse::getStderr,
            SoftwareActionDeviceResponse::getError);

    private final ScriptExecutionRepository scriptExecutionRepository;
    private final SoftwareBundleOnlineDispatchRepository bundleOnlineDispatchRepository;
    private final SoftwareScheduleOnlineDispatchRepository scheduleOnlineDispatchRepository;
    private final SoftwareScheduleMachineAssignedRepository scheduleMachineAssignedRepository;
    private final PackageUpdateDeviceStateRepository packageUpdateDeviceStateRepository;
    private final MachineRepository machineRepository;
    private final OrganizationRepository organizationRepository;
    private final TagAssignmentRepository tagAssignmentRepository;
    private final TenantIdProvider tenantIdProvider;

    public List<SoftwareActionDeviceResponse> devices(String executionId, String bundleId, String scheduleId,
                                                      SoftwareActionDeviceFilterInput filter, String search) {
        List<SoftwareActionDeviceResponse> rows = rows(executionId, bundleId, scheduleId);
        Set<String> tagged = taggedMachines(rows, filter);
        return rows.stream()
                .filter(row -> matchesStatus(row, filter))
                .filter(row -> matchesCustomer(row, filter))
                .filter(row -> matchesTags(row, tagged))
                .filter(row -> matchesSearch(row, search))
                .toList();
    }

    public SoftwareActionDeviceFilters filters(String executionId, String bundleId, String scheduleId,
                                               SoftwareActionDeviceFilterInput filter, String search) {
        List<SoftwareActionDeviceResponse> rows = rows(executionId, bundleId, scheduleId);
        Set<String> tagged = taggedMachines(rows, filter);
        List<SoftwareActionDeviceResponse> inScope = rows.stream()
                .filter(row -> matchesTags(row, tagged))
                .filter(row -> matchesSearch(row, search))
                .toList();
        List<SoftwareActionDeviceResponse> ofCustomers = inScope.stream()
                .filter(row -> matchesCustomer(row, filter))
                .toList();
        Stream<String> organizationIds = inScope.stream()
                .filter(row -> matchesStatus(row, filter))
                .map(SoftwareActionDeviceResponse::getOrganizationId);
        long filteredCount = ofCustomers.stream()
                .filter(row -> matchesStatus(row, filter))
                .count();
        List<SoftwareFilterOption> statuses =
                SoftwareFilterOptions.enumFacet(ofCustomers, SoftwareActionDeviceResponse::getStatus);
        List<SoftwareFilterOption> organizations =
                SoftwareFilterOptions.organizations(organizationIds, organizationRepository);
        return SoftwareActionDeviceFilters.builder()
                .statuses(statuses)
                .organizations(organizations)
                .filteredCount((int) filteredCount)
                .build();
    }

    private List<SoftwareActionDeviceResponse> rows(String executionId, String bundleId, String scheduleId) {
        String tenantId = tenantIdProvider.getTenantId();
        Map<String, SoftwareActionDeviceResponse> byMachine = new LinkedHashMap<>();

        // 1. Baseline: a schedule's full target set as SCHEDULED (not-yet-fired schedules have no leaves).
        if (hasText(scheduleId)) {
            for (SoftwareScheduleMachineAssigned a : scheduleMachineAssignedRepository
                    .findByTenantIdAndSoftwareScheduleId(tenantId, scheduleId)) {
                byMachine.putIfAbsent(a.getMachineId(), pending(a.getMachineId(), SoftwareActionStatus.SCHEDULED, null));
            }
        }

        // 2. Overlay reconnect sentinels (offline devices armed at fire time) — EXPIRED overrides the baseline.
        addPending(byMachine, tenantId, bundleId, scheduleId);

        // 3. Overlay execution leaves — the real outcome wins over any pending state.
        if (hasText(executionId)) {
            List<ScriptExecution> leaves = scriptExecutionRepository.findByTenantIdAndExecutionId(tenantId, executionId);
            for (ScriptExecution leaf : leaves) {
                byMachine.put(leaf.getMachineId(), fromLeaf(leaf));
            }
            overlayWaiting(tenantId, leaves, byMachine);
        }

        enrichWithCustomer(tenantId, byMachine);
        return byMachine.values().stream().toList();
    }

    private static boolean matchesTags(SoftwareActionDeviceResponse row, Set<String> tagged) {
        return tagged == null || tagged.contains(row.getMachineId());
    }

    // null = no tag filter; a device matches when it carries any of the tags
    private Set<String> taggedMachines(List<SoftwareActionDeviceResponse> rows, SoftwareActionDeviceFilterInput filter) {
        if (filter == null || filter.getDeviceTagIds() == null || filter.getDeviceTagIds().isEmpty()) {
            return null;
        }
        if (rows.isEmpty()) {
            return Set.of();
        }
        List<String> machineIds = rows.stream().map(SoftwareActionDeviceResponse::getMachineId).toList();
        return tagAssignmentRepository.findByEntityIdInAndTagIdInAndEntityType(
                        machineIds, filter.getDeviceTagIds(), TagEntityType.DEVICE).stream()
                .map(TagAssignment::getEntityId)
                .collect(Collectors.toSet());
    }

    private void addPending(Map<String, SoftwareActionDeviceResponse> byMachine, String tenantId,
                            String bundleId, String scheduleId) {
        if (hasText(bundleId)) {
            bundleOnlineDispatchRepository.findByTenantIdAndBundleId(tenantId, bundleId).forEach(s -> {
                if (s.getStatus() == DeviceOnlineDispatchStatus.NEW) {
                    byMachine.put(s.getMachineId(), pending(s.getMachineId(), SoftwareActionStatus.IN_PROGRESS, null));
                }
                // DISPATCHED without a leaf = the package's OS did not apply to this device → not shown.
            });
        } else if (hasText(scheduleId)) {
            scheduleOnlineDispatchRepository.findByTenantIdAndScheduleId(tenantId, scheduleId).forEach(s -> {
                if (s.getStatus() == DeviceOnlineDispatchStatus.NEW) {
                    byMachine.put(s.getMachineId(), pending(s.getMachineId(), SoftwareActionStatus.SCHEDULED, null));
                } else if (s.getStatus() == DeviceOnlineDispatchStatus.EXPIRED) {
                    byMachine.put(s.getMachineId(), pending(s.getMachineId(), SoftwareActionStatus.FAILED,
                            "Device did not reconnect within the retry window"));
                }
            });
        }
    }

    // 4. A running package update reads WAITING from its device state, so rows recorded before the leaf carried
    // the waiting flag show it too.
    private void overlayWaiting(String tenantId, List<ScriptExecution> leaves,
                                Map<String, SoftwareActionDeviceResponse> byMachine) {
        Map<String, String> requestByMachine = new HashMap<>();
        for (ScriptExecution leaf : leaves) {
            if (hasText(leaf.getPackageUpdateRequestId()) && isRunning(leaf.getStatus())) {
                requestByMachine.put(leaf.getMachineId(), leaf.getPackageUpdateRequestId());
            }
        }
        if (requestByMachine.isEmpty()) {
            return;
        }
        for (PackageUpdateDeviceState state : packageUpdateDeviceStateRepository
                .findByTenantIdAndRequestIdIn(tenantId, new HashSet<>(requestByMachine.values()))) {
            if (state.getStatus() == SoftwareActionStatus.WAITING
                    && state.getRequestId().equals(requestByMachine.get(state.getMachineId()))) {
                SoftwareActionDeviceResponse row = byMachine.get(state.getMachineId());
                row.setStatus(SoftwareActionStatus.WAITING);
                row.setWaitingReason(state.getWaitingReason());
                row.setWaitingPhase(state.getWaitingPhase());
                row.setClosesAt(state.getClosesAt());
                row.setAskAgainAt(state.getAskAgainAt());
                row.setDeadlineAt(state.getDeadlineAt());
            }
        }
    }

    // Batch-load hostname and customer in two queries, not per row.
    private void enrichWithCustomer(String tenantId, Map<String, SoftwareActionDeviceResponse> byMachine) {
        if (byMachine.isEmpty()) {
            return;
        }
        Map<String, Machine> machines = new HashMap<>();
        machineRepository.findByTenantIdAndMachineIdIn(tenantId, byMachine.keySet())
                .forEach(m -> machines.put(m.getMachineId(), m));

        Set<String> organizationIds = new HashSet<>();
        machines.values().forEach(m -> {
            if (m.getOrganizationId() != null) {
                organizationIds.add(m.getOrganizationId());
            }
        });
        Map<String, String> organizationNames = new HashMap<>();
        if (!organizationIds.isEmpty()) {
            organizationRepository.findByOrganizationIdIn(organizationIds)
                    .forEach(o -> organizationNames.put(o.getOrganizationId(), o.getName()));
        }

        byMachine.forEach((machineId, row) -> {
            Machine m = machines.get(machineId);
            if (m != null) {
                row.setHostname(m.getHostname());
                row.setOrganizationId(m.getOrganizationId());
                row.setOrganizationName(organizationNames.get(m.getOrganizationId()));
                row.setDeviceStatus(m.getStatus());
                row.setConnectivity(m.getTelemetryStatus());
                row.setLastSeen(m.getLastSeen());
            }
        });
    }

    private static boolean matchesStatus(SoftwareActionDeviceResponse row, SoftwareActionDeviceFilterInput filter) {
        if (filter == null || filter.getStatuses() == null || filter.getStatuses().isEmpty()) {
            return true;
        }
        return filter.getStatuses().contains(row.getStatus());
    }

    private static boolean matchesCustomer(SoftwareActionDeviceResponse row, SoftwareActionDeviceFilterInput filter) {
        if (filter == null || filter.getOrganizationIds() == null || filter.getOrganizationIds().isEmpty()) {
            return true;
        }
        return row.getOrganizationId() != null && filter.getOrganizationIds().contains(row.getOrganizationId());
    }

    private static boolean matchesSearch(SoftwareActionDeviceResponse row, String search) {
        if (!hasText(search)) {
            return true;
        }
        String needle = search.trim().toLowerCase(Locale.ROOT);
        return SEARCHABLE.stream()
                .map(field -> field.apply(row))
                .anyMatch(value -> contains(value, needle));
    }

    private static String statusLabel(SoftwareActionDeviceResponse row) {
        SoftwareActionStatus status = row.getStatus();
        return status == null ? null : SoftwareFilterOptions.label(status);
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static SoftwareActionDeviceResponse fromLeaf(ScriptExecution leaf) {
        SoftwareActionKind kind = kindOf(leaf);
        return SoftwareActionDeviceResponse.builder()
                .executionRowId(leaf.getId())
                .executionId(leaf.getExecutionId())
                .machineId(leaf.getMachineId())
                .kind(kind)
                .status(deviceStatus(leaf.getStatus()))
                .exitCode(leaf.getExitCode())
                .stdout(leaf.getStdout())
                .stdoutTruncated(leaf.getStdoutTruncated())
                .stderr(leaf.getStderr())
                .stderrTruncated(leaf.getStderrTruncated())
                .error(leaf.getError())
                .dispatchedAt(leaf.getDispatchedAt())
                .finishedAt(leaf.getFinishedAt())
                .build();
    }

    private static SoftwareActionKind kindOf(ScriptExecution leaf) {
        SoftwareAction action = leaf.getSoftwareAction();
        if (action == null) {
            return null;
        }
        return leaf.getSource() == ExecutionSource.PACKAGE_AUTO_UPDATE ? SoftwareActionKind.AUTO_UPDATE : SoftwareActionKindMapper.kindOf(action);
    }

    private static SoftwareActionDeviceResponse pending(String machineId, SoftwareActionStatus status, String error) {
        return SoftwareActionDeviceResponse.builder()
                .machineId(machineId)
                .status(status)
                .error(error)
                .build();
    }

    private static boolean isRunning(ExecutionStatus status) {
        return status == null || status == ExecutionStatus.QUEUED || status == ExecutionStatus.RUNNING;
    }

    private static SoftwareActionStatus deviceStatus(ExecutionStatus status) {
        if (status == null) {
            return SoftwareActionStatus.IN_PROGRESS;
        }
        return switch (status) {
            case SUCCESS -> SoftwareActionStatus.COMPLETED;
            case SCRIPT_ERROR, FAILED, CANCELLED -> SoftwareActionStatus.FAILED;
            case QUEUED, RUNNING -> SoftwareActionStatus.IN_PROGRESS;
        };
    }
}
