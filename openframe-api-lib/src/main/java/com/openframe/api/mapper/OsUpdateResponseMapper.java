package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceStatus;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilterOption;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateSeverityFilter;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import com.openframe.data.repository.rmm.osupdate.InstalledOsUpdateDevice;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOptionCount;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static java.util.Objects.requireNonNullElse;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdateResponseMapper {

    public OsUpdateResponse toResponse(OsUpdate osUpdate, String cursor) {
        return OsUpdateResponse.builder()
                .id(osUpdate.getId())
                .platform(osUpdate.getPlatform())
                .identifier(osUpdate.getIdentifier())
                .displayName(osUpdate.getDisplayName())
                .displayVersion(osUpdate.getDisplayVersion())
                .kbArticleIds(requireNonNullElse(osUpdate.getKbArticleIds(), List.of()))
                .severity(osUpdate.getSeverity())
                .categories(requireNonNullElse(osUpdate.getCategories(), List.of()))
                .categoryIds(requireNonNullElse(osUpdate.getCategoryIds(), List.of()))
                .updateType(osUpdate.getUpdateType())
                .classification(osUpdate.getClassification())
                .cveIds(requireNonNullElse(osUpdate.getCveIds(), List.of()))
                .publishedAt(osUpdate.getPublishedAt())
                .sizeBytes(osUpdate.getSizeBytes())
                .rebootBehavior(osUpdate.getRebootBehavior())
                .browseOnly(osUpdate.getBrowseOnly())
                .exploited(osUpdate.getExploited())
                .enrichedAt(osUpdate.getEnrichedAt())
                .firstSeenAt(osUpdate.getFirstSeenAt())
                .cursor(cursor)
                .build();
    }

    // Every value of a field is an option, the ones no update has too. WARNING: a severity option carries the
    // name of the stored severity, and the client sends it back as OsUpdateSeverityFilter: the names must match.
    public OsUpdateFilters toOsUpdateFilters(List<OsUpdateOptionCount> classificationCounts,
                                             List<OsUpdateOptionCount> severityCounts, long filteredCount) {
        Map<String, Long> updateCountByClassification = toUpdateCountByValue(classificationCounts);
        Map<String, Long> updateCountBySeverity = toUpdateCountByValue(severityCounts);
        List<OsUpdateFilterOption> classifications = Arrays.stream(OsUpdateClassification.values())
                .map(OsUpdateClassification::name)
                .map(classification -> toFilterOption(classification, updateCountByClassification))
                .toList();
        List<OsUpdateFilterOption> severities = new ArrayList<>();
        Arrays.stream(OsUpdateSeverity.values())
                .map(OsUpdateSeverity::name)
                .map(severity -> toFilterOption(severity, updateCountBySeverity))
                .forEach(severities::add);
        String withoutSeverityValue = OsUpdateSeverityFilter.NONE.name();
        Long updateCountWithoutSeverity = updateCountBySeverity.get(null);
        OsUpdateFilterOption withoutSeverity = toFilterOption(withoutSeverityValue, updateCountWithoutSeverity);
        severities.add(withoutSeverity);
        int filteredUpdateCount = Math.toIntExact(filteredCount);
        return OsUpdateFilters.builder()
                .classifications(classifications)
                .severities(severities)
                .filteredCount(filteredUpdateCount)
                .build();
    }

    public OsUpdateDeviceResponse toPendingDeviceResponse(DeviceOsPendingUpdate pendingUpdate, String cursor) {
        return OsUpdateDeviceResponse.builder()
                .machineId(pendingUpdate.getMachineId())
                .status(OsUpdateDeviceStatus.PENDING)
                .discoveredAt(pendingUpdate.getDiscoveredAt())
                .cursor(cursor)
                .build();
    }

    public OsUpdateDeviceResponse toInstalledDeviceResponse(InstalledOsUpdateDevice installedDevice, String cursor) {
        return OsUpdateDeviceResponse.builder()
                .machineId(installedDevice.getMachineId())
                .status(OsUpdateDeviceStatus.INSTALLED)
                .installedAt(installedDevice.getInstalledAt())
                .cursor(cursor)
                .build();
    }

    // The updates that have no value are counted under the null key.
    private static Map<String, Long> toUpdateCountByValue(List<OsUpdateOptionCount> optionCounts) {
        Map<String, Long> updateCountByValue = new HashMap<>();
        optionCounts.forEach(
                optionCount -> updateCountByValue.put(optionCount.getValue(), optionCount.getUpdateCount()));
        return updateCountByValue;
    }

    private static OsUpdateFilterOption toFilterOption(String value, Map<String, Long> updateCountByValue) {
        Long updateCount = updateCountByValue.get(value);
        return toFilterOption(value, updateCount);
    }

    private static OsUpdateFilterOption toFilterOption(String value, Long updateCount) {
        int count = updateCount == null ? 0 : Math.toIntExact(updateCount);
        return OsUpdateFilterOption.builder()
                .value(value)
                .label(value)
                .count(count)
                .build();
    }
}
