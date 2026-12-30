package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dataloader.DeviceOsUpdateStabilityKey;
import com.openframe.api.dataloader.OsUpdateDeviceCountsKey;
import com.openframe.api.dto.GenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceScope;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilterInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateOnDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilterInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateTenantStability;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.exception.OsUpdateNotFoundException;
import com.openframe.api.mapper.OsUpdateGraphQLMapper;
import com.openframe.api.service.rmm.osupdate.OsUpdateOnDeviceService;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.api.service.rmm.osupdate.OsUpdateService;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.repository.rmm.osupdate.OsUpdateFilter;
import graphql.execution.DataFetcherResult;
import org.dataloader.DataLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateDataFetcherTest {

    private static final List<String> ORGANIZATION_IDS = List.of("org-1");
    private static final OsUpdateDeviceScope ORGANIZATION_DEVICES = new OsUpdateDeviceScope(ORGANIZATION_IDS);

    private static final String OS_UPDATE_ID = "6aff19c07ce86a3f0386ff82";
    private static final String MACHINE_ID = "machine-1";
    private static final String ACTING_USER_ID = "user-1";
    private static final String AFTER = "after-cursor";
    private static final String NOT_FOUND = "OS update not found: " + OS_UPDATE_ID;

    @Mock private OsUpdateService osUpdateService;
    @Mock private OsUpdateOnDeviceService osUpdateOnDeviceService;
    @Mock private OsUpdateGraphQLMapper osUpdateGraphQLMapper;
    @Mock private DgsDataFetchingEnvironment dfe;
    @Mock private DataLoader<OsUpdateDeviceCountsKey, OsUpdateDeviceCounts> deviceCountsDataLoader;
    @Mock private DataLoader<String, Machine> machineDataLoader;
    @Mock private DataLoader<String, UserResponse> userDataLoader;
    @Mock private DataLoader<String, OsUpdateTenantStability> tenantStabilityDataLoader;
    @Mock private DataLoader<DeviceOsUpdateStabilityKey, OsUpdateStabilityResponse> deviceStabilityDataLoader;

    @InjectMocks private OsUpdateDataFetcher dataFetcher;

    private CursorPaginationCriteria pagination;
    private OsUpdateResponse osUpdate;

    @BeforeEach
    void setUp() {
        pagination = CursorPaginationCriteria.builder().limit(5).cursor("raw-cursor").build();
        osUpdate = OsUpdateResponse.builder().id(OS_UPDATE_ID).build();
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .claim("sub", ACTING_USER_ID)
                .build();
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(jwt, AuthorityUtils.NO_AUTHORITIES);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void osUpdates_filterSortAndPage_connectionOfThePageTheServiceReturns() {
        // setup
        OsUpdateFilterInput filterInput = OsUpdateFilterInput.builder().platform(OsPlatform.WINDOWS).build();
        OsUpdateFilter osUpdateFilter = OsUpdateFilter.builder().platform(OsPlatform.WINDOWS).build();
        GenericQueryResult<OsUpdateResponse> osUpdates =
                GenericQueryResult.<OsUpdateResponse>builder().items(List.of(osUpdate)).build();
        GenericConnection<GenericEdge<OsUpdateResponse>> connection =
                GenericConnection.<GenericEdge<OsUpdateResponse>>builder().edges(List.of()).build();
        when(osUpdateGraphQLMapper.toOsUpdateFilter(filterInput)).thenReturn(osUpdateFilter);
        when(osUpdateGraphQLMapper.toCursorPaginationCriteria(5, AFTER)).thenReturn(pagination);
        when(osUpdateGraphQLMapper.toOsUpdateDeviceScope(filterInput)).thenReturn(ORGANIZATION_DEVICES);
        SortInput sortInput = SortInput.builder().field("publishedAt").direction(SortDirection.DESC).build();
        when(osUpdateService.listOsUpdates(osUpdateFilter, ORGANIZATION_DEVICES, sortInput, pagination))
                .thenReturn(osUpdates);
        when(osUpdateGraphQLMapper.toOsUpdateConnection(osUpdates)).thenReturn(connection);

        // execution
        DataFetcherResult<GenericConnection<GenericEdge<OsUpdateResponse>>> found =
                dataFetcher.osUpdates(filterInput, sortInput, 5, AFTER);

        // verifications
        assertThat(found.getData()).isSameAs(connection);
        assertThat(found.getLocalContext()).isSameAs(ORGANIZATION_DEVICES);
    }

    @Test
    void osUpdateFilters_filter_optionsTheServiceCountsForTheDevicesOfItsOrganizations() {
        // setup
        OsUpdateFilterInput filterInput = OsUpdateFilterInput.builder().search("KB5051987").build();
        OsUpdateFilter osUpdateFilter = OsUpdateFilter.builder().search("KB5051987").build();
        OsUpdateFilters osUpdateFilters = OsUpdateFilters.builder().filteredCount(4).build();
        when(osUpdateGraphQLMapper.toOsUpdateFilter(filterInput)).thenReturn(osUpdateFilter);
        when(osUpdateGraphQLMapper.toOsUpdateDeviceScope(filterInput)).thenReturn(ORGANIZATION_DEVICES);
        when(osUpdateService.getOsUpdateFilters(osUpdateFilter, ORGANIZATION_DEVICES)).thenReturn(osUpdateFilters);

        // execution
        OsUpdateFilters found = dataFetcher.osUpdateFilters(filterInput);

        // verifications
        assertThat(found).isSameAs(osUpdateFilters);
    }

    @Test
    void osUpdate_updateOfTheTenant_updateOfTheService() {
        // setup
        when(osUpdateService.findOsUpdate(OS_UPDATE_ID)).thenReturn(Optional.of(osUpdate));

        // execution
        OsUpdateResponse found = dataFetcher.osUpdate(OS_UPDATE_ID);

        // verifications
        assertThat(found).isSameAs(osUpdate);
    }

    @Test
    void osUpdate_noSuchUpdate_null() {
        // setup
        when(osUpdateService.findOsUpdate(OS_UPDATE_ID)).thenReturn(Optional.empty());

        // execution
        OsUpdateResponse found = dataFetcher.osUpdate(OS_UPDATE_ID);

        // verifications
        assertThat(found).isNull();
    }

    @Test
    void skipOsUpdate_signedInUser_updateTheServiceSkipsForThatUser() {
        // setup
        when(osUpdateService.skipOsUpdate(OS_UPDATE_ID, ACTING_USER_ID)).thenReturn(osUpdate);

        // execution
        OsUpdateResponse skipped = dataFetcher.skipOsUpdate(OS_UPDATE_ID);

        // verifications
        assertThat(skipped).isSameAs(osUpdate);
    }

    @Test
    void unskipOsUpdate_skippedUpdate_updateTheServiceUnskips() {
        // setup
        when(osUpdateService.unskipOsUpdate(OS_UPDATE_ID)).thenReturn(osUpdate);

        // execution
        OsUpdateResponse unskipped = dataFetcher.unskipOsUpdate(OS_UPDATE_ID);

        // verifications
        assertThat(unskipped).isSameAs(osUpdate);
    }

    @Test
    void osUpdateDevices_filterSortAndPage_connectionOfThePageTheServiceReturns() {
        // setup
        OsUpdateDeviceFilterInput filterInput = OsUpdateDeviceFilterInput.builder()
                .statuses(List.of(OsUpdateOnDeviceStatus.INSTALLED))
                .organizationIds(ORGANIZATION_IDS)
                .build();
        OsUpdateDeviceFilter osUpdateDeviceFilter = OsUpdateDeviceFilter.builder()
                .statuses(List.of(OsUpdateOnDeviceStatus.INSTALLED))
                .organizationIds(ORGANIZATION_IDS)
                .build();
        SortInput sort = SortInput.from("installedAt", "ASC");
        GenericQueryResult<OsUpdateOnDeviceResponse> devices =
                GenericQueryResult.<OsUpdateOnDeviceResponse>builder().items(List.of()).build();
        GenericConnection<GenericEdge<OsUpdateOnDeviceResponse>> connection =
                GenericConnection.<GenericEdge<OsUpdateOnDeviceResponse>>builder().edges(List.of()).build();
        when(osUpdateGraphQLMapper.toOsUpdateDeviceFilter(filterInput)).thenReturn(osUpdateDeviceFilter);
        when(osUpdateGraphQLMapper.toCursorPaginationCriteria(5, AFTER)).thenReturn(pagination);
        when(osUpdateOnDeviceService.listDevices(OS_UPDATE_ID, osUpdateDeviceFilter, sort, pagination))
                .thenReturn(devices);
        when(osUpdateGraphQLMapper.toDeviceConnection(devices)).thenReturn(connection);

        // execution
        GenericConnection<GenericEdge<OsUpdateOnDeviceResponse>> found =
                dataFetcher.osUpdateDevices(OS_UPDATE_ID, filterInput, sort, 5, AFTER);

        // verifications
        assertThat(found).isSameAs(connection);
    }

    @Test
    void osUpdateDevices_noSuchUpdate_osUpdateNotFoundPassedOn() {
        // setup
        when(osUpdateGraphQLMapper.toOsUpdateDeviceFilter(null)).thenReturn(OsUpdateDeviceFilter.NONE);
        when(osUpdateGraphQLMapper.toCursorPaginationCriteria(null, null)).thenReturn(pagination);
        when(osUpdateOnDeviceService.listDevices(OS_UPDATE_ID, OsUpdateDeviceFilter.NONE, null, pagination))
                .thenThrow(new OsUpdateNotFoundException(NOT_FOUND));

        // execution
        OsUpdateNotFoundException ex = assertThrows(OsUpdateNotFoundException.class,
                () -> dataFetcher.osUpdateDevices(OS_UPDATE_ID, null, null, null, null));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
    }

    @Test
    void osUpdateDeviceFilters_filterOfTheList_optionsTheServiceCountsForThatFilter() {
        // setup
        OsUpdateDeviceFilterInput filterInput = OsUpdateDeviceFilterInput.builder()
                .organizationIds(ORGANIZATION_IDS)
                .build();
        OsUpdateDeviceFilter osUpdateDeviceFilter = OsUpdateDeviceFilter.builder()
                .organizationIds(ORGANIZATION_IDS)
                .build();
        OsUpdateDeviceFilters filters = OsUpdateDeviceFilters.builder()
                .statuses(List.of())
                .filteredCount(28)
                .notManageableDeviceCount(2)
                .build();
        when(osUpdateGraphQLMapper.toOsUpdateDeviceFilter(filterInput)).thenReturn(osUpdateDeviceFilter);
        when(osUpdateOnDeviceService.getDeviceFilters(OS_UPDATE_ID, osUpdateDeviceFilter)).thenReturn(filters);

        // execution
        OsUpdateDeviceFilters found = dataFetcher.osUpdateDeviceFilters(OS_UPDATE_ID, filterInput);

        // verifications
        assertThat(found).isSameAs(filters);
    }

    @Test
    void pendingDeviceCount_update_pendingCountOfTheBatchedCounts() {
        // setup
        stubDeviceCounts();

        // execution
        CompletableFuture<Integer> pendingDeviceCount = dataFetcher.pendingDeviceCount(dfe);

        // verifications
        assertThat(pendingDeviceCount).isCompletedWithValue(7);
        verifyNoInteractions(osUpdateService);
    }

    @Test
    void installedDeviceCount_update_installedCountOfTheBatchedCounts() {
        // setup
        stubDeviceCounts();

        // execution
        CompletableFuture<Integer> installedDeviceCount = dataFetcher.installedDeviceCount(dfe);

        // verifications
        assertThat(installedDeviceCount).isCompletedWithValue(3);
        verifyNoInteractions(osUpdateService);
    }

    @Test
    void failedDeviceCount_update_failedCountOfTheBatchedCounts() {
        // setup
        stubDeviceCounts();

        // execution
        CompletableFuture<Integer> failedDeviceCount = dataFetcher.failedDeviceCount(dfe);

        // verifications
        assertThat(failedDeviceCount).isCompletedWithValue(1);
        verifyNoInteractions(osUpdateService);
    }

    @Test
    void pendingDeviceCount_updateListedForOrganizations_countsLoadedForTheirDevices() {
        // setup
        OsUpdateDeviceCounts deviceCounts = OsUpdateDeviceCounts.builder().pendingDeviceCount(2).build();
        OsUpdateDeviceCountsKey osUpdateDeviceCountsKey =
                OsUpdateDeviceCountsKey.builder().osUpdateId(OS_UPDATE_ID).osUpdateDeviceScope(ORGANIZATION_DEVICES).build();
        doReturn(osUpdate).when(dfe).getSource();
        doReturn(ORGANIZATION_DEVICES).when(dfe).getLocalContext();
        doReturn(deviceCountsDataLoader).when(dfe).getDataLoader("osUpdateDeviceCountsDataLoader");
        when(deviceCountsDataLoader.load(osUpdateDeviceCountsKey))
                .thenReturn(CompletableFuture.completedFuture(deviceCounts));

        // execution
        CompletableFuture<Integer> pendingDeviceCount = dataFetcher.pendingDeviceCount(dfe);

        // verifications
        assertThat(pendingDeviceCount).isCompletedWithValue(2);
    }

    @Test
    void machine_deviceOfAnUpdate_machineOfTheMachineLoaderByItsMachineId() {
        // setup
        OsUpdateOnDeviceResponse device = OsUpdateOnDeviceResponse.builder().machineId(MACHINE_ID).build();
        Machine machine = new Machine();
        doReturn(device).when(dfe).getSource();
        doReturn(machineDataLoader).when(dfe).getDataLoader("machineDataLoader");
        when(machineDataLoader.load(MACHINE_ID)).thenReturn(CompletableFuture.completedFuture(machine));

        // execution
        CompletableFuture<Machine> found = dataFetcher.machine(dfe);

        // verifications
        assertThat(found).isCompletedWithValue(machine);
    }

    @Test
    void stability_update_tenantStabilityOfTheLoaderByItsIdentifier() {
        // setup
        OsUpdateResponse osUpdate = OsUpdateResponse.builder().identifier("kb-1").build();
        OsUpdateTenantStability tenantStability = OsUpdateTenantStability.builder().ratedDeviceCount(4).build();
        doReturn(osUpdate).when(dfe).getSource();
        doReturn(tenantStabilityDataLoader).when(dfe).getDataLoader("osUpdateTenantStabilityDataLoader");
        when(tenantStabilityDataLoader.load("kb-1")).thenReturn(CompletableFuture.completedFuture(tenantStability));

        // execution
        CompletableFuture<OsUpdateTenantStability> found = dataFetcher.stability(dfe);

        // verifications
        assertThat(found).isCompletedWithValue(tenantStability);
    }

    @Test
    void deviceStability_deviceOfAnUpdate_stabilityOfTheDeviceLoaderByItsMachineAndTheUpdate() {
        // setup
        OsUpdateOnDeviceResponse device = OsUpdateOnDeviceResponse.builder()
                .machineId(MACHINE_ID).identifier("kb-1").build();
        OsUpdateStabilityResponse stability = OsUpdateStabilityResponse.builder().score(3.8).build();
        DeviceOsUpdateStabilityKey key = DeviceOsUpdateStabilityKey.builder()
                .machineId(MACHINE_ID).identifier("kb-1").build();
        doReturn(device).when(dfe).getSource();
        doReturn(deviceStabilityDataLoader).when(dfe).getDataLoader("deviceOsUpdateStabilityDataLoader");
        when(deviceStabilityDataLoader.load(key)).thenReturn(CompletableFuture.completedFuture(stability));

        // execution
        CompletableFuture<OsUpdateStabilityResponse> found = dataFetcher.deviceStability(dfe);

        // verifications
        assertThat(found).isCompletedWithValue(stability);
    }

    private void stubDeviceCounts() {
        OsUpdateDeviceCounts deviceCounts =
                OsUpdateDeviceCounts.builder().pendingDeviceCount(7).installedDeviceCount(3).failedDeviceCount(1)
                        .build();
        doReturn(osUpdate).when(dfe).getSource();
        doReturn(deviceCountsDataLoader).when(dfe).getDataLoader("osUpdateDeviceCountsDataLoader");
        OsUpdateDeviceCountsKey osUpdateDeviceCountsKey =
                OsUpdateDeviceCountsKey.builder().osUpdateId(OS_UPDATE_ID)
                        .osUpdateDeviceScope(OsUpdateDeviceScope.EVERY_DEVICE).build();
        when(deviceCountsDataLoader.load(osUpdateDeviceCountsKey))
                .thenReturn(CompletableFuture.completedFuture(deviceCounts));
    }

    @Test
    void skippedByUser_skippedUpdate_userOfTheUserLoaderByItsId() {
        // setup
        OsUpdateResponse skippedOsUpdate = OsUpdateResponse.builder().skippedBy("user-1").build();
        UserResponse userResponse = UserResponse.builder().id("user-1").build();
        doReturn(skippedOsUpdate).when(dfe).getSource();
        doReturn(userDataLoader).when(dfe).getDataLoader("userDataLoader");
        when(userDataLoader.load("user-1")).thenReturn(CompletableFuture.completedFuture(userResponse));

        // execution
        CompletableFuture<UserResponse> found = dataFetcher.skippedByUser(dfe);

        // verifications
        assertThat(found).isCompletedWithValue(userResponse);
    }

    @Test
    void skippedByUser_updateNotSkipped_nullAndNoUserLoaded() {
        // setup
        doReturn(OsUpdateResponse.builder().build()).when(dfe).getSource();

        // execution
        CompletableFuture<UserResponse> found = dataFetcher.skippedByUser(dfe);

        // verifications
        assertThat(found).isCompletedWithValue(null);
        verifyNoInteractions(userDataLoader);
    }
}
