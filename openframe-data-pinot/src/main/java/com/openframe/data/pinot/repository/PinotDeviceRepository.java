package com.openframe.data.pinot.repository;

import java.util.List;
import java.util.Map;

public interface PinotDeviceRepository {

    Map<String, Integer> getStatusFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
    List<String> directorySources,
    List<String> userLinks,
    List<String> mdmStatuses,
    List<String> diskEncryptionStates
    );

    Map<String, Integer> getConnectivityFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );

    // "true" and "false" with their counts under the other filters, zero counts included
    Map<String, Integer> getClientOutdatedFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );

    Map<String, Integer> getDeviceTypeFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );

    Map<String, Integer> getOsTypeFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );

    Map<String, Integer> getOrganizationFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );

    /**
     * Get tag key filter options from the tags MV column.
     */
    Map<String, Integer> getTagKeyFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );

    /**
     * SOURCES filter options from the directorySources MV column. A machine no directory knows adds no bucket.
     */
    Map<String, Integer> getDirectorySourceFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );

    /**
     * USER filter options from the directoryUserLink column. A machine no external directory integration wrote is NONE.
     */
    Map<String, Integer> getUserLinkFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );

    Map<String, Integer> getMdmStatusFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );

    Map<String, Integer> getDiskEncryptionStateFilterOptions(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );

    int getFilteredDeviceCount(
            String tenantId,
            List<String> statuses,
            List<String> connectivity,
            Boolean clientOutdated,
            List<String> deviceTypes,
            List<String> osTypes,
            List<String> organizationIds,
            List<String> tagKeys,
            List<String> tagKeyValues,
            List<String> directorySources,
            List<String> userLinks,
            List<String> mdmStatuses,
            List<String> diskEncryptionStates
    );
}
