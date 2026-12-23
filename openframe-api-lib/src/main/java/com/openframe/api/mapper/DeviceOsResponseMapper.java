package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.DeviceOsPendingUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsStateResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateHistoryEntryResponse;
import com.openframe.api.service.rmm.osupdate.release.WindowsRelease;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class DeviceOsResponseMapper {

    public DeviceOsStateResponse toResponse(DeviceOsState deviceOsState) {
        return DeviceOsStateResponse.builder()
                .platform(deviceOsState.getPlatform())
                .osVersion(deviceOsState.getOsVersion())
                .osBuild(deviceOsState.getOsBuild())
                .osProductName(deviceOsState.getOsProductName())
                .osProductType(deviceOsState.getOsProductType())
                .scanState(deviceOsState.getScanState())
                .lastScanAt(deviceOsState.getLastScanAt())
                .pendingUpdatesConfidence(deviceOsState.getPendingUpdatesConfidence())
                .patchState(deviceOsState.getPatchState())
                .rebootPending(deviceOsState.getRebootPending())
                .rebootPendingSince(deviceOsState.getRebootPendingSince())
                .restartPrompt(deviceOsState.getRestartPrompt())
                .manageability(deviceOsState.getManageability())
                .osUpdateAuthorization(deviceOsState.getOsUpdateAuthorization())
                .lastOsInstall(deviceOsState.getLastOsInstall())
                .osUpdateInstall(deviceOsState.getOsUpdateInstall())
                .windowsStabilityIndex(deviceOsState.getWindowsStabilityIndex())
                .reportedAt(deviceOsState.getReportedAt())
                .receivedAt(deviceOsState.getReceivedAt())
                .build();
    }

    // windowsRelease is the row of the edition group of the device; null = no end of support is known.
    public LocalDate toEndOfSupportAt(WindowsRelease windowsRelease) {
        return OsVersionResponseMapper.toEndOfSupportAt(windowsRelease);
    }

    public Boolean toSupportEnded(WindowsRelease windowsRelease, LocalDate today) {
        LocalDate endOfSupportAt = OsVersionResponseMapper.toEndOfSupportAt(windowsRelease);
        return OsVersionResponseMapper.toSupportEnded(endOfSupportAt, today);
    }

    // The pending update says what waits on this device, the OS update says what it is.
    public DeviceOsPendingUpdateResponse toResponse(DeviceOsPendingUpdate pendingUpdate, OsUpdate osUpdate) {
        return DeviceOsPendingUpdateResponse.builder()
                .identifier(pendingUpdate.getIdentifier())
                .discoveredAt(pendingUpdate.getDiscoveredAt())
                .downloaded(pendingUpdate.getDownloaded())
                .macosPresence(pendingUpdate.getMacosPresence())
                .displayName(osUpdate.getDisplayName())
                .displayVersion(osUpdate.getDisplayVersion())
                .kbArticleIds(orEmpty(osUpdate.getKbArticleIds()))
                .severity(osUpdate.getSeverity())
                .categories(orEmpty(osUpdate.getCategories()))
                .categoryIds(orEmpty(osUpdate.getCategoryIds()))
                .updateType(osUpdate.getUpdateType())
                .classification(osUpdate.getClassification())
                .cveIds(orEmpty(osUpdate.getCveIds()))
                .publishedAt(osUpdate.getPublishedAt())
                .sizeBytes(osUpdate.getSizeBytes())
                .rebootBehavior(osUpdate.getRebootBehavior())
                .browseOnly(osUpdate.getBrowseOnly())
                .exploited(osUpdate.getExploited())
                .enrichedAt(osUpdate.getEnrichedAt())
                .build();
    }

    public DeviceOsUpdateHistoryEntryResponse toResponse(DeviceOsUpdateHistoryEntry historyEntry, String cursor) {
        return DeviceOsUpdateHistoryEntryResponse.builder()
                .identifier(historyEntry.getIdentifier())
                .title(historyEntry.getTitle())
                .installedAt(historyEntry.getInstalledAt())
                .operation(historyEntry.getOperation())
                .result(historyEntry.getResult())
                .errorCode(historyEntry.getErrorCode())
                .cursor(cursor)
                .build();
    }

    private static List<String> orEmpty(List<String> values) {
        return values != null ? values : List.of();
    }
}
