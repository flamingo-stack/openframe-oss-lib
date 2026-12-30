package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceScope;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateWithDeviceCountsResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.exception.OsUpdateNotFoundException;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.audit.Audited;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceStatusCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateIdentifiersOfPlatform;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOptionCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateProductNamesOfIdentifier;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSort;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_SKIP;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_UNSKIP;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.springframework.util.CollectionUtils.isEmpty;

// WARNING: client-core has an OsUpdateService bean too; the name keeps both in one context
@Service("apiOsUpdateService")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class OsUpdateService {

    private final OsUpdateRepository osUpdateRepository;
    private final OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    private final CursorPageAssembler cursorPageAssembler;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;
    private final OsUpdateDeliveryRefresher osUpdateDeliveryRefresher;

    // A scope of some organizations: only the updates pending on or installed by their devices.
    public GenericQueryResult<OsUpdateResponse> listOsUpdates(OsUpdateFilter osUpdateFilter,
                                                              OsUpdateDeviceScope osUpdateDeviceScope,
                                                              SortInput sortInput,
                                                              CursorPaginationCriteria pagination) {
        CursorPaginationCriteria normalizedPagination = pagination.normalize();
        OsUpdateFilter scopedOsUpdateFilter = toScopedFilter(osUpdateFilter, osUpdateDeviceScope);
        OsUpdateSort osUpdateSort = toOsUpdateSort(sortInput);
        List<OsUpdate> fetchedOsUpdates = osUpdateRepository.findPage(tenantIdProvider.getTenantId(),
                scopedOsUpdateFilter, osUpdateSort, normalizedPagination.getCursor(),
                normalizedPagination.getLimit() + 1);
        return cursorPageAssembler.toPage(fetchedOsUpdates, normalizedPagination,
                osUpdate -> toResponse(osUpdate, osUpdateSort), OsUpdateResponse::getCursor);
    }

    // The page of listOsUpdates with the device counts of each update, counted in the same scope.
    public GenericQueryResult<OsUpdateWithDeviceCountsResponse> listOsUpdatesWithDeviceCounts(
            OsUpdateFilter osUpdateFilter, OsUpdateDeviceScope osUpdateDeviceScope, SortInput sortInput,
            CursorPaginationCriteria pagination) {
        GenericQueryResult<OsUpdateResponse> osUpdates =
                listOsUpdates(osUpdateFilter, osUpdateDeviceScope, sortInput, pagination);
        List<String> osUpdateIds = osUpdates.getItems().stream()
                .map(OsUpdateResponse::getId)
                .toList();
        Map<String, OsUpdateDeviceCounts> deviceCountsByOsUpdateId = countDevices(osUpdateIds, osUpdateDeviceScope);
        List<OsUpdateWithDeviceCountsResponse> osUpdatesWithDeviceCounts = osUpdates.getItems().stream()
                .map(osUpdateResponse -> toWithDeviceCounts(osUpdateResponse, deviceCountsByOsUpdateId))
                .toList();
        return GenericQueryResult.<OsUpdateWithDeviceCountsResponse>builder()
                .items(osUpdatesWithDeviceCounts)
                .pageInfo(osUpdates.getPageInfo())
                .build();
    }

    // The options of a field count the updates of the filter without that field, so the dropdown keeps every
    // value it can switch to. filteredCount = the updates of the whole filter.
    public OsUpdateFilters getOsUpdateFilters(OsUpdateFilter osUpdateFilter,
                                              OsUpdateDeviceScope osUpdateDeviceScope) {
        String tenantId = tenantIdProvider.getTenantId();
        OsUpdateFilter scopedOsUpdateFilter = toScopedFilter(osUpdateFilter, osUpdateDeviceScope);
        List<OsUpdateOptionCount> classificationCounts =
                osUpdateRepository.countByClassification(tenantId, scopedOsUpdateFilter);
        List<OsUpdateOptionCount> severityCounts = osUpdateRepository.countBySeverity(tenantId, scopedOsUpdateFilter);
        long filteredCount = osUpdateRepository.count(tenantId, scopedOsUpdateFilter);
        return osUpdateResponseMapper.toOsUpdateFilters(classificationCounts, severityCounts, filteredCount);
    }

    public Optional<OsUpdateResponse> findOsUpdate(String osUpdateId) {
        Optional<OsUpdate> osUpdate = osUpdateRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), osUpdateId);
        OsUpdateSort defaultOsUpdateSort = osUpdateRepository.getDefaultSort();
        return osUpdate.map(foundOsUpdate -> toResponse(foundOsUpdate, defaultOsUpdateSort));
    }

    // An identifier names one update within one platform. An identifier the tenant has no update of is absent.
    public Map<String, OsUpdate> findOsUpdatesByIdentifier(OsPlatform platform, Collection<String> identifiers) {
        if (identifiers.isEmpty()) {
            return Map.of();
        }
        List<OsUpdate> osUpdates = osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(
                tenantIdProvider.getTenantId(), platform, identifiers);
        return osUpdates.stream()
                .collect(Collectors.toMap(OsUpdate::getIdentifier, Function.identity()));
    }

    public Map<String, OsUpdateResponse> findOsUpdateResponsesByIdentifier(OsPlatform platform,
                                                                         Collection<String> identifiers) {
        Map<String, OsUpdate> osUpdateByIdentifier = findOsUpdatesByIdentifier(platform, identifiers);
        if (osUpdateByIdentifier.isEmpty()) {
            return Map.of();
        }
        OsUpdateSort defaultOsUpdateSort = osUpdateRepository.getDefaultSort();
        return osUpdateByIdentifier.values().stream()
                .collect(Collectors.toMap(OsUpdate::getIdentifier,
                        osUpdate -> toResponse(osUpdate, defaultOsUpdateSort)));
    }

    @Audited(action = OS_UPDATE_SKIP, targetId = "#osUpdateId")
    public OsUpdateResponse skipOsUpdate(String osUpdateId, String skippedBy) {
        CallerCustomers.requireEveryCustomer();
        OsUpdate osUpdate = getOsUpdate(osUpdateId);
        List<OsUpdate> otherOsUpdatesOfTheKb = findOtherOsUpdatesOfTheKb(osUpdate);
        Instant skippedAt = Instant.now();
        // An update skipped already keeps when and by whom it was skipped first.
        List<OsUpdate> skippedOsUpdates = withOthers(osUpdate, otherOsUpdatesOfTheKb);
        for (OsUpdate skippedOsUpdate : skippedOsUpdates) {
            if (skippedOsUpdate.getSkippedAt() == null) {
                skippedOsUpdate.setSkippedAt(skippedAt);
                skippedOsUpdate.setSkippedBy(skippedBy);
            }
        }
        osUpdateRepository.saveAll(otherOsUpdatesOfTheKb);
        OsUpdateResponse osUpdateResponse = saveAndRespond(osUpdate);
        List<String> skippedIdentifiers = skippedOsUpdates.stream()
                .map(OsUpdate::getIdentifier)
                .toList();
        osUpdateDeliveryRefresher.withdrawSkipped(skippedIdentifiers);
        return osUpdateResponse;
    }

    @Audited(action = OS_UPDATE_UNSKIP, targetId = "#osUpdateId")
    public OsUpdateResponse unskipOsUpdate(String osUpdateId) {
        CallerCustomers.requireEveryCustomer();
        OsUpdate osUpdate = getOsUpdate(osUpdateId);
        List<OsUpdate> otherOsUpdatesOfTheKb = findOtherOsUpdatesOfTheKb(osUpdate);
        for (OsUpdate unskippedOsUpdate : withOthers(osUpdate, otherOsUpdatesOfTheKb)) {
            unskippedOsUpdate.setSkippedAt(null);
            unskippedOsUpdate.setSkippedBy(null);
        }
        osUpdateRepository.saveAll(otherOsUpdatesOfTheKb);
        return saveAndRespond(osUpdate);
    }

    // WARNING: Windows publishes one KB under several UpdateIDs (one per edition), each a row of its own: a skip left
    // on one of them would let the policy install the KB through the others.
    private List<OsUpdate> findOtherOsUpdatesOfTheKb(OsUpdate osUpdate) {
        if (isEmpty(osUpdate.getKbArticleIds())) {
            return List.of();
        }
        return osUpdateRepository.findByTenantIdAndPlatformAndKbArticleIdsIn(
                        osUpdate.getTenantId(), osUpdate.getPlatform(), osUpdate.getKbArticleIds()).stream()
                .filter(otherOsUpdate -> !otherOsUpdate.getId().equals(osUpdate.getId()))
                .toList();
    }

    private static List<OsUpdate> withOthers(OsUpdate osUpdate, List<OsUpdate> otherOsUpdates) {
        List<OsUpdate> osUpdates = new ArrayList<>(otherOsUpdates);
        osUpdates.add(osUpdate);
        return osUpdates;
    }

    private OsUpdateResponse saveAndRespond(OsUpdate osUpdate) {
        OsUpdate savedOsUpdate = osUpdateRepository.save(osUpdate);
        OsUpdateSort defaultOsUpdateSort = osUpdateRepository.getDefaultSort();
        return toResponse(savedOsUpdate, defaultOsUpdateSort);
    }

    public OsUpdate getOsUpdate(String osUpdateId) {
        Optional<OsUpdate> osUpdate = osUpdateRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), osUpdateId);
        return osUpdate.orElseThrow(() -> new OsUpdateNotFoundException("OS update not found: " + osUpdateId));
    }

    // The device rows of the updates (os_update_devices) per status: pending = NOT_INSTALLED, FAILED and
    // RESTART_PENDING, failed = FAILED, installed = INSTALLED. Only the devices of the scope are counted.
    public Map<String, OsUpdateDeviceCounts> countDevices(Collection<String> osUpdateIds,
                                                          OsUpdateDeviceScope osUpdateDeviceScope) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdate> osUpdates = osUpdateRepository.findByTenantIdAndIdIn(tenantId, osUpdateIds);
        if (osUpdates.isEmpty()) {
            return Map.of();
        }
        List<String> organizationIds = osUpdateDeviceScope.getOrganizationIds();
        Map<OsPlatform, List<OsUpdate>> osUpdatesByPlatform = osUpdates.stream()
                .collect(Collectors.groupingBy(OsUpdate::getPlatform));
        Map<String, OsUpdateDeviceCounts> deviceCountsByOsUpdateId = new HashMap<>();
        osUpdatesByPlatform.forEach((platform, platformOsUpdates) -> {
            Map<String, OsUpdateDeviceCounts> deviceCountsOfPlatform =
                    countDevicesOfPlatform(platform, platformOsUpdates, organizationIds);
            deviceCountsByOsUpdateId.putAll(deviceCountsOfPlatform);
        });
        return deviceCountsByOsUpdateId;
    }

    // The product names of the devices of each update, sorted: two updates of one KB are Microsoft's packages for
    // two editions. An update none of whose devices reported a product name is absent.
    public Map<String, List<String>> findOsProductNames(Collection<String> osUpdateIds,
                                                        OsUpdateDeviceScope osUpdateDeviceScope) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdate> osUpdates = osUpdateRepository.findByTenantIdAndIdIn(tenantId, osUpdateIds);
        List<String> organizationIds = osUpdateDeviceScope.getOrganizationIds();
        Map<OsPlatform, List<OsUpdate>> osUpdatesByPlatform = osUpdates.stream()
                .collect(Collectors.groupingBy(OsUpdate::getPlatform));
        Map<String, List<String>> osProductNamesByOsUpdateId = new HashMap<>();
        osUpdatesByPlatform.forEach((platform, platformOsUpdates) -> osProductNamesByOsUpdateId.putAll(
                findOsProductNamesOfPlatform(platform, platformOsUpdates, organizationIds, tenantId)));
        return osProductNamesByOsUpdateId;
    }

    // An identifier names one update within one platform. Organizations null or empty = every organization.
    // A status no device of an update has is absent.
    public List<OsUpdateOnDeviceStatusCount> countDevicesByStatus(OsPlatform platform, Collection<String> identifiers,
                                                                List<String> organizationIds) {
        String tenantId = tenantIdProvider.getTenantId();
        if (isEmpty(organizationIds)) {
            return osUpdateOnDeviceRepository.countDevicesByIdentifierAndStatus(platform, identifiers, tenantId);
        }
        return osUpdateOnDeviceRepository.countDevicesByIdentifierAndStatusInOrganizations(
                platform, identifiers, organizationIds, tenantId);
    }

    private OsUpdateFilter toScopedFilter(OsUpdateFilter osUpdateFilter, OsUpdateDeviceScope osUpdateDeviceScope) {
        Collection<String> osUpdateIdsOfScope = findOsUpdateIdsOfScope(osUpdateFilter, osUpdateDeviceScope);
        return osUpdateFilter.toBuilder()
                .osUpdateIds(osUpdateIdsOfScope)
                .build();
    }

    private OsUpdateSort toOsUpdateSort(SortInput sortInput) {
        if (sortInput == null || isBlank(sortInput.getField())) {
            return osUpdateRepository.getDefaultSort();
        }
        String field = sortInput.getField().trim();
        if (!osUpdateRepository.isSortableField(field)) {
            log.warn("Invalid sort field requested for OS updates: {}, using default", field);
            return osUpdateRepository.getDefaultSort();
        }
        boolean ascending = sortInput.getDirection() == SortDirection.ASC;
        return new OsUpdateSort(field, ascending);
    }

    // Null = every update. A person limited to some customers who names none gets the updates of their customers.
    private Collection<String> findOsUpdateIdsOfScope(OsUpdateFilter osUpdateFilter,
                                                      OsUpdateDeviceScope osUpdateDeviceScope) {
        List<String> organizationIds = CallerCustomers.narrow(osUpdateDeviceScope.getOrganizationIds());
        return isEmpty(organizationIds)
                ? osUpdateFilter.getOsUpdateIds()
                : findOsUpdateIdsOfOrganizations(organizationIds);
    }

    // An identifier names one update within one platform.
    private List<String> findOsUpdateIdsOfOrganizations(List<String> organizationIds) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdateIdentifiersOfPlatform> identifiersOfPlatforms =
                osUpdateOnDeviceRepository.findIdentifiersByPlatformInOrganizations(organizationIds, tenantId);
        List<String> osUpdateIds = new ArrayList<>();
        for (OsUpdateIdentifiersOfPlatform identifiersOfPlatform : identifiersOfPlatforms) {
            OsPlatform platform = identifiersOfPlatform.getPlatform();
            List<String> identifiers = identifiersOfPlatform.getIdentifiers();
            List<OsUpdate> osUpdatesOfPlatform =
                    osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(tenantId, platform, identifiers);
            osUpdatesOfPlatform.stream()
                    .map(OsUpdate::getId)
                    .forEach(osUpdateIds::add);
        }
        return osUpdateIds;
    }

    private Map<String, OsUpdateDeviceCounts> countDevicesOfPlatform(OsPlatform platform, List<OsUpdate> osUpdates,
                                                                     List<String> organizationIds) {
        List<String> identifiers = osUpdates.stream()
                .map(OsUpdate::getIdentifier)
                .toList();
        List<OsUpdateOnDeviceStatusCount> statusCounts = countDevicesByStatus(platform, identifiers, organizationIds);
        Map<String, List<OsUpdateOnDeviceStatusCount>> statusCountsByIdentifier = statusCounts.stream()
                .collect(Collectors.groupingBy(OsUpdateOnDeviceStatusCount::getIdentifier));
        Map<String, OsUpdateDeviceCounts> deviceCountsByOsUpdateId = new HashMap<>();
        for (OsUpdate osUpdate : osUpdates) {
            String identifier = osUpdate.getIdentifier();
            List<OsUpdateOnDeviceStatusCount> statusCountsOfUpdate =
                    statusCountsByIdentifier.getOrDefault(identifier, List.of());
            OsUpdateDeviceCounts deviceCounts = osUpdateResponseMapper.toOsUpdateDeviceCounts(statusCountsOfUpdate);
            String osUpdateId = osUpdate.getId();
            deviceCountsByOsUpdateId.put(osUpdateId, deviceCounts);
        }
        return deviceCountsByOsUpdateId;
    }

    private Map<String, List<String>> findOsProductNamesOfPlatform(OsPlatform platform, List<OsUpdate> osUpdates,
                                                                   List<String> organizationIds, String tenantId) {
        List<String> identifiers = osUpdates.stream()
                .map(OsUpdate::getIdentifier)
                .toList();
        List<OsUpdateProductNamesOfIdentifier> productNamesOfIdentifiers =
                osUpdateOnDeviceRepository.findProductNamesByIdentifier(platform, identifiers, organizationIds, tenantId);
        Map<String, List<String>> osProductNamesByIdentifier = productNamesOfIdentifiers.stream()
                .collect(Collectors.toMap(OsUpdateProductNamesOfIdentifier::getIdentifier,
                        productNamesOfIdentifier -> productNamesOfIdentifier.getOsProductNames().stream()
                                .sorted()
                                .toList()));
        Map<String, List<String>> osProductNamesByOsUpdateId = new HashMap<>();
        for (OsUpdate osUpdate : osUpdates) {
            List<String> osProductNames = osProductNamesByIdentifier.get(osUpdate.getIdentifier());
            if (osProductNames != null) {
                osProductNamesByOsUpdateId.put(osUpdate.getId(), osProductNames);
            }
        }
        return osProductNamesByOsUpdateId;
    }

    private OsUpdateResponse toResponse(OsUpdate osUpdate, OsUpdateSort osUpdateSort) {
        String rawCursor = osUpdateRepository.encodeCursor(osUpdate, osUpdateSort);
        return osUpdateResponseMapper.toResponse(osUpdate, CursorCodec.encode(rawCursor));
    }

    // An update no device row counts has no counts at all: zero everywhere.
    private static OsUpdateWithDeviceCountsResponse toWithDeviceCounts(
            OsUpdateResponse osUpdateResponse, Map<String, OsUpdateDeviceCounts> deviceCountsByOsUpdateId) {
        OsUpdateDeviceCounts deviceCounts =
                deviceCountsByOsUpdateId.getOrDefault(osUpdateResponse.getId(), OsUpdateDeviceCounts.NONE);
        return OsUpdateWithDeviceCountsResponse.builder()
                .osUpdate(osUpdateResponse)
                .deviceCounts(deviceCounts)
                .build();
    }
}
