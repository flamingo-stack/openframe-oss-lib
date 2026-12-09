package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateHistoryEntryResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.mapper.DeviceOsResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.repository.rmm.osupdate.DeviceOsUpdateHistoryRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

// Reads the install history of a device: every install attempt it reported, kept for the retention.
// WARNING: client-core has a DeviceOsUpdateHistoryService bean too; the name keeps both in one context
@Service("apiDeviceOsUpdateHistoryService")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceOsUpdateHistoryService {

    private final DeviceOsUpdateHistoryRepository deviceOsUpdateHistoryRepository;
    private final DeviceService deviceService;
    private final CursorPageAssembler cursorPageAssembler;
    private final DeviceOsResponseMapper deviceOsResponseMapper;
    private final TenantIdProvider tenantIdProvider;

    public GenericQueryResult<DeviceOsUpdateHistoryEntryResponse> listUpdateHistory(
            String machineId, CursorPaginationCriteria pagination) {
        deviceService.verifyExists(machineId);
        CursorPaginationCriteria normalizedPagination = pagination.normalize();
        List<DeviceOsUpdateHistoryEntry> fetchedEntries = deviceOsUpdateHistoryRepository.findPage(
                tenantIdProvider.getTenantId(), machineId, normalizedPagination.getCursor(),
                normalizedPagination.getLimit() + 1);
        return cursorPageAssembler.toPage(fetchedEntries, normalizedPagination, this::toResponse,
                DeviceOsUpdateHistoryEntryResponse::getCursor);
    }

    // The name of each update as the latest entry of the device's history gives it. An update the history does
    // not name is absent.
    public Map<String, String> findTitlesByIdentifier(String machineId, Collection<String> identifiers) {
        if (identifiers.isEmpty()) {
            return Map.of();
        }
        List<DeviceOsUpdateHistoryEntry> latestFirstEntries = deviceOsUpdateHistoryRepository
                .findByTenantIdAndMachineIdAndIdentifierInOrderByInstalledAtDesc(
                        tenantIdProvider.getTenantId(), machineId, identifiers);
        return latestFirstEntries.stream()
                .filter(historyEntry -> historyEntry.getTitle() != null)
                .collect(Collectors.toMap(DeviceOsUpdateHistoryEntry::getIdentifier,
                        DeviceOsUpdateHistoryEntry::getTitle, (latestTitle, earlierTitle) -> latestTitle));
    }

    private DeviceOsUpdateHistoryEntryResponse toResponse(DeviceOsUpdateHistoryEntry historyEntry) {
        String rawCursor = deviceOsUpdateHistoryRepository.encodeCursor(historyEntry);
        return deviceOsResponseMapper.toResponse(historyEntry, CursorCodec.encode(rawCursor));
    }
}
