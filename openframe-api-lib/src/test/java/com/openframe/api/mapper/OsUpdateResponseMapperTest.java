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
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateRebootBehavior;
import com.openframe.data.document.rmm.osupdate.OsUpdateScanState;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReason;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReasonType;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateType;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceStatusCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOptionCount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class OsUpdateResponseMapperTest {

    private static final String OS_UPDATE_ID = "6aff19c07ce86a3f0386ff82";
    private static final String IDENTIFIER = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final OsUpdateFilterOption ORGANIZATION_OPTION =
            OsUpdateFilterOption.builder().value("org-1").label("Acme").count(4).build();
    private static final String MACHINE_ID = "machine-1";
    private static final String CURSOR = "cursor-1";
    private static final Instant FIRST_SEEN_AT = Instant.parse("2026-11-20T09:14:03.120Z");
    private static final Instant PUBLISHED_AT = Instant.parse("2026-11-11T18:00:00Z");
    private static final Instant SKIPPED_AT = Instant.parse("2026-11-22T10:30:00Z");
    private static final String INSTALL_REQUEST_ID = "request-1";

    private OsUpdateResponseMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new OsUpdateResponseMapper();
    }

    @ParameterizedTest
    @CsvSource(value = {
            "5051987, https://support.microsoft.com/help/5051987",
            "KB5051987, https://support.microsoft.com/help/5051987",
            "kb5051987, https://support.microsoft.com/help/5051987",
            "' 5051987 ', https://support.microsoft.com/help/5051987",
            "not-a-kb, NULL",
            "'', NULL"}, nullValues = "NULL")
    void toResponse_firstKbArticleId_linksToItsMicrosoftArticle_noLinkWhenItIsNotAKbNumber(
            String firstKbArticleId, String expectedReleaseNotesUrl) {
        // setup
        OsUpdate osUpdate = OsUpdate.builder()
                .kbArticleIds(List.of(firstKbArticleId, "5051988"))
                .build();

        // execution
        OsUpdateResponse response = mapper.toResponse(osUpdate, CURSOR);

        // verifications
        assertThat(response.getReleaseNotesUrl()).isEqualTo(expectedReleaseNotesUrl);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void toResponse_updateWithoutAKbArticle_noReleaseNotesLink(List<String> kbArticleIds) {
        // setup
        OsUpdate osUpdate = OsUpdate.builder()
                .kbArticleIds(kbArticleIds)
                .build();

        // execution
        OsUpdateResponse response = mapper.toResponse(osUpdate, CURSOR);

        // verifications
        assertThat(response.getReleaseNotesUrl()).isNull();
        assertThat(response.getKbArticleIds()).isEmpty();
    }

    @Test
    void toResponse_windowsUpdate_everyValueOfTheUpdateWithItsIdAndCursor() {
        // setup
        OsUpdate osUpdate = OsUpdate.builder()
                .id(OS_UPDATE_ID)
                .tenantId("tenant-1")
                .platform(OsPlatform.WINDOWS)
                .identifier(IDENTIFIER)
                .displayName("2026-11 Cumulative Update (KB5051987)")
                .displayVersion("24H2")
                .kbArticleIds(List.of("5051987"))
                .severity(OsUpdateSeverity.CRITICAL)
                .categories(List.of("Security Updates"))
                .categoryIds(List.of("0fa1201d-4330-4fa8-8ae9-b877473b6441"))
                .updateType(OsUpdateType.SOFTWARE)
                .classification(OsUpdateClassification.SECURITY)
                .cveIds(List.of("CVE-2026-21309"))
                .publishedAt(PUBLISHED_AT)
                .sizeBytes(764317696L)
                .rebootBehavior(OsUpdateRebootBehavior.ALWAYS)
                .browseOnly(false)
                .exploited(true)
                .cvssScore(8.8)
                .enrichedAt(FIRST_SEEN_AT)
                .firstSeenAt(FIRST_SEEN_AT)
                .skippedAt(SKIPPED_AT)
                .skippedBy("user-1")
                .build();
        OsUpdateResponse expected = OsUpdateResponse.builder()
                .id(OS_UPDATE_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier(IDENTIFIER)
                .displayName("2026-11 Cumulative Update (KB5051987)")
                .displayVersion("24H2")
                .kbArticleIds(List.of("5051987"))
                .releaseNotesUrl("https://support.microsoft.com/help/5051987")
                .severity(OsUpdateSeverity.CRITICAL)
                .categories(List.of("Security Updates"))
                .categoryIds(List.of("0fa1201d-4330-4fa8-8ae9-b877473b6441"))
                .updateType(OsUpdateType.SOFTWARE)
                .classification(OsUpdateClassification.SECURITY)
                .cveIds(List.of("CVE-2026-21309"))
                .publishedAt(PUBLISHED_AT)
                .sizeBytes(764317696L)
                .rebootBehavior(OsUpdateRebootBehavior.ALWAYS)
                .browseOnly(false)
                .exploited(true)
                .cvssScore(8.8)
                .enrichedAt(FIRST_SEEN_AT)
                .firstSeenAt(FIRST_SEEN_AT)
                .skippedAt(SKIPPED_AT)
                .skippedBy("user-1")
                .cursor(CURSOR)
                .build();

        // execution
        OsUpdateResponse response = mapper.toResponse(osUpdate, CURSOR);

        // verifications
        assertThat(response).isEqualTo(expected);
    }

    @Test
    void toResponse_updateStoredWithoutItsLists_listsEmptyNotNull() {
        // setup
        OsUpdate osUpdate = OsUpdate.builder()
                .id(OS_UPDATE_ID)
                .platform(OsPlatform.MACOS)
                .identifier("Safari-18.2")
                .firstSeenAt(FIRST_SEEN_AT)
                .build();

        // execution
        OsUpdateResponse response = mapper.toResponse(osUpdate, CURSOR);

        // verifications
        assertThat(response)
                .extracting(OsUpdateResponse::getKbArticleIds, OsUpdateResponse::getCategories,
                        OsUpdateResponse::getCategoryIds, OsUpdateResponse::getCveIds)
                .containsExactly(List.of(), List.of(), List.of(), List.of());
        assertThat(response)
                .extracting(OsUpdateResponse::getClassification, OsUpdateResponse::getUpdateType)
                .containsOnlyNulls();
    }

    @Test
    void toDeviceResponse_deviceWhoseInstallFailed_everyValueOfTheRowWithTheScanOfTheDeviceAndTheCursor() {
        // setup
        OsUpdateOnDevice osUpdateOnDevice = OsUpdateOnDevice.builder()
                .id("row-1")
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .status(OsUpdateOnDeviceStatus.FAILED)
                .pendingSince(FIRST_SEEN_AT)
                .installedAt(null)
                .lastInstallFailedAt(PUBLISHED_AT)
                .lastInstallErrorCode("0x80070002")
                .build();
        Instant lastScanAt = Instant.parse("2026-11-21T08:44:00Z");
        DeviceOsState deviceOsState = DeviceOsState.builder()
                .machineId(MACHINE_ID)
                .lastScanAt(lastScanAt)
                .scanState(OsUpdateScanState.STALE)
                .build();
        OsUpdateOnDeviceResponse expected = OsUpdateOnDeviceResponse.builder()
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .status(OsUpdateOnDeviceStatus.FAILED)
                .pendingSince(FIRST_SEEN_AT)
                .lastInstallFailedAt(PUBLISHED_AT)
                .lastInstallErrorCode("0x80070002")
                .lastScanAt(lastScanAt)
                .scanState(OsUpdateScanState.STALE)
                .cursor(CURSOR)
                .build();

        // execution
        OsUpdateOnDeviceResponse response = mapper.toDeviceResponse(osUpdateOnDevice, deviceOsState, CURSOR);

        // verifications
        assertThat(response).isEqualTo(expected);
    }

    @Test
    void toDeviceResponse_deviceWithoutOsReport_noScan() {
        // setup
        OsUpdateOnDevice osUpdateOnDevice = OsUpdateOnDevice.builder()
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .status(OsUpdateOnDeviceStatus.NOT_INSTALLED)
                .build();

        // execution
        OsUpdateOnDeviceResponse response = mapper.toDeviceResponse(osUpdateOnDevice, null, CURSOR);

        // verifications
        assertThat(response)
                .extracting(OsUpdateOnDeviceResponse::getLastScanAt, OsUpdateOnDeviceResponse::getScanState)
                .containsOnlyNulls();
    }

    @Test
    void toDeviceUpdateResponse_updateOfTheTenant_everyValueOfTheRowWithTheUpdateAndItsNameAsTheTitle() {
        // setup
        OsUpdateOnDevice osUpdateOnDevice = OsUpdateOnDevice.builder()
                .id("row-1")
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .status(OsUpdateOnDeviceStatus.FAILED)
                .pendingSince(FIRST_SEEN_AT)
                .installedAt(null)
                .lastInstallFailedAt(PUBLISHED_AT)
                .lastInstallErrorCode("0x80070002")
                .failedInstallCount(2)
                .build();
        OsUpdateResponse osUpdateResponse = OsUpdateResponse.builder()
                .id(OS_UPDATE_ID)
                .identifier(IDENTIFIER)
                .displayName("Name of the update")
                .build();
        DeviceOsUpdateResponse expected = DeviceOsUpdateResponse.builder()
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .osUpdate(osUpdateResponse)
                .title("Name of the update")
                .kbArticleIds(List.of())
                .status(OsUpdateOnDeviceStatus.FAILED)
                .pendingSince(FIRST_SEEN_AT)
                .lastInstallFailedAt(PUBLISHED_AT)
                .lastInstallErrorCode("0x80070002")
                .failedInstallCount(2)
                .build();

        // execution
        DeviceOsUpdateResponse response =
                mapper.toDeviceUpdateResponse(osUpdateOnDevice, osUpdateResponse, "Title of the history", null);

        // verifications
        assertThat(response).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "2026-12 Cumulative Update for Windows 11 (KB5072033),5072033",
            "Security Update kb890830 - v5.120,890830",
            "Intel - Display - 31.0.101,null",
            "null,null"})
    void toDeviceUpdateResponse_updateOnlyInTheHistory_kbReadFromItsTitle(String title, String kbArticleId) {
        // setup
        OsUpdateOnDevice osUpdateOnDevice = OsUpdateOnDevice.builder()
                .identifier(IDENTIFIER)
                .status(OsUpdateOnDeviceStatus.INSTALLED)
                .build();
        List<String> expected = kbArticleId == null ? List.of() : List.of(kbArticleId);

        // execution
        DeviceOsUpdateResponse response = mapper.toDeviceUpdateResponse(osUpdateOnDevice, null, title, null);

        // verifications
        assertThat(response.getKbArticleIds()).isEqualTo(expected);
    }

    @Test
    void toDeviceUpdateResponse_updateOfTheTenantWithoutAName_theUpdateAndTheTitleOfTheHistory() {
        // setup
        OsUpdateOnDevice osUpdateOnDevice = OsUpdateOnDevice.builder()
                .id("row-1")
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .status(OsUpdateOnDeviceStatus.INSTALLED)
                .installedAt(PUBLISHED_AT)
                .build();
        OsUpdateResponse namelessOsUpdateResponse = OsUpdateResponse.builder()
                .id(OS_UPDATE_ID)
                .identifier(IDENTIFIER)
                .displayName(" ")
                .build();

        // execution
        DeviceOsUpdateResponse response =
                mapper.toDeviceUpdateResponse(osUpdateOnDevice, namelessOsUpdateResponse, "Title of the history", null);

        // verifications
        assertThat(response.getOsUpdate()).isSameAs(namelessOsUpdateResponse);
        assertThat(response.getTitle()).isEqualTo("Title of the history");
    }

    @Test
    void toDeviceUpdateResponse_updateTheTenantDoesNotHave_noUpdateAndTheTitleOfTheHistory() {
        // setup
        OsUpdateOnDevice osUpdateOnDevice = OsUpdateOnDevice.builder()
                .id("row-1")
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .status(OsUpdateOnDeviceStatus.INSTALLED)
                .installedAt(PUBLISHED_AT)
                .build();
        DeviceOsUpdateResponse expected = DeviceOsUpdateResponse.builder()
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .osUpdate(null)
                .title("Title of the history")
                .kbArticleIds(List.of())
                .status(OsUpdateOnDeviceStatus.INSTALLED)
                .installedAt(PUBLISHED_AT)
                .build();

        // execution
        DeviceOsUpdateResponse response =
                mapper.toDeviceUpdateResponse(osUpdateOnDevice, null, "Title of the history", null);

        // verifications
        assertThat(response).isEqualTo(expected);
    }

    @Test
    void toInstallRequestResponse_requestIdDeviceCountAndCreationTime_responseOfThem() {
        // setup
        OsUpdateInstallRequestResponse expected = OsUpdateInstallRequestResponse.builder()
                .id(INSTALL_REQUEST_ID)
                .deviceCount(4)
                .createdAt(FIRST_SEEN_AT)
                .build();

        // execution
        OsUpdateInstallRequestResponse response =
                mapper.toInstallRequestResponse(INSTALL_REQUEST_ID, 4, FIRST_SEEN_AT);

        // verifications
        assertThat(response).isEqualTo(expected);
    }

    @Test
    void toInstallPreviewUpdateResponse_updateOfTheTenant_identifierWithTheUpdateAndItsDeviceCount() {
        // setup
        OsUpdateResponse osUpdateResponse = OsUpdateResponse.builder()
                .id(OS_UPDATE_ID)
                .identifier(IDENTIFIER)
                .build();
        OsUpdateInstallPreviewUpdateResponse expected = OsUpdateInstallPreviewUpdateResponse.builder()
                .identifier(IDENTIFIER)
                .osUpdate(osUpdateResponse)
                .deviceCount(3)
                .build();

        // execution
        OsUpdateInstallPreviewUpdateResponse response =
                mapper.toInstallPreviewUpdateResponse(IDENTIFIER, osUpdateResponse, 3);

        // verifications
        assertThat(response).isEqualTo(expected);
    }

    @Test
    void toInstallPreviewResponse_someDevicesOnline_theUpdatesWithTheDevicesNotOnlineCountedAsOffline() {
        // setup
        OsUpdateInstallPreviewUpdateResponse previewOfTheUpdate = OsUpdateInstallPreviewUpdateResponse.builder()
                .identifier(IDENTIFIER)
                .deviceCount(5)
                .build();
        List<OsUpdateInstallPreviewUpdateResponse> updates = List.of(previewOfTheUpdate);
        OsUpdateInstallPreviewResponse expected = OsUpdateInstallPreviewResponse.builder()
                .updates(updates)
                .deviceCount(5)
                .onlineDeviceCount(3)
                .offlineDeviceCount(2)
                .build();

        // execution
        OsUpdateInstallPreviewResponse response = mapper.toInstallPreviewResponse(updates, 5, 3);

        // verifications
        assertThat(response).isEqualTo(expected);
    }

    @Test
    void toOsUpdateDeviceFilters_everyStatusRequested_everyStatusIsAnOptionAndTheFilteredCountIsTheirSum() {
        // setup
        List<OsUpdateOnDeviceStatusCount> statusCounts = List.of(
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, 19L),
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.FAILED, 2L));

        // execution
        OsUpdateDeviceFilters filters =
                mapper.toOsUpdateDeviceFilters(
                        statusCounts, OsUpdateDeviceFilter.NONE, 3L, List.of(ORGANIZATION_OPTION));

        // verifications
        assertThat(filters.getOrganizationIds()).containsExactly(ORGANIZATION_OPTION);
        assertThat(filters.getStatuses())
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getCount)
                .containsExactly(
                        tuple("NOT_INSTALLED", 0), tuple("INSTALLING", 0), tuple("FAILED", 2),
                        tuple("RESTART_PENDING", 0), tuple("INSTALLED", 19));
        assertThat(filters.getFilteredCount()).isEqualTo(21);
        assertThat(filters.getNotManageableDeviceCount()).isEqualTo(3);
    }

    @Test
    void toOsUpdateDeviceFilters_someStatusesRequested_filteredCountOfThoseStatusesOnly() {
        // setup
        List<OsUpdateOnDeviceStatusCount> statusCounts = List.of(
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, 19L),
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.FAILED, 2L),
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED, 7L));
        List<OsUpdateOnDeviceStatus> requestedStatuses =
                List.of(OsUpdateOnDeviceStatus.FAILED, OsUpdateOnDeviceStatus.RESTART_PENDING, OsUpdateOnDeviceStatus.FAILED);
        OsUpdateDeviceFilter failedOrRestartPending = OsUpdateDeviceFilter.builder()
                .statuses(requestedStatuses)
                .build();

        // execution
        OsUpdateDeviceFilters filters =
                mapper.toOsUpdateDeviceFilters(statusCounts, failedOrRestartPending, 0L, List.of());

        // verifications
        assertThat(filters.getFilteredCount()).isEqualTo(2);
        assertThat(filters.getStatuses()).extracting(OsUpdateFilterOption::getCount).containsExactly(7, 0, 2, 0, 19);
    }

    @Test
    void toDeviceOsUpdateFilters_someStatusesRequested_everyStatusIsAnOptionAndTheFilteredCountOfThoseOnly() {
        // setup
        Map<OsUpdateOnDeviceStatus, Long> updateCountByStatus = Map.of(
                OsUpdateOnDeviceStatus.INSTALLED, 12L,
                OsUpdateOnDeviceStatus.FAILED, 2L,
                OsUpdateOnDeviceStatus.NOT_INSTALLED, 5L);
        List<OsUpdateOnDeviceStatus> requestedStatuses =
                List.of(OsUpdateOnDeviceStatus.FAILED, OsUpdateOnDeviceStatus.NOT_INSTALLED);

        // execution
        DeviceOsUpdateFilters filters = mapper.toDeviceOsUpdateFilters(updateCountByStatus, requestedStatuses);

        // verifications
        assertThat(filters.getStatuses())
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getCount)
                .containsExactly(
                        tuple("NOT_INSTALLED", 5), tuple("INSTALLING", 0), tuple("FAILED", 2),
                        tuple("RESTART_PENDING", 0), tuple("INSTALLED", 12));
        assertThat(filters.getFilteredCount()).isEqualTo(7);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void toDeviceOsUpdateFilters_noStatusRequested_filteredCountOfEveryStatus(
            List<OsUpdateOnDeviceStatus> requestedStatuses) {
        // setup
        Map<OsUpdateOnDeviceStatus, Long> updateCountByStatus = Map.of(
                OsUpdateOnDeviceStatus.INSTALLED, 12L,
                OsUpdateOnDeviceStatus.FAILED, 2L);

        // execution
        DeviceOsUpdateFilters filters = mapper.toDeviceOsUpdateFilters(updateCountByStatus, requestedStatuses);

        // verifications
        assertThat(filters.getFilteredCount()).isEqualTo(14);
    }

    @Test
    void toOsUpdatePolicyFilters_policiesOfOneProductType_everyProductTypeIsAnOption() {
        // setup
        Map<OsProductType, Long> policyCountByOsProductType = Map.of(OsProductType.SERVER, 2L);

        // execution
        OsUpdatePolicyFilters filters =
                mapper.toOsUpdatePolicyFilters(policyCountByOsProductType, 4L, List.of(ORGANIZATION_OPTION), 3L);

        // verifications
        assertThat(filters.getOsProductTypes())
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getCount)
                .containsExactly(tuple("WORKSTATION", 0), tuple("SERVER", 2));
        assertThat(filters.getWithoutOsProductTypeCount()).isEqualTo(4);
        assertThat(filters.getOrganizationIds()).containsExactly(ORGANIZATION_OPTION);
        assertThat(filters.getFilteredCount()).isEqualTo(3);
    }

    @Test
    void toOrganizationOptions_namedAndGoneOrganizations_labelledWithTheNameOrElseTheIdByLabelIgnoringCase() {
        // setup
        Map<String, Long> countByOrganizationId = Map.of("org-1", 4L, "org-2", 1L, "org-gone", 2L);
        List<Organization> organizations = List.of(
                Organization.builder().organizationId("org-1").name("zeta Corp").build(),
                Organization.builder().organizationId("org-2").name("Acme").build());

        // execution
        List<OsUpdateFilterOption> options = mapper.toOrganizationOptions(countByOrganizationId, organizations);

        // verifications
        assertThat(options)
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getLabel,
                        OsUpdateFilterOption::getCount)
                .containsExactly(
                        tuple("org-2", "Acme", 1),
                        tuple("org-gone", "org-gone", 2),
                        tuple("org-1", "zeta Corp", 4));
    }

    @Test
    void toOsUpdateDeviceCounts_devicesInEveryStatus_pendingIsEveryStatusButInstalledAndFailedIsCountedInItToo() {
        // setup
        List<OsUpdateOnDeviceStatusCount> statusCounts = List.of(
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED, 7L),
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLING, 3L),
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.FAILED, 2L),
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.RESTART_PENDING, 4L),
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, 19L));
        OsUpdateDeviceCounts expected = OsUpdateDeviceCounts.builder()
                .pendingDeviceCount(16)
                .installedDeviceCount(19)
                .failedDeviceCount(2)
                .build();

        // execution
        OsUpdateDeviceCounts deviceCounts = mapper.toOsUpdateDeviceCounts(statusCounts);

        // verifications
        assertThat(deviceCounts).isEqualTo(expected);
    }

    @Test
    void toOsUpdateDeviceCounts_noDeviceInAnyStatus_zeroes() {
        // setup
        List<OsUpdateOnDeviceStatusCount> statusCounts = List.of();

        // execution
        OsUpdateDeviceCounts deviceCounts = mapper.toOsUpdateDeviceCounts(statusCounts);

        // verifications
        assertThat(deviceCounts).isEqualTo(OsUpdateDeviceCounts.NONE);
    }

    @Test
    void toOsUpdateFilters_countsOfSomeValues_everyValueIsAnOptionInEnumOrderWithZeroForTheRest() {
        // setup
        List<OsUpdateOptionCount> classificationCounts = List.of(
                new OsUpdateOptionCount("DRIVER", 1), new OsUpdateOptionCount("SECURITY", 3),
                new OsUpdateOptionCount(null, 4));
        List<OsUpdateOptionCount> severityCounts = List.of(
                new OsUpdateOptionCount(null, 3), new OsUpdateOptionCount("CRITICAL", 5));

        // execution
        OsUpdateFilters osUpdateFilters = mapper.toOsUpdateFilters(classificationCounts, severityCounts, 6L);

        // verifications
        assertThat(osUpdateFilters.getClassifications()).containsExactly(
                option("SECURITY", 3), option("QUALITY", 0), option("PREVIEW", 0), option("OS_VERSION", 0),
                option("DRIVER", 1), option("OTHER", 0));
        assertThat(osUpdateFilters.getSeverities()).containsExactly(
                option("CRITICAL", 5), option("IMPORTANT", 0), option("MODERATE", 0), option("LOW", 0),
                option("NONE", 3));
        assertThat(osUpdateFilters.getFilteredCount()).isEqualTo(6);
    }

    @Test
    void toOsUpdateFilters_noCounts_everyOptionWithZero() {
        // setup

        // execution
        OsUpdateFilters osUpdateFilters = mapper.toOsUpdateFilters(List.of(), List.of(), 0L);

        // verifications
        assertThat(osUpdateFilters.getClassifications()).hasSize(6).allSatisfy(
                filterOption -> assertThat(filterOption.getCount()).isZero());
        assertThat(osUpdateFilters.getSeverities()).hasSize(5).allSatisfy(
                filterOption -> assertThat(filterOption.getCount()).isZero());
        assertThat(osUpdateFilters.getFilteredCount()).isZero();
    }

    @Test
    void toOsUpdateFilters_severityOptions_eachIsAValueTheSeverityFilterTakesBack() {
        // setup

        // execution
        OsUpdateFilters osUpdateFilters = mapper.toOsUpdateFilters(List.of(), List.of(), 0L);

        // verifications
        assertThat(osUpdateFilters.getSeverities())
                .extracting(OsUpdateFilterOption::getValue)
                .containsExactlyElementsOf(
                        Arrays.stream(OsUpdateSeverityFilter.values()).map(OsUpdateSeverityFilter::name).toList());
    }

    private static OsUpdateFilterOption option(String value, int count) {
        return OsUpdateFilterOption.builder().value(value).label(value).count(count).build();
    }

    @Test
    void toStabilityResponse_ratedInstall_everyShownValueAndItsReasons() {
        // setup
        Instant installedAt = Instant.parse("2026-12-01T03:00:00Z");
        OsUpdateStability stability = OsUpdateStability.builder()
                .tenantId("tenant-1")
                .machineId(MACHINE_ID)
                .installedAt(installedAt)
                .identifier("cu-1:200")
                .title("2026-12 Cumulative Update (KB5070001)")
                .installedTogether(List.of("net-1:100"))
                .bootedAt(installedAt.plusSeconds(600))
                .status(OsUpdateStabilityStatus.PRELIMINARY)
                .score(4.0)
                .onlineHours(2)
                .closesAt(installedAt.plusSeconds(1_209_600))
                .windowsIndexBefore(8.1)
                .windowsIndexAfter(6.2)
                .reasons(List.of(OsUpdateStabilityReason.builder()
                        .type(OsUpdateStabilityReasonType.APP_CRASHES)
                        .afterInstall(9).expected(0.0).penalty(2.0).programs(List.of("explorer.exe")).build()))
                .build();
        OsUpdateStabilityResponse expected = OsUpdateStabilityResponse.builder()
                .installedAt(installedAt)
                .installedTogether(List.of("net-1:100"))
                .bootedAt(installedAt.plusSeconds(600))
                .status(OsUpdateStabilityStatus.PRELIMINARY)
                .score(4.0)
                .onlineHours(2)
                .closesAt(installedAt.plusSeconds(1_209_600))
                .windowsIndexBefore(8.1)
                .windowsIndexAfter(6.2)
                .reasons(List.of(OsUpdateStabilityResponse.Reason.builder()
                        .type(OsUpdateStabilityReasonType.APP_CRASHES)
                        .afterInstall(9).expected(0.0).penalty(2.0).programs(List.of("explorer.exe")).build()))
                .build();

        // execution
        OsUpdateStabilityResponse response = mapper.toStabilityResponse(stability);

        // verifications
        assertThat(response).isEqualTo(expected);
    }
}
