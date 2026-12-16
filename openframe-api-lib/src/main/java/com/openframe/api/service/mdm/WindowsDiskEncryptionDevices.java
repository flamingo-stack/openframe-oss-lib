package com.openframe.api.service.mdm;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.mdm.DiskEncryptionDeviceStatus;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.FailedFirstCursor;
import com.openframe.api.mapper.DeviceMdmResponseMapper;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.api.service.shared.FailedFirstPages;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.repository.device.mdm.DiskEncryptionDeviceRepository;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.DiskEncryptionStates;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static com.openframe.data.document.device.DiskEncryptionState.ENCRYPTED;
import static com.openframe.data.document.device.DiskEncryptionState.ENCRYPTING;
import static com.openframe.data.document.device.DiskEncryptionState.FAILED;
import static com.openframe.data.document.device.DiskEncryptionState.PENDING;
import static com.openframe.data.document.device.DiskEncryptionState.VERIFYING;
import static org.springframework.util.CollectionUtils.isEmpty;

@Service
@RequiredArgsConstructor
public class WindowsDiskEncryptionDevices {

    static final int DEFAULT_PAGE_SIZE = 50;
    static final String INVALID_CURSOR = "Invalid disk encryption device cursor";
    private static final String DEVICES = "devices";
    private static final List<DiskEncryptionState> COUNTED = List.of(ENCRYPTED, ENCRYPTING, VERIFYING, PENDING, FAILED);

    private final DiskEncryptionDeviceRepository deviceRepository;
    private final WindowsDiskEncryptionSettingsRepository settingsRepository;
    private final DiskEncryptionOrganizations diskEncryptionOrganizations;
    private final DeviceMdmResponseMapper deviceMdmResponseMapper;
    private final CursorPageAssembler cursorPageAssembler;
    private final TenantIdProvider tenantIdProvider;

    public CountedGenericQueryResult<DiskEncryptionDeviceStatus> page(List<String> organizationIds,
                                                                     List<DiskEncryptionState> states, Integer first,
                                                                     String after) {
        int size = FailedFirstPages.pageSize(first, DEFAULT_PAGE_SIZE, DEVICES);
        String position = FailedFirstPages.position(after, INVALID_CURSOR);
        String tenantId = tenantIdProvider.getTenantId();
        Set<String> organizations = organizationsOf(organizationIds);
        Set<DiskEncryptionState> requested = statesOf(states);
        Set<DiskEncryptionState> failed = EnumSet.copyOf(requested);
        failed.retainAll(Set.of(FAILED));
        Set<DiskEncryptionState> others = EnumSet.copyOf(requested);
        others.remove(FAILED);
        List<DiskEncryptionDeviceStatus> fetched = FailedFirstPages.read(position, size + 1,
                (afterId, rows) -> group(tenantId, organizations, failed, afterId, rows),
                (afterId, rows) -> group(tenantId, organizations, others, afterId, rows));
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(size).cursor(position).build();
        Function<DiskEncryptionDeviceStatus, DiskEncryptionDeviceStatus> asIs = Function.identity();
        GenericQueryResult<DiskEncryptionDeviceStatus> page = cursorPageAssembler.toPage(fetched, pagination, asIs,
                WindowsDiskEncryptionDevices::cursorOf);
        long filteredCount = deviceRepository.count(tenantId, organizations, requested);
        int filtered = Math.toIntExact(filteredCount);
        return CountedGenericQueryResult.<DiskEncryptionDeviceStatus>builder()
                .items(page.getItems())
                .pageInfo(page.getPageInfo())
                .filteredCount(filtered)
                .build();
    }

    public static String cursorOf(DiskEncryptionDeviceStatus device) {
        String machineId = device.getMachineId();
        String position = device.getState() == FAILED
                ? FailedFirstCursor.failed(machineId)
                : FailedFirstCursor.other(machineId);
        return FailedFirstPages.cursor(position);
    }

    public Map<DiskEncryptionState, Integer> countByState(Collection<String> organizationIds) {
        String tenantId = tenantIdProvider.getTenantId();
        Map<DiskEncryptionState, Integer> counts = new EnumMap<>(DiskEncryptionState.class);
        for (DiskEncryptionState state : COUNTED) {
            long count = deviceRepository.count(tenantId, organizationIds, Set.of(state));
            counts.put(state, Math.toIntExact(count));
        }
        return counts;
    }

    private List<DiskEncryptionDeviceStatus> group(String tenantId, Set<String> organizations,
                                                   Set<DiskEncryptionState> states, String afterMachineId, int rows) {
        if (states.isEmpty()) {
            return List.of();
        }
        List<Machine> machines = deviceRepository.page(tenantId, organizations, states, afterMachineId, rows);
        return machines.stream().map(deviceMdmResponseMapper::toDiskEncryptionDeviceStatus).toList();
    }

    private Set<String> organizationsOf(List<String> filter) {
        List<String> saved = settingsRepository.findFirstBy()
                .map(WindowsDiskEncryptionSettings::getOrganizationIds)
                .orElseGet(List::of);
        Set<String> required = new LinkedHashSet<>(diskEncryptionOrganizations.notDeleted(saved));
        if (!isEmpty(filter)) {
            required.retainAll(Set.copyOf(filter));
        }
        return required;
    }

    private static Set<DiskEncryptionState> statesOf(List<DiskEncryptionState> filter) {
        Set<DiskEncryptionState> states = EnumSet.copyOf(DiskEncryptionStates.IN_MDM);
        if (!isEmpty(filter)) {
            states.retainAll(Set.copyOf(filter));
        }
        return states;
    }
}
