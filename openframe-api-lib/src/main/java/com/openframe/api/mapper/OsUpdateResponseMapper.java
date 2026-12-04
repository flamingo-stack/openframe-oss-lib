package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilterOption;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateSeverityFilter;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceStatusCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOptionCount;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.util.Objects.requireNonNullElse;
import static org.springframework.util.CollectionUtils.isEmpty;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdateResponseMapper {

    private static final String KB_ARTICLE_URL = "https://support.microsoft.com/help/";
    private static final Pattern KB_ARTICLE_ID = Pattern.compile("(?i)(?:KB)?(\\d+)");
    private static final Set<OsUpdateDeviceStatus> PENDING_STATUSES = EnumSet.of(
            OsUpdateDeviceStatus.NOT_INSTALLED, OsUpdateDeviceStatus.FAILED, OsUpdateDeviceStatus.RESTART_PENDING);

    public OsUpdateResponse toResponse(OsUpdate osUpdate, String cursor) {
        List<String> kbArticleIds = requireNonNullElse(osUpdate.getKbArticleIds(), List.of());
        String releaseNotesUrl = toReleaseNotesUrl(kbArticleIds);
        return OsUpdateResponse.builder()
                .id(osUpdate.getId())
                .platform(osUpdate.getPlatform())
                .identifier(osUpdate.getIdentifier())
                .displayName(osUpdate.getDisplayName())
                .displayVersion(osUpdate.getDisplayVersion())
                .kbArticleIds(kbArticleIds)
                .releaseNotesUrl(releaseNotesUrl)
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

    // WARNING: a severity option carries the name of the stored severity, and the client sends it back as
    // OsUpdateSeverityFilter: the names must match.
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

    // lastScanAt null = the device has no OS state or never scanned.
    public OsUpdateDeviceResponse toDeviceResponse(OsUpdateDevice osUpdateDevice, Instant lastScanAt, String cursor) {
        return OsUpdateDeviceResponse.builder()
                .machineId(osUpdateDevice.getMachineId())
                .status(osUpdateDevice.getStatus())
                .pendingSince(osUpdateDevice.getPendingSince())
                .installedAt(osUpdateDevice.getInstalledAt())
                .lastInstallFailedAt(osUpdateDevice.getLastInstallFailedAt())
                .lastInstallErrorCode(osUpdateDevice.getLastInstallErrorCode())
                .lastScanAt(lastScanAt)
                .cursor(cursor)
                .build();
    }

    // osUpdateResponse null = the updates of the tenant do not have it; historyTitle names it then.
    public DeviceOsUpdateResponse toDeviceUpdateResponse(OsUpdateDevice osUpdateDevice,
                                                         OsUpdateResponse osUpdateResponse, String historyTitle) {
        String title = osUpdateResponse == null ? historyTitle : osUpdateResponse.getDisplayName();
        return DeviceOsUpdateResponse.builder()
                .identifier(osUpdateDevice.getIdentifier())
                .osUpdate(osUpdateResponse)
                .title(title)
                .status(osUpdateDevice.getStatus())
                .pendingSince(osUpdateDevice.getPendingSince())
                .installedAt(osUpdateDevice.getInstalledAt())
                .lastInstallFailedAt(osUpdateDevice.getLastInstallFailedAt())
                .lastInstallErrorCode(osUpdateDevice.getLastInstallErrorCode())
                .build();
    }

    // Every status, the ones no device has too. filteredCount = the devices in the statuses of the filter.
    public OsUpdateDeviceFilters toOsUpdateDeviceFilters(List<OsUpdateDeviceStatusCount> statusCounts,
                                                         OsUpdateDeviceFilter osUpdateDeviceFilter,
                                                         long notManageableDeviceCount) {
        Map<OsUpdateDeviceStatus, Long> deviceCountByStatus = toDeviceCountByStatus(statusCounts);
        List<OsUpdateFilterOption> statuses = Arrays.stream(OsUpdateDeviceStatus.values())
                .map(status -> toFilterOption(status.name(), deviceCountByStatus.get(status)))
                .toList();
        List<OsUpdateDeviceStatus> requestedStatuses = osUpdateDeviceFilter.getStatuses();
        List<OsUpdateDeviceStatus> filteredStatuses = isEmpty(requestedStatuses)
                ? Arrays.asList(OsUpdateDeviceStatus.values())
                : requestedStatuses;
        long filteredDeviceCount = filteredStatuses.stream()
                .distinct()
                .mapToLong(status -> deviceCountByStatus.getOrDefault(status, 0L))
                .sum();
        return OsUpdateDeviceFilters.builder()
                .statuses(statuses)
                .filteredCount(Math.toIntExact(filteredDeviceCount))
                .notManageableDeviceCount(Math.toIntExact(notManageableDeviceCount))
                .build();
    }

    // The status counts of one update. Pending = every status but INSTALLED.
    public OsUpdateDeviceCounts toOsUpdateDeviceCounts(List<OsUpdateDeviceStatusCount> statusCounts) {
        Map<OsUpdateDeviceStatus, Long> deviceCountByStatus = toDeviceCountByStatus(statusCounts);
        long pendingDevices = PENDING_STATUSES.stream()
                .mapToLong(status -> deviceCountByStatus.getOrDefault(status, 0L))
                .sum();
        long installedDevices = deviceCountByStatus.getOrDefault(OsUpdateDeviceStatus.INSTALLED, 0L);
        long failedDevices = deviceCountByStatus.getOrDefault(OsUpdateDeviceStatus.FAILED, 0L);
        int pendingDeviceCount = Math.toIntExact(pendingDevices);
        int installedDeviceCount = Math.toIntExact(installedDevices);
        int failedDeviceCount = Math.toIntExact(failedDevices);
        return OsUpdateDeviceCounts.builder()
                .pendingDeviceCount(pendingDeviceCount)
                .installedDeviceCount(installedDeviceCount)
                .failedDeviceCount(failedDeviceCount)
                .build();
    }

    private static Map<OsUpdateDeviceStatus, Long> toDeviceCountByStatus(
            List<OsUpdateDeviceStatusCount> statusCounts) {
        Map<OsUpdateDeviceStatus, Long> deviceCountByStatus = new EnumMap<>(OsUpdateDeviceStatus.class);
        statusCounts.forEach(
                statusCount -> deviceCountByStatus.put(statusCount.getStatus(), statusCount.getDeviceCount()));
        return deviceCountByStatus;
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

    // Null = the update names no KB article (a driver, for one): there is nothing to link to.
    private static String toReleaseNotesUrl(List<String> kbArticleIds) {
        if (kbArticleIds.isEmpty()) {
            return null;
        }
        String firstKbArticleId = kbArticleIds.get(0).trim();
        Matcher kbArticleId = KB_ARTICLE_ID.matcher(firstKbArticleId);
        if (!kbArticleId.matches()) {
            return null;
        }
        String kbNumber = kbArticleId.group(1);
        return KB_ARTICLE_URL + kbNumber;
    }
}
