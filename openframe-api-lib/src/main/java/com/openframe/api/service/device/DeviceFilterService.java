package com.openframe.api.service.device;

import com.openframe.security.access.CallerCustomers;
import com.openframe.security.access.SecurityContextExecutors;
import com.openframe.api.config.DeviceFilterExecutorConfig;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilterFacet;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.mapper.DeviceFilterOptionMapper;
import com.openframe.data.pinot.repository.PinotDeviceRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

import static com.openframe.api.dto.device.DeviceFilterFacet.CLIENT_OUTDATED;
import static com.openframe.api.dto.device.DeviceFilterFacet.CONNECTIVITY;
import static com.openframe.api.dto.device.DeviceFilterFacet.DEVICE_TYPES;
import static com.openframe.api.dto.device.DeviceFilterFacet.DIRECTORY_SOURCES;
import static com.openframe.api.dto.device.DeviceFilterFacet.DISK_ENCRYPTION_STATES;
import static com.openframe.api.dto.device.DeviceFilterFacet.FILTERED_COUNT;
import static com.openframe.api.dto.device.DeviceFilterFacet.MDM_STATUSES;
import static com.openframe.api.dto.device.DeviceFilterFacet.ORGANIZATION_IDS;
import static com.openframe.api.dto.device.DeviceFilterFacet.OS_TYPES;
import static com.openframe.api.dto.device.DeviceFilterFacet.STATUSES;
import static com.openframe.api.dto.device.DeviceFilterFacet.TAG_KEYS;
import static com.openframe.api.dto.device.DeviceFilterFacet.USER_LINKS;
import static java.util.Collections.emptyList;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.supplyAsync;

@Service
@Slf4j
public class DeviceFilterService {

    private static final Set<DeviceFilterFacet> DIRECTORY_FACETS = EnumSet.of(DIRECTORY_SOURCES, USER_LINKS);

    private final PinotDeviceRepository pinotDeviceRepository;
    private final DeviceFilterOptionMapper optionMapper;
    private final TenantIdProvider tenantIdProvider;
    private final Executor facetExecutor;
    private final boolean directoryFacetsEnabled;

    // The directory facets count values only an external directory integration writes. Without one (OSS) every
    // machine reads as no source and NONE, so the two Pinot queries are skipped and the facets stay empty. The
    // directory filters still apply either way.
    public DeviceFilterService(PinotDeviceRepository pinotDeviceRepository,
                              DeviceFilterOptionMapper optionMapper,
                              TenantIdProvider tenantIdProvider,
                              @Qualifier(DeviceFilterExecutorConfig.DEVICE_FILTER_FACET_EXECUTOR)
                              Executor facetExecutor,
                              @Value("${openframe.device.directory-facets.enabled:false}")
                              boolean directoryFacetsEnabled) {
        this.pinotDeviceRepository = pinotDeviceRepository;
        this.optionMapper = optionMapper;
        this.tenantIdProvider = tenantIdProvider;
        this.facetExecutor = SecurityContextExecutors.propagating(facetExecutor);
        this.directoryFacetsEnabled = directoryFacetsEnabled;
    }

    /**
     * Every facet ({@link DeviceFilterFacet#ALL}); the directory ones only while
     * {@code openframe.device.directory-facets.enabled} is true, otherwise they come back empty. A
     * caller whose response does not expose all of them should pass its own set instead, as the
     * external REST API does with {@link DeviceFilterFacet#REST}.
     */
    public CompletableFuture<DeviceFilters> getDeviceFilters(DeviceFilterCriteria filters) {
        return getDeviceFilters(filters, DeviceFilterFacet.ALL);
    }

