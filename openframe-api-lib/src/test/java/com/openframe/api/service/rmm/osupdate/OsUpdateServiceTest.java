package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceScope;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.exception.OsUpdateNotFoundException;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.rmm.osupdate.OsUpdateWithDeviceCountsResponse;

import static com.openframe.api.service.ScopedTestCallers.signInScopedTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

@ExtendWith(MockitoExtension.class)
class OsUpdateServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String WINDOWS_ID = "id-windows";
    private static final String OTHER_WINDOWS_ID = "id-windows-2";
    private static final String MAC_ID = "id-mac";
    private static final String WINDOWS_IDENTIFIER = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final String OTHER_WINDOWS_IDENTIFIER = "0d1e2f3a-5555-4666-8777-112233445566:1";
    private static final String MAC_IDENTIFIER = "Safari-18.2";
    private static final String USER_ID = "user-1";
    private static final Instant SKIPPED_EARLIER = Instant.parse("2026-11-22T10:30:00Z");
    private static final List<String> ORGANIZATIONS = List.of("org-1");
    private static final OsUpdateDeviceScope ORGANIZATION_DEVICES = new OsUpdateDeviceScope(ORGANIZATIONS);
    private static final List<String> EVERY_DEVICE_ORGANIZATIONS = OsUpdateDeviceScope.EVERY_DEVICE.getOrganizationIds();
    private static final OsUpdateFilter FILTER = OsUpdateFilter.builder().platform(OsPlatform.WINDOWS).build();
    private static final SortInput NO_SORT = null;
    private static final OsUpdateSort NEWEST_SEEN_FIRST = new OsUpdateSort("firstSeenAt", false);

    @Mock private OsUpdateRepository osUpdateRepository;
    @Mock private OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    @Spy private CursorPageAssembler cursorPageAssembler = new CursorPageAssembler();
    @Mock private OsUpdateResponseMapper osUpdateResponseMapper;
    @Mock private TenantIdProvider tenantIdProvider;

    @Mock private OsUpdateDeliveryRefresher osUpdateDeliveryRefresher;
    @InjectMocks private OsUpdateService osUpdateService;

    private OsUpdate windowsUpdate;
    private OsUpdate otherWindowsUpdate;
    private OsUpdate macUpdate;
    private OsUpdateResponse windowsResponse;
    private OsUpdateResponse otherWindowsResponse;

    @BeforeEach
    void setUp() {
        windowsUpdate = osUpdate(WINDOWS_ID, OsPlatform.WINDOWS, WINDOWS_IDENTIFIER);
        otherWindowsUpdate = osUpdate(OTHER_WINDOWS_ID, OsPlatform.WINDOWS, OTHER_WINDOWS_IDENTIFIER);
        macUpdate = osUpdate(MAC_ID, OsPlatform.MACOS, MAC_IDENTIFIER);
        windowsResponse = OsUpdateResponse.builder().id(WINDOWS_ID).cursor(CursorCodec.encode("raw-1")).build();
        otherWindowsResponse = OsUpdateResponse.builder().id(OTHER_WINDOWS_ID).cursor(CursorCodec.encode("raw-2")).build();
    }

    @Test
    void listOsUpdates_moreUpdatesThanThePage_pageOfTheLimitWithANextPageAndItsCursors() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.getDefaultSort()).thenReturn(NEWEST_SEEN_FIRST);
        when(osUpdateRepository.findPage(TENANT_ID, FILTER, NEWEST_SEEN_FIRST, null, 3))
                .thenReturn(List.of(windowsUpdate, otherWindowsUpdate, macUpdate));
        stubOsUpdateResponses();
        PageInfo expectedPageInfo = PageInfo.builder()
                .hasNextPage(true)
                .hasPreviousPage(false)
                .startCursor(CursorCodec.encode("raw-1"))
                .endCursor(CursorCodec.encode("raw-2"))
                .build();

        // execution
        GenericQueryResult<OsUpdateResponse> osUpdates =
                osUpdateService.listOsUpdates(FILTER, OsUpdateDeviceScope.EVERY_DEVICE, NO_SORT, pagination);

        // verifications
        assertThat(osUpdates.getItems()).containsExactly(windowsResponse, otherWindowsResponse);
        assertThat(osUpdates.getPageInfo()).isEqualTo(expectedPageInfo);
        verifyNoInteractions(osUpdateOnDeviceRepository);
    }

    @ParameterizedTest
    @CsvSource({
            ",    21",
            "0,   2",
            "1,   2",
            "100, 101",
            "500, 101"
    })
    void listOsUpdates_pageSize_twentyByDefaultAndKeptBetweenOneAndAHundred(Integer first, int expectedFetch) {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(first).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.getDefaultSort()).thenReturn(NEWEST_SEEN_FIRST);
        when(osUpdateRepository.findPage(TENANT_ID, FILTER, NEWEST_SEEN_FIRST, null, expectedFetch)).thenReturn(List.of());

        // execution
        osUpdateService.listOsUpdates(FILTER, OsUpdateDeviceScope.EVERY_DEVICE, NO_SORT, pagination);

        // verifications
        verify(osUpdateRepository).findPage(TENANT_ID, FILTER, NEWEST_SEEN_FIRST, null, expectedFetch);
    }

    @Test
    void listOsUpdates_organizations_onlyTheUpdatesOfTheirDeviceRows() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).build();
        List<String> windowsIdentifiers = List.of(WINDOWS_IDENTIFIER);
        List<String> macIdentifiers = List.of(MAC_IDENTIFIER);
        List<OsUpdateIdentifiersOfPlatform> identifiersOfPlatforms = List.of(
                new OsUpdateIdentifiersOfPlatform(OsPlatform.WINDOWS, windowsIdentifiers),
                new OsUpdateIdentifiersOfPlatform(OsPlatform.MACOS, macIdentifiers));
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.getDefaultSort()).thenReturn(NEWEST_SEEN_FIRST);
        when(osUpdateOnDeviceRepository.findIdentifiersByPlatformInOrganizations(ORGANIZATIONS, TENANT_ID))
                .thenReturn(identifiersOfPlatforms);
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(
                TENANT_ID, OsPlatform.WINDOWS, windowsIdentifiers)).thenReturn(List.of(windowsUpdate));
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(TENANT_ID, OsPlatform.MACOS, macIdentifiers))
                .thenReturn(List.of(macUpdate));
        OsUpdateFilter expectedFilter = FILTER.toBuilder().osUpdateIds(List.of(WINDOWS_ID, MAC_ID)).build();
        when(osUpdateRepository.findPage(TENANT_ID, expectedFilter, NEWEST_SEEN_FIRST, null, 3)).thenReturn(List.of());

        // execution
        GenericQueryResult<OsUpdateResponse> osUpdates =
                osUpdateService.listOsUpdates(FILTER, ORGANIZATION_DEVICES, NO_SORT, pagination);

        // verifications
        assertThat(osUpdates.getItems()).isEmpty();
        verify(osUpdateRepository).findPage(TENANT_ID, expectedFilter, NEWEST_SEEN_FIRST, null, 3);
    }

    @Test
    void listOsUpdates_organizationsWithoutDeviceRows_filterOfNoUpdate() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.getDefaultSort()).thenReturn(NEWEST_SEEN_FIRST);
        when(osUpdateOnDeviceRepository.findIdentifiersByPlatformInOrganizations(ORGANIZATIONS, TENANT_ID))
                .thenReturn(List.of());
        OsUpdateFilter expectedFilter = FILTER.toBuilder().osUpdateIds(List.of()).build();
        when(osUpdateRepository.findPage(TENANT_ID, expectedFilter, NEWEST_SEEN_FIRST, null, 3)).thenReturn(List.of());

        // execution
        GenericQueryResult<OsUpdateResponse> osUpdates =
                osUpdateService.listOsUpdates(FILTER, ORGANIZATION_DEVICES, NO_SORT, pagination);

        // verifications
        assertThat(osUpdates.getItems()).isEmpty();
        verify(osUpdateRepository).findPage(TENANT_ID, expectedFilter, NEWEST_SEEN_FIRST, null, 3);
    }

    @Test
    void findOsUpdate_updateOfTheTenant_itsResponse() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndId(TENANT_ID, WINDOWS_ID)).thenReturn(Optional.of(windowsUpdate));
        when(osUpdateRepository.getDefaultSort()).thenReturn(NEWEST_SEEN_FIRST);
        when(osUpdateRepository.encodeCursor(windowsUpdate, NEWEST_SEEN_FIRST)).thenReturn("raw-1");
        when(osUpdateResponseMapper.toResponse(windowsUpdate, CursorCodec.encode("raw-1"))).thenReturn(windowsResponse);

        // execution
        Optional<OsUpdateResponse> found = osUpdateService.findOsUpdate(WINDOWS_ID);

        // verifications
        assertThat(found).containsSame(windowsResponse);
    }

    @Test
    void findOsUpdatesByIdentifier_oneOfTheIdentifiersIsAnUpdateOfTheTenant_thatUpdateUnderItsIdentifier() {
        // setup
        List<String> identifiers = List.of(WINDOWS_IDENTIFIER, OTHER_WINDOWS_IDENTIFIER);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(TENANT_ID, OsPlatform.WINDOWS, identifiers))
                .thenReturn(List.of(windowsUpdate));

        // execution
        Map<String, OsUpdate> found = osUpdateService.findOsUpdatesByIdentifier(OsPlatform.WINDOWS, identifiers);

        // verifications
        assertThat(found).containsExactly(Map.entry(WINDOWS_IDENTIFIER, windowsUpdate));
    }

    @Test
    void findOsUpdateResponsesByIdentifier_oneOfTheIdentifiersIsAnUpdateOfTheTenant_itsResponseUnderItsIdentifier() {
        // setup
        List<String> identifiers = List.of(WINDOWS_IDENTIFIER, OTHER_WINDOWS_IDENTIFIER);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(TENANT_ID, OsPlatform.WINDOWS, identifiers))
                .thenReturn(List.of(windowsUpdate));
        when(osUpdateRepository.getDefaultSort()).thenReturn(NEWEST_SEEN_FIRST);
        when(osUpdateRepository.encodeCursor(windowsUpdate, NEWEST_SEEN_FIRST)).thenReturn("raw-1");
        when(osUpdateResponseMapper.toResponse(windowsUpdate, CursorCodec.encode("raw-1"))).thenReturn(windowsResponse);

        // execution
        Map<String, OsUpdateResponse> found =
                osUpdateService.findOsUpdateResponsesByIdentifier(OsPlatform.WINDOWS, identifiers);

        // verifications
        assertThat(found).containsExactly(Map.entry(WINDOWS_IDENTIFIER, windowsResponse));
    }

    @Test
    void findOsUpdateResponsesByIdentifier_noIdentifiers_emptyWithoutReadingTheUpdates() {
        // setup
        List<String> identifiers = List.of();

        // execution
        Map<String, OsUpdateResponse> found =
                osUpdateService.findOsUpdateResponsesByIdentifier(OsPlatform.WINDOWS, identifiers);

        // verifications
        assertThat(found).isEmpty();
        verifyNoInteractions(osUpdateRepository);
    }

    @Test
    void findOsUpdate_noSuchUpdateInTheTenant_empty() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndId(TENANT_ID, WINDOWS_ID)).thenReturn(Optional.empty());

        // execution
        Optional<OsUpdateResponse> found = osUpdateService.findOsUpdate(WINDOWS_ID);

        // verifications
        assertThat(found).isEmpty();
        verifyNoInteractions(osUpdateResponseMapper);
    }

    @Test
    void getOsUpdate_noSuchUpdateInTheTenant_throwsOsUpdateNotFound() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndId(TENANT_ID, WINDOWS_ID)).thenReturn(Optional.empty());

        // execution
        OsUpdateNotFoundException ex =
                assertThrows(OsUpdateNotFoundException.class, () -> osUpdateService.getOsUpdate(WINDOWS_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("OS update not found: " + WINDOWS_ID);
    }

    @Test
    void skipOsUpdate_updateOfTheTenant_savedAsSkippedByTheUserAndItsResponseReturned() {
        // setup
        stubSavedOsUpdateResponse();

        // execution
        OsUpdateResponse skipped = osUpdateService.skipOsUpdate(WINDOWS_ID, USER_ID);

        // verifications
        verify(osUpdateRepository).save(windowsUpdate);
        assertThat(windowsUpdate.getSkippedAt()).isAfter(SKIPPED_EARLIER);
        assertThat(windowsUpdate.getSkippedBy()).isEqualTo(USER_ID);
        assertThat(skipped).isSameAs(windowsResponse);
    }

    @Test
    void skipOsUpdate_skippedAlready_keepsWhenAndByWhomItWasSkippedFirst() {
        // setup
        windowsUpdate.setSkippedAt(SKIPPED_EARLIER);
        windowsUpdate.setSkippedBy("user-first");
        stubSavedOsUpdateResponse();

        // execution
        osUpdateService.skipOsUpdate(WINDOWS_ID, USER_ID);

        // verifications
        verify(osUpdateRepository).save(windowsUpdate);
        assertThat(windowsUpdate)
                .extracting(OsUpdate::getSkippedAt, OsUpdate::getSkippedBy)
                .containsExactly(SKIPPED_EARLIER, "user-first");
    }

    @Test
    void skipOsUpdate_kbPublishedUnderAnotherUpdateIdToo_bothSkippedByTheUserAtTheSameMomentAndTheirInstallsWithdrawn() {
        // setup
        windowsUpdate.setKbArticleIds(List.of("5143579"));
        OsUpdate sameKbOtherEdition = osUpdate(OTHER_WINDOWS_ID, OsPlatform.WINDOWS, OTHER_WINDOWS_IDENTIFIER);
        when(osUpdateRepository.findByTenantIdAndPlatformAndKbArticleIdsIn(
                TENANT_ID, OsPlatform.WINDOWS, List.of("5143579"))).thenReturn(List.of(windowsUpdate, sameKbOtherEdition));
        stubSavedOsUpdateResponse();

        // execution
        osUpdateService.skipOsUpdate(WINDOWS_ID, USER_ID);

        // verifications
        verify(osUpdateRepository).saveAll(List.of(sameKbOtherEdition));
        verify(osUpdateRepository).save(windowsUpdate);
        assertThat(sameKbOtherEdition.getSkippedBy()).isEqualTo(USER_ID);
        assertThat(sameKbOtherEdition.getSkippedAt()).isNotNull().isEqualTo(windowsUpdate.getSkippedAt());
        verify(osUpdateDeliveryRefresher)
                .withdrawSkipped(List.of(OTHER_WINDOWS_IDENTIFIER, windowsUpdate.getIdentifier()));
    }

    @Test
    void skipOsUpdate_noSuchUpdateInTheTenant_throwsOsUpdateNotFoundAndNothingSaved() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndId(TENANT_ID, WINDOWS_ID)).thenReturn(Optional.empty());

        // execution
        OsUpdateNotFoundException ex =
                assertThrows(OsUpdateNotFoundException.class, () -> osUpdateService.skipOsUpdate(WINDOWS_ID, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("OS update not found: " + WINDOWS_ID);
        verify(osUpdateRepository, never()).save(windowsUpdate);
    }

    @Test
    void unskipOsUpdate_skippedUpdate_savedWithoutTheSkipAndItsResponseReturned() {
        // setup
        windowsUpdate.setSkippedAt(SKIPPED_EARLIER);
        windowsUpdate.setSkippedBy(USER_ID);
        stubSavedOsUpdateResponse();

        // execution
        OsUpdateResponse unskipped = osUpdateService.unskipOsUpdate(WINDOWS_ID);

        // verifications
        verify(osUpdateRepository).save(windowsUpdate);
        assertThat(windowsUpdate.getSkippedAt()).isNull();
        assertThat(windowsUpdate.getSkippedBy()).isNull();
        assertThat(unskipped).isSameAs(windowsResponse);
    }

    @Test
    void unskipOsUpdate_kbPublishedUnderAnotherUpdateIdToo_bothUnskipped() {
        // setup
        windowsUpdate.setKbArticleIds(List.of("5143579"));
        windowsUpdate.setSkippedAt(SKIPPED_EARLIER);
        OsUpdate sameKbOtherEdition = osUpdate(OTHER_WINDOWS_ID, OsPlatform.WINDOWS, OTHER_WINDOWS_IDENTIFIER);
        sameKbOtherEdition.setSkippedAt(SKIPPED_EARLIER);
        sameKbOtherEdition.setSkippedBy(USER_ID);
        when(osUpdateRepository.findByTenantIdAndPlatformAndKbArticleIdsIn(
                TENANT_ID, OsPlatform.WINDOWS, List.of("5143579"))).thenReturn(List.of(windowsUpdate, sameKbOtherEdition));
        stubSavedOsUpdateResponse();

        // execution
        osUpdateService.unskipOsUpdate(WINDOWS_ID);

        // verifications
        verify(osUpdateRepository).saveAll(List.of(sameKbOtherEdition));
        assertThat(sameKbOtherEdition.getSkippedAt()).isNull();
        assertThat(sameKbOtherEdition.getSkippedBy()).isNull();
    }

    @Test
    void findOsProductNames_twoEditionsOfOneKb_eachUpdateNamesItsEditionsSorted() {
        // setup
        List<String> osUpdateIds = List.of(WINDOWS_ID, OTHER_WINDOWS_ID, MAC_ID);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndIdIn(TENANT_ID, osUpdateIds))
                .thenReturn(List.of(windowsUpdate, otherWindowsUpdate, macUpdate));
        when(osUpdateOnDeviceRepository.findProductNamesByIdentifier(
                OsPlatform.WINDOWS, List.of(WINDOWS_IDENTIFIER, OTHER_WINDOWS_IDENTIFIER), EVERY_DEVICE_ORGANIZATIONS,
                TENANT_ID))
                .thenReturn(List.of(new OsUpdateProductNamesOfIdentifier(WINDOWS_IDENTIFIER,
                        List.of("Windows 11 Pro", "Windows 11 Enterprise Evaluation"))));
        when(osUpdateOnDeviceRepository.findProductNamesByIdentifier(
                OsPlatform.MACOS, List.of(MAC_IDENTIFIER), EVERY_DEVICE_ORGANIZATIONS, TENANT_ID))
                .thenReturn(List.of(new OsUpdateProductNamesOfIdentifier(MAC_IDENTIFIER, List.of("macOS"))));

        // execution
        Map<String, List<String>> osProductNames =
                osUpdateService.findOsProductNames(osUpdateIds, OsUpdateDeviceScope.EVERY_DEVICE);

        // verifications
        assertThat(osProductNames)
                .hasSize(2)
                .containsEntry(WINDOWS_ID, List.of("Windows 11 Enterprise Evaluation", "Windows 11 Pro"))
                .containsEntry(MAC_ID, List.of("macOS"));
    }

    @Test
    void findOsProductNames_devicesOfOrganizations_onlyTheirEditions() {
        // setup
        List<String> osUpdateIds = List.of(WINDOWS_ID);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndIdIn(TENANT_ID, osUpdateIds)).thenReturn(List.of(windowsUpdate));
        when(osUpdateOnDeviceRepository.findProductNamesByIdentifier(
                OsPlatform.WINDOWS, List.of(WINDOWS_IDENTIFIER), ORGANIZATIONS, TENANT_ID))
                .thenReturn(List.of(new OsUpdateProductNamesOfIdentifier(WINDOWS_IDENTIFIER, List.of("Windows 11 Pro"))));

        // execution
        Map<String, List<String>> osProductNames =
                osUpdateService.findOsProductNames(osUpdateIds, ORGANIZATION_DEVICES);

        // verifications
        assertThat(osProductNames).containsExactly(Map.entry(WINDOWS_ID, List.of("Windows 11 Pro")));
    }

    @Test
    void countDevices_windowsUpdates_countsOfTheStatusCountsOfEachUpdate() {
        // setup
        List<String> osUpdateIds = List.of(WINDOWS_ID, OTHER_WINDOWS_ID);
        List<String> identifiers = List.of(WINDOWS_IDENTIFIER, OTHER_WINDOWS_IDENTIFIER);
        OsUpdateOnDeviceStatusCount notInstalled =
                new OsUpdateOnDeviceStatusCount(WINDOWS_IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED, 7L);
        OsUpdateOnDeviceStatusCount installed =
                new OsUpdateOnDeviceStatusCount(WINDOWS_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, 3L);
        OsUpdateOnDeviceStatusCount installedOther =
                new OsUpdateOnDeviceStatusCount(OTHER_WINDOWS_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, 5L);
        OsUpdateDeviceCounts countsOfWindows =
                OsUpdateDeviceCounts.builder().pendingDeviceCount(7).installedDeviceCount(3).build();
        OsUpdateDeviceCounts countsOfOtherWindows = OsUpdateDeviceCounts.builder().installedDeviceCount(5).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndIdIn(TENANT_ID, osUpdateIds))
                .thenReturn(List.of(windowsUpdate, otherWindowsUpdate));
        when(osUpdateOnDeviceRepository.countDevicesByIdentifierAndStatus(OsPlatform.WINDOWS, identifiers, TENANT_ID))
                .thenReturn(List.of(notInstalled, installedOther, installed));
        when(osUpdateResponseMapper.toOsUpdateDeviceCounts(List.of(notInstalled, installed)))
                .thenReturn(countsOfWindows);
        when(osUpdateResponseMapper.toOsUpdateDeviceCounts(List.of(installedOther))).thenReturn(countsOfOtherWindows);

        // execution
        Map<String, OsUpdateDeviceCounts> deviceCounts =
                osUpdateService.countDevices(osUpdateIds, OsUpdateDeviceScope.EVERY_DEVICE);

        // verifications
        assertThat(deviceCounts)
                .hasSize(2)
                .containsEntry(WINDOWS_ID, countsOfWindows)
                .containsEntry(OTHER_WINDOWS_ID, countsOfOtherWindows);
    }

    @Test
    void countDevices_macUpdateNextToAWindowsOne_eachCountedWithinItsPlatform() {
        // setup
        List<String> osUpdateIds = List.of(WINDOWS_ID, MAC_ID);
        List<String> windowsIdentifiers = List.of(WINDOWS_IDENTIFIER);
        List<String> macIdentifiers = List.of(MAC_IDENTIFIER);
        OsUpdateOnDeviceStatusCount notInstalledOnWindows =
                new OsUpdateOnDeviceStatusCount(WINDOWS_IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED, 1L);
        OsUpdateOnDeviceStatusCount notInstalledOnMac =
                new OsUpdateOnDeviceStatusCount(MAC_IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED, 4L);
        OsUpdateDeviceCounts countsOfWindows = OsUpdateDeviceCounts.builder().pendingDeviceCount(1).build();
        OsUpdateDeviceCounts countsOfMac = OsUpdateDeviceCounts.builder().pendingDeviceCount(4).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndIdIn(TENANT_ID, osUpdateIds)).thenReturn(List.of(windowsUpdate, macUpdate));
        when(osUpdateOnDeviceRepository.countDevicesByIdentifierAndStatus(
                OsPlatform.WINDOWS, windowsIdentifiers, TENANT_ID)).thenReturn(List.of(notInstalledOnWindows));
        when(osUpdateOnDeviceRepository.countDevicesByIdentifierAndStatus(OsPlatform.MACOS, macIdentifiers, TENANT_ID))
                .thenReturn(List.of(notInstalledOnMac));
        when(osUpdateResponseMapper.toOsUpdateDeviceCounts(List.of(notInstalledOnWindows)))
                .thenReturn(countsOfWindows);
        when(osUpdateResponseMapper.toOsUpdateDeviceCounts(List.of(notInstalledOnMac))).thenReturn(countsOfMac);

        // execution
        Map<String, OsUpdateDeviceCounts> deviceCounts =
                osUpdateService.countDevices(osUpdateIds, OsUpdateDeviceScope.EVERY_DEVICE);

        // verifications
        assertThat(deviceCounts)
                .hasSize(2)
                .containsEntry(WINDOWS_ID, countsOfWindows)
                .containsEntry(MAC_ID, countsOfMac);
    }

    @Test
    void countDevices_organizations_countedOnTheirDevicesOnlyAndAnUpdateWithoutRowsGetsNoStatusCount() {
        // setup
        List<String> osUpdateIds = List.of(WINDOWS_ID, OTHER_WINDOWS_ID);
        List<String> identifiers = List.of(WINDOWS_IDENTIFIER, OTHER_WINDOWS_IDENTIFIER);
        OsUpdateOnDeviceStatusCount failed =
                new OsUpdateOnDeviceStatusCount(WINDOWS_IDENTIFIER, OsUpdateOnDeviceStatus.FAILED, 2L);
        OsUpdateDeviceCounts countsOfWindows =
                OsUpdateDeviceCounts.builder().pendingDeviceCount(2).failedDeviceCount(2).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndIdIn(TENANT_ID, osUpdateIds))
                .thenReturn(List.of(windowsUpdate, otherWindowsUpdate));
        when(osUpdateOnDeviceRepository.countDevicesByIdentifierAndStatusInOrganizations(
                OsPlatform.WINDOWS, identifiers, ORGANIZATIONS, TENANT_ID)).thenReturn(List.of(failed));
        when(osUpdateResponseMapper.toOsUpdateDeviceCounts(List.of(failed))).thenReturn(countsOfWindows);
        when(osUpdateResponseMapper.toOsUpdateDeviceCounts(List.of())).thenReturn(OsUpdateDeviceCounts.NONE);

        // execution
        Map<String, OsUpdateDeviceCounts> deviceCounts = osUpdateService.countDevices(osUpdateIds, ORGANIZATION_DEVICES);

        // verifications
        assertThat(deviceCounts)
                .hasSize(2)
                .containsEntry(WINDOWS_ID, countsOfWindows)
                .containsEntry(OTHER_WINDOWS_ID, OsUpdateDeviceCounts.NONE);
        verify(osUpdateOnDeviceRepository, never()).countDevicesByIdentifierAndStatus(
                OsPlatform.WINDOWS, identifiers, TENANT_ID);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void countDevicesByStatus_noOrganization_devicesOfEveryOrganization(List<String> organizationIds) {
        // setup
        List<String> identifiers = List.of(WINDOWS_IDENTIFIER);
        List<OsUpdateOnDeviceStatusCount> counted = List.of(
                new OsUpdateOnDeviceStatusCount(WINDOWS_IDENTIFIER, OsUpdateOnDeviceStatus.RESTART_PENDING, 4L));
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.countDevicesByIdentifierAndStatus(OsPlatform.WINDOWS, identifiers, TENANT_ID))
                .thenReturn(counted);

        // execution
        List<OsUpdateOnDeviceStatusCount> statusCounts =
                osUpdateService.countDevicesByStatus(OsPlatform.WINDOWS, identifiers, organizationIds);

        // verifications
        assertThat(statusCounts).isSameAs(counted);
    }

    @Test
    void countDevicesByStatus_organizations_devicesOfThoseOrganizations() {
        // setup
        List<String> identifiers = List.of(WINDOWS_IDENTIFIER);
        List<OsUpdateOnDeviceStatusCount> counted = List.of(
                new OsUpdateOnDeviceStatusCount(WINDOWS_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, 1L));
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.countDevicesByIdentifierAndStatusInOrganizations(
                OsPlatform.WINDOWS, identifiers, ORGANIZATIONS, TENANT_ID)).thenReturn(counted);

        // execution
        List<OsUpdateOnDeviceStatusCount> statusCounts =
                osUpdateService.countDevicesByStatus(OsPlatform.WINDOWS, identifiers, ORGANIZATIONS);

        // verifications
        assertThat(statusCounts).isSameAs(counted);
    }

    @Test
    void countDevices_noneOfTheIdsIsAnUpdateOfTheTenant_emptyAndNothingCounted() {
        // setup
        List<String> osUpdateIds = List.of("unknown");
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndIdIn(TENANT_ID, osUpdateIds)).thenReturn(List.of());

        // execution
        Map<String, OsUpdateDeviceCounts> deviceCounts = osUpdateService.countDevices(osUpdateIds, ORGANIZATION_DEVICES);

        // verifications
        assertThat(deviceCounts).isEmpty();
        verifyNoInteractions(osUpdateOnDeviceRepository);
    }

    @ParameterizedTest
    @CsvSource({
            "publishedAt, DESC, false",
            "publishedAt, ASC,  true",
            "' publishedAt ', ASC, true",
            "firstSeenAt, ASC,  true",
            "publishedAt, ,     false"
    })
    void listOsUpdates_sortableField_readsThePageAndItsCursorsInThatOrder(String field, SortDirection direction,
                                                                          boolean expectedAscending) {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).build();
        SortInput sortInput = SortInput.builder().field(field).direction(direction).build();
        OsUpdateSort expectedSort = new OsUpdateSort(field.trim(), expectedAscending);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.isSortableField(field.trim())).thenReturn(true);
        when(osUpdateRepository.findPage(TENANT_ID, FILTER, expectedSort, null, 3)).thenReturn(List.of(windowsUpdate));
        when(osUpdateRepository.encodeCursor(windowsUpdate, expectedSort)).thenReturn("raw-1");
        when(osUpdateResponseMapper.toResponse(windowsUpdate, CursorCodec.encode("raw-1"))).thenReturn(windowsResponse);

        // execution
        GenericQueryResult<OsUpdateResponse> osUpdates =
                osUpdateService.listOsUpdates(FILTER, OsUpdateDeviceScope.EVERY_DEVICE, sortInput, pagination);

        // verifications
        assertThat(osUpdates.getItems()).containsExactly(windowsResponse);
        verify(osUpdateRepository, never()).getDefaultSort();
    }

    @Test
    void listOsUpdates_fieldTheListCannotSortBy_latestSeenFirst() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).build();
        SortInput sortInput = SortInput.builder().field("displayName").direction(SortDirection.ASC).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.isSortableField("displayName")).thenReturn(false);
        when(osUpdateRepository.getDefaultSort()).thenReturn(NEWEST_SEEN_FIRST);
        when(osUpdateRepository.findPage(TENANT_ID, FILTER, NEWEST_SEEN_FIRST, null, 3)).thenReturn(List.of());

        // execution
        osUpdateService.listOsUpdates(FILTER, OsUpdateDeviceScope.EVERY_DEVICE, sortInput, pagination);

        // verifications
        verify(osUpdateRepository).findPage(TENANT_ID, FILTER, NEWEST_SEEN_FIRST, null, 3);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void listOsUpdates_sortWithoutAField_latestSeenFirst(String field) {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).build();
        SortInput sortInput = SortInput.builder().field(field).direction(SortDirection.ASC).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.getDefaultSort()).thenReturn(NEWEST_SEEN_FIRST);
        when(osUpdateRepository.findPage(TENANT_ID, FILTER, NEWEST_SEEN_FIRST, null, 3)).thenReturn(List.of());

        // execution
        osUpdateService.listOsUpdates(FILTER, OsUpdateDeviceScope.EVERY_DEVICE, sortInput, pagination);

        // verifications
        verify(osUpdateRepository).findPage(TENANT_ID, FILTER, NEWEST_SEEN_FIRST, null, 3);
        verify(osUpdateRepository, never()).isSortableField(field);
    }

    @Test
    void getOsUpdateFilters_everyDevice_optionCountsAndTheCountOfTheFilter() {
        // setup
        List<OsUpdateOptionCount> classificationCounts = List.of(new OsUpdateOptionCount("SECURITY", 3));
        List<OsUpdateOptionCount> severityCounts = List.of(new OsUpdateOptionCount(null, 3));
        OsUpdateFilters expectedOsUpdateFilters = OsUpdateFilters.builder().filteredCount(6).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.countByClassification(TENANT_ID, FILTER)).thenReturn(classificationCounts);
        when(osUpdateRepository.countBySeverity(TENANT_ID, FILTER)).thenReturn(severityCounts);
        when(osUpdateRepository.count(TENANT_ID, FILTER)).thenReturn(6L);
        when(osUpdateResponseMapper.toOsUpdateFilters(classificationCounts, severityCounts, 6L))
                .thenReturn(expectedOsUpdateFilters);

        // execution
        OsUpdateFilters osUpdateFilters = osUpdateService.getOsUpdateFilters(FILTER, OsUpdateDeviceScope.EVERY_DEVICE);

        // verifications
        assertThat(osUpdateFilters).isSameAs(expectedOsUpdateFilters);
        verifyNoInteractions(osUpdateOnDeviceRepository);
    }

    @Test
    void getOsUpdateFilters_organizations_countsOnlyTheUpdatesOfTheirDeviceRows() {
        // setup
        List<String> windowsIdentifiers = List.of(WINDOWS_IDENTIFIER);
        List<OsUpdateIdentifiersOfPlatform> identifiersOfPlatforms =
                List.of(new OsUpdateIdentifiersOfPlatform(OsPlatform.WINDOWS, windowsIdentifiers));
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findIdentifiersByPlatformInOrganizations(ORGANIZATIONS, TENANT_ID))
                .thenReturn(identifiersOfPlatforms);
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(
                TENANT_ID, OsPlatform.WINDOWS, windowsIdentifiers)).thenReturn(List.of(windowsUpdate));
        OsUpdateFilter expectedFilter = FILTER.toBuilder().osUpdateIds(List.of(WINDOWS_ID)).build();
        when(osUpdateRepository.count(TENANT_ID, expectedFilter)).thenReturn(1L);

        // execution
        osUpdateService.getOsUpdateFilters(FILTER, ORGANIZATION_DEVICES);

        // verifications
        verify(osUpdateRepository).countByClassification(TENANT_ID, expectedFilter);
        verify(osUpdateRepository).countBySeverity(TENANT_ID, expectedFilter);
        verify(osUpdateRepository).count(TENANT_ID, expectedFilter);
    }

    private void stubOsUpdateResponses() {
        when(osUpdateRepository.encodeCursor(windowsUpdate, NEWEST_SEEN_FIRST)).thenReturn("raw-1");
        when(osUpdateRepository.encodeCursor(otherWindowsUpdate, NEWEST_SEEN_FIRST)).thenReturn("raw-2");
        when(osUpdateResponseMapper.toResponse(windowsUpdate, CursorCodec.encode("raw-1"))).thenReturn(windowsResponse);
        when(osUpdateResponseMapper.toResponse(otherWindowsUpdate, CursorCodec.encode("raw-2")))
                .thenReturn(otherWindowsResponse);
    }

    private void stubSavedOsUpdateResponse() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndId(TENANT_ID, WINDOWS_ID)).thenReturn(Optional.of(windowsUpdate));
        when(osUpdateRepository.save(windowsUpdate)).thenReturn(windowsUpdate);
        when(osUpdateRepository.getDefaultSort()).thenReturn(NEWEST_SEEN_FIRST);
        when(osUpdateRepository.encodeCursor(windowsUpdate, NEWEST_SEEN_FIRST)).thenReturn("raw-1");
        when(osUpdateResponseMapper.toResponse(windowsUpdate, CursorCodec.encode("raw-1"))).thenReturn(windowsResponse);
    }

    private static OsUpdate osUpdate(String id, OsPlatform platform, String identifier) {
        return OsUpdate.builder().id(id).tenantId(TENANT_ID).platform(platform).identifier(identifier).build();
    }

    @Test
    void listOsUpdatesWithDeviceCounts_pageOfUpdates_eachWithItsCountsInTheSameScopeAndThePageInfo() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).build();
        PageInfo pageInfo = PageInfo.builder().hasNextPage(true).build();
        GenericQueryResult<OsUpdateResponse> page = GenericQueryResult.<OsUpdateResponse>builder()
                .items(List.of(windowsResponse, otherWindowsResponse))
                .pageInfo(pageInfo)
                .build();
        OsUpdateDeviceCounts windowsCounts = OsUpdateDeviceCounts.builder().pendingDeviceCount(3).build();
        OsUpdateService spiedOsUpdateService = spy(osUpdateService);
        doReturn(page).when(spiedOsUpdateService).listOsUpdates(FILTER, ORGANIZATION_DEVICES, NO_SORT, pagination);
        doReturn(Map.of(WINDOWS_ID, windowsCounts)).when(spiedOsUpdateService)
                .countDevices(List.of(WINDOWS_ID, OTHER_WINDOWS_ID), ORGANIZATION_DEVICES);

        // execution
        GenericQueryResult<OsUpdateWithDeviceCountsResponse> result = spiedOsUpdateService
                .listOsUpdatesWithDeviceCounts(FILTER, ORGANIZATION_DEVICES, NO_SORT, pagination);

        // verifications
        assertThat(result.getPageInfo()).isSameAs(pageInfo);
        assertThat(result.getItems()).extracting(OsUpdateWithDeviceCountsResponse::getOsUpdate)
                .containsExactly(windowsResponse, otherWindowsResponse);
        assertThat(result.getItems()).extracting(OsUpdateWithDeviceCountsResponse::getDeviceCounts)
                .containsExactly(windowsCounts, OsUpdateDeviceCounts.NONE);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void listOsUpdates_personLimitedToOneCustomerNamingNone_theUpdatesOfTheirCustomerOnly() {
        // setup
        signInScopedTo("org-1");
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).build();
        List<String> windowsIdentifiers = List.of(WINDOWS_IDENTIFIER);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.getDefaultSort()).thenReturn(NEWEST_SEEN_FIRST);
        when(osUpdateOnDeviceRepository.findIdentifiersByPlatformInOrganizations(ORGANIZATIONS, TENANT_ID))
                .thenReturn(List.of(new OsUpdateIdentifiersOfPlatform(OsPlatform.WINDOWS, windowsIdentifiers)));
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(
                TENANT_ID, OsPlatform.WINDOWS, windowsIdentifiers)).thenReturn(List.of(windowsUpdate));
        OsUpdateFilter expectedFilter = FILTER.toBuilder().osUpdateIds(List.of(WINDOWS_ID)).build();
        when(osUpdateRepository.findPage(TENANT_ID, expectedFilter, NEWEST_SEEN_FIRST, null, 3)).thenReturn(List.of());

        // execution
        osUpdateService.listOsUpdates(FILTER, OsUpdateDeviceScope.EVERY_DEVICE, NO_SORT, pagination);

        // verifications
        verify(osUpdateRepository).findPage(TENANT_ID, expectedFilter, NEWEST_SEEN_FIRST, null, 3);
    }

    @Test
    void getOsUpdateFilters_personLimitedToOneCustomerNamingNone_countsTheUpdatesOfTheirCustomerOnly() {
        // setup
        signInScopedTo("org-1");
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findIdentifiersByPlatformInOrganizations(ORGANIZATIONS, TENANT_ID))
                .thenReturn(List.of());
        OsUpdateFilter expectedFilter = FILTER.toBuilder().osUpdateIds(List.of()).build();

        // execution
        osUpdateService.getOsUpdateFilters(FILTER, OsUpdateDeviceScope.EVERY_DEVICE);

        // verifications
        verify(osUpdateRepository).count(TENANT_ID, expectedFilter);
    }

    @Test
    void getOsUpdateFilters_personLimitedNamingAnotherCustomer_noUpdate() {
        // setup
        signInScopedTo("org-1");
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        OsUpdateFilter expectedFilter = FILTER.toBuilder().osUpdateIds(List.of()).build();

        // execution
        osUpdateService.getOsUpdateFilters(FILTER, new OsUpdateDeviceScope(List.of("org-2")));

        // verifications
        verify(osUpdateOnDeviceRepository).findIdentifiersByPlatformInOrganizations(
                List.of(CallerCustomers.NO_CUSTOMER), TENANT_ID);
        verify(osUpdateRepository).count(TENANT_ID, expectedFilter);
    }

    @Test
    void skipAndUnskipOsUpdate_personLimitedToSomeCustomers_refusedBeforeAnythingIsReadOrSaved() {
        // setup
        signInScopedTo("org-1");

        // execution
        AccessDeniedException skip =
                assertThrows(AccessDeniedException.class, () -> osUpdateService.skipOsUpdate(WINDOWS_ID, USER_ID));
        AccessDeniedException unskip =
                assertThrows(AccessDeniedException.class, () -> osUpdateService.unskipOsUpdate(WINDOWS_ID));

        // verifications
        assertThat(skip).isExactlyInstanceOf(AccessDeniedException.class);
        assertThat(unskip).isExactlyInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(osUpdateRepository, osUpdateDeliveryRefresher);
    }
}
