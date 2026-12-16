package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.DiskEncryptionDevicePage;
import com.openframe.api.dto.mdm.DiskEncryptionDevicePage.Entry;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.FailedFirstCursor;
import com.openframe.api.mapper.DeviceMdmResponseMapper;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.repository.device.mdm.DiskEncryptionDeviceRepository;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.DiskEncryptionStates;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    static final int MAX_PAGE_SIZE = 100;
    static final String INVALID_CURSOR = "Invalid disk encryption device cursor";
    private static final int MIN_PAGE_SIZE = 1;
    private static final List<DiskEncryptionState> COUNTED = List.of(ENCRYPTED, ENCRYPTING, VERIFYING, PENDING, FAILED);

    private final DiskEncryptionDeviceRepository deviceRepository;
    private final WindowsDiskEncryptionSettingsRepository settingsRepository;
    private final DiskEncryptionOrganizations diskEncryptionOrganizations;
    private final DeviceMdmResponseMapper deviceMdmResponseMapper;
    private final TenantIdProvider tenantIdProvider;

    public DiskEncryptionDevicePage page(List<String> organizationIds, List<DiskEncryptionState> states, Integer first,
                                         String after) {
        int size = pageSize(first);
        String position = position(after);
        String tenantId = tenantIdProvider.getTenantId();
        Set<String> organizations = organizationsOf(organizationIds);
        Set<DiskEncryptionState> requested = statesOf(states);
        List<Entry> entries = new ArrayList<>();
        if (shouldReadFailedGroup(position, requested)) {
            String afterFailedId = FailedFirstCursor.afterFailed(position).orElse(null);
            List<Machine> failed = deviceRepository.page(tenantId, organizations, Set.of(FAILED), afterFailedId,
                    size + 1);
            entries.addAll(entries(failed, true));
        }
        Set<DiskEncryptionState> others = EnumSet.noneOf(DiskEncryptionState.class);
        others.addAll(requested);
        others.remove(FAILED);
        int remaining = size + 1 - entries.size();
        if (remaining > 0) {
            String afterOtherId = FailedFirstCursor.afterOther(position).orElse(null);
            List<Machine> rest = deviceRepository.page(tenantId, organizations, others, afterOtherId, remaining);
            entries.addAll(entries(rest, false));
        }
        long filteredCount = deviceRepository.count(tenantId, organizations, requested);
        return DiskEncryptionDevicePage.builder()
                .entries(entries.stream().limit(size).toList())
                .hasNextPage(entries.size() > size)
                .hasPreviousPage(position != null)
                .filteredCount(Math.toIntExact(filteredCount))
                .build();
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

    private static boolean shouldReadFailedGroup(String position, Set<DiskEncryptionState> requested) {
        return !FailedFirstCursor.isPastFailed(position) && requested.contains(FAILED);
    }

    private List<Entry> entries(List<Machine> machines, boolean failed) {
        return machines.stream()
                .map(machine -> new Entry(deviceMdmResponseMapper.toDiskEncryptionDeviceStatus(machine),
                        CursorCodec.encode(FailedFirstCursor.of(failed, machine.getMachineId()))))
                .toList();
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

    private static int pageSize(Integer first) {
        int size = first == null ? DEFAULT_PAGE_SIZE : first;
        if (size < MIN_PAGE_SIZE || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("Request between " + MIN_PAGE_SIZE + " and " + MAX_PAGE_SIZE + " devices");
        }
        return size;
    }

    private static String position(String after) {
        if (after == null) {
            return null;
        }
        String position = CursorCodec.decode(after);
        if (!FailedFirstCursor.isValid(position)) {
            throw new BadRequestException(INVALID_CURSOR);
        }
        return position;
    }
}