    /**
     * Only the requested facets; each one skipped is one Pinot round trip not made.
     *
     * Unrequested facets come back as empty lists (the mappers map {@code null} to
     * {@code List.of()}), never {@code null}, so the non-null GraphQL list types hold even if a
     * field is somehow read without having been selected. {@code filteredCount} is the exception —
     * it is a scalar and stays {@code null} when unrequested, which is only observable if a caller
     * asks for it without listing it in {@code requestedFacets}.
     *
     * @param requestedFacets facets to compute; {@code null} means all, EMPTY means none.
     */
    public CompletableFuture<DeviceFilters> getDeviceFilters(DeviceFilterCriteria filters,
                                                             Set<DeviceFilterFacet> requestedFacets) {
        Set<DeviceFilterFacet> facets = queriedFacets(requestedFacets != null ? requestedFacets : DeviceFilterFacet.ALL);
        List<String> statuses = filters != null && filters.getStatuses() != null ?
                filters.getStatuses().stream().map(Enum::name).toList() : emptyList();
        List<String> connectivity = filters != null && filters.getConnectivity() != null ?
                filters.getConnectivity().stream().map(Enum::name).toList() : emptyList();
        Boolean clientOutdated = filters != null ? filters.getClientOutdated() : null;
        List<String> deviceTypes = filters != null && filters.getDeviceTypes() != null ?
                filters.getDeviceTypes().stream().map(Enum::name).toList() : emptyList();
        List<String> osTypes = filters != null && filters.getOsTypes() != null ?
                filters.getOsTypes().stream().map(Enum::name).toList() : emptyList();
        List<String> organizationIds = CallerCustomers.narrow(filters != null ? filters.getOrganizationIds() : emptyList());
        Optional<Set<String>> callersCustomers = CallerCustomers.restriction();
        List<String> tagKeys = filters != null ? filters.getTagKeys() : emptyList();
        List<String> tagKeyValues = buildTagKeyValuesFilter(filters);
        List<String> directorySources = filters != null && filters.getDirectorySources() != null ?
                filters.getDirectorySources().stream().map(Enum::name).toList() : emptyList();
        List<String> userLinks = filters != null && filters.getUserLinks() != null ?
                filters.getUserLinks().stream().map(Enum::name).toList() : emptyList();
        List<String> mdmStatuses = filters != null && filters.getMdmStatuses() != null ?
                filters.getMdmStatuses().stream().map(Enum::name).toList() : emptyList();
        List<String> diskEncryptionStates = filters != null && filters.getDiskEncryptionStates() != null ?
                filters.getDiskEncryptionStates().stream().map(Enum::name).toList() : emptyList();

        String tenantId = tenantIdProvider.getTenantId();

        CompletableFuture<Map<String, Integer>> statusesFuture = facetQuery(facets, STATUSES, () ->
                pinotDeviceRepository.getStatusFilterOptions(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Map<String, Integer>> connectivityFuture = facetQuery(facets, CONNECTIVITY, () ->
                pinotDeviceRepository.getConnectivityFilterOptions(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Map<String, Integer>> clientOutdatedFuture = facetQuery(facets, CLIENT_OUTDATED, () ->
                pinotDeviceRepository.getClientOutdatedFilterOptions(tenantId, statuses, connectivity, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Map<String, Integer>> deviceTypesFuture = facetQuery(facets, DEVICE_TYPES, () ->
                pinotDeviceRepository.getDeviceTypeFilterOptions(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Map<String, Integer>> osTypesFuture = facetQuery(facets, OS_TYPES, () ->
                pinotDeviceRepository.getOsTypeFilterOptions(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Map<String, Integer>> organizationsFuture = facetQuery(facets, ORGANIZATION_IDS, () ->
                pinotDeviceRepository.getOrganizationFilterOptions(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Map<String, Integer>> tagKeysFuture = facetQuery(facets, TAG_KEYS, () ->
                pinotDeviceRepository.getTagKeyFilterOptions(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Map<String, Integer>> directorySourcesFuture = facetQuery(facets, DIRECTORY_SOURCES, () ->
                pinotDeviceRepository.getDirectorySourceFilterOptions(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Map<String, Integer>> userLinksFuture = facetQuery(facets, USER_LINKS, () ->
                pinotDeviceRepository.getUserLinkFilterOptions(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Map<String, Integer>> mdmStatusesFuture = facetQuery(facets, MDM_STATUSES, () ->
                pinotDeviceRepository.getMdmStatusFilterOptions(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Map<String, Integer>> diskEncryptionStatesFuture = facetQuery(facets, DISK_ENCRYPTION_STATES, () ->
                pinotDeviceRepository.getDiskEncryptionStateFilterOptions(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));
        CompletableFuture<Integer> filteredCountFuture = facetQuery(facets, FILTERED_COUNT, () ->
                pinotDeviceRepository.getFilteredDeviceCount(tenantId, statuses, connectivity, clientOutdated, deviceTypes, osTypes, organizationIds, tagKeys, tagKeyValues, directorySources, userLinks, mdmStatuses, diskEncryptionStates));

        return CompletableFuture.allOf(
                        statusesFuture, connectivityFuture, clientOutdatedFuture, deviceTypesFuture, osTypesFuture, organizationsFuture, tagKeysFuture,
                        directorySourcesFuture, userLinksFuture, mdmStatusesFuture, diskEncryptionStatesFuture, filteredCountFuture)
                .thenApply(v -> DeviceFilters.builder()
                        .statuses(optionMapper.selfLabeled(statusesFuture.join()))
                        .connectivity(optionMapper.selfLabeled(connectivityFuture.join()))
                        .clientOutdated(optionMapper.selfLabeled(clientOutdatedFuture.join()))
                        .deviceTypes(optionMapper.selfLabeled(deviceTypesFuture.join()))
                        .osTypes(optionMapper.selfLabeled(osTypesFuture.join()))
                        .organizationIds(optionMapper.organizationLabeled(
                                onlyCallersCustomers(organizationsFuture.join(), callersCustomers)))
                        .tagKeys(optionMapper.tagLabeled(tagKeysFuture.join()))
                        .directorySources(optionMapper.selfLabeled(directorySourcesFuture.join()))
                        .userLinks(optionMapper.selfLabeled(userLinksFuture.join()))
                        .mdmStatuses(optionMapper.selfLabeled(mdmStatusesFuture.join()))
                        .diskEncryptionStates(optionMapper.selfLabeled(diskEncryptionStatesFuture.join()))
                        .filteredCount(filteredCountFuture.join())
                        .build()
                );
    }

    private Set<DeviceFilterFacet> queriedFacets(Set<DeviceFilterFacet> requested) {
        if (directoryFacetsEnabled || requested.isEmpty()) {
            return requested;
        }
        EnumSet<DeviceFilterFacet> queried = EnumSet.copyOf(requested);
        queried.removeAll(DIRECTORY_FACETS);
        return queried;
    }

    /**
     * Submits one facet query, or short-circuits to {@code null} when the caller didn't ask for it.
     *
     * The executor is explicit on purpose — see {@link DeviceFilterExecutorConfig} for why the
     * {@code supplyAsync} default is wrong for these blocking Pinot calls.
     */
    private <T> CompletableFuture<T> facetQuery(Set<DeviceFilterFacet> facets,
                                                DeviceFilterFacet facet,
                                                Supplier<T> query) {
        if (!facets.contains(facet)) {
            return completedFuture(null);
        }
        return supplyAsync(query, facetExecutor);
    }

    /**
     * Builds the tagKeyValues filter list for Pinot queries.
     * Combines tagKeys and tagValues from DeviceFilterCriteria into "key:value" format.
     * If only tagValues are provided (no tagKeys), passes them as-is for partial matching.
     */
    private List<String> buildTagKeyValuesFilter(DeviceFilterCriteria filters) {
        if (filters == null) {
            return emptyList();
        }

        List<String> tagKeys = filters.getTagKeys();
        List<String> tagValues = filters.getTagValues();

        boolean hasKeys = tagKeys != null && !tagKeys.isEmpty();
        boolean hasValues = tagValues != null && !tagValues.isEmpty();

        if (!hasKeys && !hasValues) {
            return emptyList();
        }

        if (hasKeys && hasValues) {
            // Build cross-product of key:value pairs for Pinot filtering
            List<String> keyValues = new ArrayList<>();
            for (String key : tagKeys) {
                for (String value : tagValues) {
                    keyValues.add(key + ":" + value);
                }
            }
            return keyValues;
        }

        // If only values without keys, search for any key with those values
        if (hasValues) {
            // Pass values as partial match patterns - the Pinot column stores "key:value"
            // Without knowing the key, we can't construct exact matches.
            // This case is handled at the MongoDB level in DeviceService.resolveTagFilterToMachineIds
            return emptyList();
        }

        // If only keys without values, the tagKeys filter in buildWhereClause handles this
        return emptyList();
    }


    /**
     * The customer facet leaves its own filter out so every option keeps its count, which also drops the narrowing
     * to the caller's customers: a person limited to some customers sees only theirs among the options. A facet the
     * request did not ask for has no options ({@code null}) and stays that way.
     */
    public static Map<String, Integer> onlyCallersCustomers(Map<String, Integer> options, Optional<Set<String>> callersCustomers) {
        if (options == null) {
            return null;
        }
        return callersCustomers
                .map(allowed -> options.entrySet().stream()
                        .filter(option -> allowed.contains(option.getKey()))
                        .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                                (first, second) -> first, java.util.LinkedHashMap::new)))
                .<Map<String, Integer>>map(kept -> kept)
                .orElse(options);
    }
}
