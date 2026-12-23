package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilterOption;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallRequestResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateOnDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateSeverityFilter;
import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateScanState;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReason;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceStatusCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOptionCount;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static java.util.Objects.requireNonNullElse;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.springframework.util.CollectionUtils.isEmpty;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdateResponseMapper {

    private static final String KB_ARTICLE_URL = "https://support.microsoft.com/help/";
    private static final Pattern KB_ARTICLE_ID = Pattern.compile("(?i)(?:KB)?(\\d+)");
    private static final Pattern KB_ARTICLE_IN_TITLE = Pattern.compile("(?i)\\bKB(\\d+)\\b");
    private static final Set<OsUpdateOnDeviceStatus> PENDING_STATUSES = EnumSet.of(
            OsUpdateOnDeviceStatus.NOT_INSTALLED, OsUpdateOnDeviceStatus.INSTALLING, OsUpdateOnDeviceStatus.FAILED,
            OsUpdateOnDeviceStatus.RESTART_PENDING);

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
                .cvssScore(osUpdate.getCvssScore())
                .enrichedAt(osUpdate.getEnrichedAt())
                .firstSeenAt(osUpdate.getFirstSeenAt())
                .skippedAt(osUpdate.getSkippedAt())
                .skippedBy(osUpdate.getSkippedBy())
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

    // deviceOsState null = the device sent no OS report.
    public OsUpdateOnDeviceResponse toDeviceResponse(OsUpdateOnDevice osUpdateOnDevice, DeviceOsState deviceOsState,
                                                     String cursor) {
        Instant lastScanAt = deviceOsState == null ? null : deviceOsState.getLastScanAt();
        OsUpdateScanState scanState = deviceOsState == null ? null : deviceOsState.getScanState();
        return OsUpdateOnDeviceResponse.builder()
                .machineId(osUpdateOnDevice.getMachineId())
                .identifier(osUpdateOnDevice.getIdentifier())
                .status(osUpdateOnDevice.getStatus())
                .pendingSince(osUpdateOnDevice.getPendingSince())
                .installedAt(osUpdateOnDevice.getInstalledAt())
                .lastInstallFailedAt(osUpdateOnDevice.getLastInstallFailedAt())
                .lastInstallErrorCode(osUpdateOnDevice.getLastInstallErrorCode())
                .failedInstallCount(osUpdateOnDevice.getFailedInstallCount())
                .lastScanAt(lastScanAt)
                .scanState(scanState)
                .cursor(cursor)
                .build();
    }

    // osUpdateResponse null = the updates of the tenant do not have it. The title is the name of the tenant's
    // update, else the one the install history of the device gives.
    // cursor null = the update is not of a page.
    public DeviceOsUpdateResponse toDeviceUpdateResponse(OsUpdateOnDevice osUpdateOnDevice,
                                                         OsUpdateResponse osUpdateResponse, String historyTitle,
                                                         String cursor) {
        String displayName = osUpdateResponse == null ? null : osUpdateResponse.getDisplayName();
        String title = isBlank(displayName) ? historyTitle : displayName;
        List<String> kbArticleIds = toKbArticleIds(osUpdateResponse, title);
        return DeviceOsUpdateResponse.builder()
                .machineId(osUpdateOnDevice.getMachineId())
                .identifier(osUpdateOnDevice.getIdentifier())
                .osUpdate(osUpdateResponse)
                .title(title)
                .kbArticleIds(kbArticleIds)
                .status(osUpdateOnDevice.getStatus())
                .pendingSince(osUpdateOnDevice.getPendingSince())
                .installedAt(osUpdateOnDevice.getInstalledAt())
                .lastInstallFailedAt(osUpdateOnDevice.getLastInstallFailedAt())
                .lastInstallErrorCode(osUpdateOnDevice.getLastInstallErrorCode())
                .failedInstallCount(osUpdateOnDevice.getFailedInstallCount())
                .cursor(cursor)
                .build();
    }

    public OsUpdateStabilityResponse toStabilityResponse(OsUpdateStability stability) {
        List<OsUpdateStabilityResponse.Reason> reasons = stability.getReasons().stream()
                .map(OsUpdateResponseMapper::toStabilityReason)
                .toList();
        return OsUpdateStabilityResponse.builder()
                .installedAt(stability.getInstalledAt())
                .installedTogether(stability.getInstalledTogether())
                .bootedAt(stability.getBootedAt())
                .status(stability.getStatus())
                .score(stability.getScore())
                .reasons(reasons)
                .onlineHours(stability.getOnlineHours())
                .closesAt(stability.getClosesAt())
                .windowsIndexBefore(stability.getWindowsIndexBefore())
                .windowsIndexAfter(stability.getWindowsIndexAfter())
                .build();
    }

    private static OsUpdateStabilityResponse.Reason toStabilityReason(OsUpdateStabilityReason reason) {
        return OsUpdateStabilityResponse.Reason.builder()
                .type(reason.getType())
                .afterInstall(reason.getAfterInstall())
                .expected(reason.getExpected())
                .firstDay(reason.getFirstDay())
                .penalty(reason.getPenalty())
                .programs(reason.getPrograms())
                .build();
    }

    public OsUpdateInstallRequestResponse toInstallRequestResponse(String requestId, int deviceCount,
                                                                   Instant createdAt) {
        return OsUpdateInstallRequestResponse.builder()
                .id(requestId)
                .deviceCount(deviceCount)
                .createdAt(createdAt)
                .build();
    }

    // osUpdateResponse null = the updates of the tenant do not have it.
    public OsUpdateInstallPreviewUpdateResponse toInstallPreviewUpdateResponse(String identifier,
                                                                               OsUpdateResponse osUpdateResponse,
                                                                               int deviceCount) {
        return OsUpdateInstallPreviewUpdateResponse.builder()
                .identifier(identifier)
                .osUpdate(osUpdateResponse)
                .deviceCount(deviceCount)
                .build();
    }

    // The devices that are not online are offline: a device that never sent a heartbeat too.
    public OsUpdateInstallPreviewResponse toInstallPreviewResponse(List<OsUpdateInstallPreviewUpdateResponse> updates,
                                                                   int deviceCount, int onlineDeviceCount) {
        return OsUpdateInstallPreviewResponse.builder()
                .updates(updates)
                .deviceCount(deviceCount)
                .onlineDeviceCount(onlineDeviceCount)
                .offlineDeviceCount(deviceCount - onlineDeviceCount)
                .build();
    }

    // Every status, the ones no device has too. filteredCount = the devices in the statuses of the filter.
    public OsUpdateDeviceFilters toOsUpdateDeviceFilters(List<OsUpdateOnDeviceStatusCount> statusCounts,
                                                         OsUpdateDeviceFilter osUpdateDeviceFilter,
                                                         long notManageableDeviceCount,
                                                         List<OsUpdateFilterOption> organizationIds) {
        Map<OsUpdateOnDeviceStatus, Long> deviceCountByStatus = toDeviceCountByStatus(statusCounts);
        List<OsUpdateFilterOption> statuses = toStatusOptions(deviceCountByStatus);
        long filteredDeviceCount = countInStatuses(deviceCountByStatus, osUpdateDeviceFilter.getStatuses());
        return OsUpdateDeviceFilters.builder()
                .statuses(statuses)
                .organizationIds(organizationIds)
                .filteredCount(Math.toIntExact(filteredDeviceCount))
                .notManageableDeviceCount(Math.toIntExact(notManageableDeviceCount))
                .build();
    }

    // Every status, the ones no update of the device has too. filteredCount = the updates in the requested
    // statuses; none requested = every status.
    public DeviceOsUpdateFilters toDeviceOsUpdateFilters(Map<OsUpdateOnDeviceStatus, Long> updateCountByStatus,
                                                         List<OsUpdateOnDeviceStatus> requestedStatuses) {
        List<OsUpdateFilterOption> statuses = toStatusOptions(updateCountByStatus);
        long filteredUpdateCount = countInStatuses(updateCountByStatus, requestedStatuses);
        return DeviceOsUpdateFilters.builder()
                .statuses(statuses)
                .filteredCount(Math.toIntExact(filteredUpdateCount))
                .build();
    }

    // Every product type, the ones no policy has too. A policy with no product type is in no option.
    public OsUpdatePolicyFilters toOsUpdatePolicyFilters(Map<OsProductType, Long> policyCountByOsProductType,
                                                         long withoutOsProductTypeCount,
                                                         List<OsUpdateFilterOption> organizationIds,
                                                         long filteredCount) {
        List<OsUpdateFilterOption> osProductTypes = Arrays.stream(OsProductType.values())
                .map(osProductType -> toFilterOption(osProductType.name(),
                        policyCountByOsProductType.get(osProductType)))
                .toList();
        return OsUpdatePolicyFilters.builder()
                .osProductTypes(osProductTypes)
                .withoutOsProductTypeCount(Math.toIntExact(withoutOsProductTypeCount))
                .organizationIds(organizationIds)
                .filteredCount(Math.toIntExact(filteredCount))
                .build();
    }

    // One option per organization of the counts, labelled with its name, by name. An organization that is gone is
    // labelled with its id.
    public List<OsUpdateFilterOption> toOrganizationOptions(Map<String, Long> countByOrganizationId,
                                                            List<Organization> organizations) {
        Map<String, String> nameByOrganizationId = organizations.stream()
                .filter(organization -> organization.getName() != null)
                .collect(Collectors.toMap(Organization::getOrganizationId, Organization::getName,
                        (first, second) -> first));
        return countByOrganizationId.entrySet().stream()
                .map(countOfOrganization -> OsUpdateFilterOption.builder()
                        .value(countOfOrganization.getKey())
                        .label(nameByOrganizationId.getOrDefault(countOfOrganization.getKey(),
                                countOfOrganization.getKey()))
                        .count(Math.toIntExact(countOfOrganization.getValue()))
                        .build())
                .sorted(Comparator.comparing(OsUpdateFilterOption::getLabel, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(OsUpdateFilterOption::getValue))
                .toList();
    }

    private static List<OsUpdateFilterOption> toStatusOptions(Map<OsUpdateOnDeviceStatus, Long> countByStatus) {
        return Arrays.stream(OsUpdateOnDeviceStatus.values())
                .map(status -> toFilterOption(status.name(), countByStatus.get(status)))
                .toList();
    }

    // requestedStatuses null or empty = every status.
    private static long countInStatuses(Map<OsUpdateOnDeviceStatus, Long> countByStatus,
                                        List<OsUpdateOnDeviceStatus> requestedStatuses) {
        List<OsUpdateOnDeviceStatus> filteredStatuses = isEmpty(requestedStatuses)
                ? Arrays.asList(OsUpdateOnDeviceStatus.values())
                : requestedStatuses;
        return filteredStatuses.stream()
                .distinct()
                .mapToLong(status -> countByStatus.getOrDefault(status, 0L))
                .sum();
    }

    // The status counts of one update. Pending = every status but INSTALLED.
    public OsUpdateDeviceCounts toOsUpdateDeviceCounts(List<OsUpdateOnDeviceStatusCount> statusCounts) {
        Map<OsUpdateOnDeviceStatus, Long> deviceCountByStatus = toDeviceCountByStatus(statusCounts);
        long pendingDevices = PENDING_STATUSES.stream()
                .mapToLong(status -> deviceCountByStatus.getOrDefault(status, 0L))
                .sum();
        long installedDevices = deviceCountByStatus.getOrDefault(OsUpdateOnDeviceStatus.INSTALLED, 0L);
        long failedDevices = deviceCountByStatus.getOrDefault(OsUpdateOnDeviceStatus.FAILED, 0L);
        int pendingDeviceCount = Math.toIntExact(pendingDevices);
        int installedDeviceCount = Math.toIntExact(installedDevices);
        int failedDeviceCount = Math.toIntExact(failedDevices);
        return OsUpdateDeviceCounts.builder()
                .pendingDeviceCount(pendingDeviceCount)
                .installedDeviceCount(installedDeviceCount)
                .failedDeviceCount(failedDeviceCount)
                .build();
    }

    private static Map<OsUpdateOnDeviceStatus, Long> toDeviceCountByStatus(
            List<OsUpdateOnDeviceStatusCount> statusCounts) {
        Map<OsUpdateOnDeviceStatus, Long> deviceCountByStatus = new EnumMap<>(OsUpdateOnDeviceStatus.class);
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

    // An update the device only has in its install history has no KB article ids: its title names the article.
    private static List<String> toKbArticleIds(OsUpdateResponse osUpdateResponse, String title) {
        List<String> kbArticleIds = osUpdateResponse == null ? null : osUpdateResponse.getKbArticleIds();
        if (!isEmpty(kbArticleIds)) {
            return kbArticleIds;
        }
        if (title == null) {
            return List.of();
        }
        return KB_ARTICLE_IN_TITLE.matcher(title).results()
                .map(kbArticle -> kbArticle.group(1))
                .distinct()
                .toList();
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
