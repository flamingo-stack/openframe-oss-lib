package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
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
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.mapper.OsUpdateGraphQLMapper;
import com.openframe.api.service.rmm.osupdate.OsUpdateOnDeviceService;
import com.openframe.api.service.rmm.osupdate.OsUpdateService;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateFilter;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import graphql.execution.DataFetcherResult;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

@DgsComponent
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateDataFetcher {

    private static final String DEVICE_COUNTS_DATA_LOADER = "osUpdateDeviceCountsDataLoader";
    private static final String DEVICE_STABILITY_DATA_LOADER = "deviceOsUpdateStabilityDataLoader";
    private static final String MACHINE_DATA_LOADER = "machineDataLoader";
    private static final String OS_PRODUCT_NAMES_DATA_LOADER = "osUpdateOsProductNamesDataLoader";
    private static final String TENANT_STABILITY_DATA_LOADER = "osUpdateTenantStabilityDataLoader";
    private static final String USER_DATA_LOADER = "userDataLoader";

    private final OsUpdateService osUpdateService;
    private final OsUpdateOnDeviceService osUpdateOnDeviceService;
    private final OsUpdateGraphQLMapper osUpdateGraphQLMapper;

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    // The organizations of the filter go down as the local context to the device counts.
    public DataFetcherResult<GenericConnection<GenericEdge<OsUpdateResponse>>> osUpdates(
            @InputArgument OsUpdateFilterInput filter, @InputArgument SortInput sort,
            @InputArgument Integer first, @InputArgument String after) {
        OsUpdateFilter osUpdateFilter = osUpdateGraphQLMapper.toOsUpdateFilter(filter);
        OsUpdateDeviceScope osUpdateDeviceScope = osUpdateGraphQLMapper.toOsUpdateDeviceScope(filter);
        CursorPaginationCriteria pagination = osUpdateGraphQLMapper.toCursorPaginationCriteria(first, after);
        GenericQueryResult<OsUpdateResponse> osUpdates =
                osUpdateService.listOsUpdates(osUpdateFilter, osUpdateDeviceScope, sort, pagination);
        return DataFetcherResult.<GenericConnection<GenericEdge<OsUpdateResponse>>>newResult()
                .data(osUpdateGraphQLMapper.toOsUpdateConnection(osUpdates))
                .localContext(osUpdateDeviceScope)
                .build();
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public OsUpdateFilters osUpdateFilters(@InputArgument OsUpdateFilterInput filter) {
        OsUpdateFilter osUpdateFilter = osUpdateGraphQLMapper.toOsUpdateFilter(filter);
        OsUpdateDeviceScope osUpdateDeviceScope = osUpdateGraphQLMapper.toOsUpdateDeviceScope(filter);
        return osUpdateService.getOsUpdateFilters(osUpdateFilter, osUpdateDeviceScope);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public OsUpdateResponse osUpdate(@InputArgument String id) {
        Optional<OsUpdateResponse> osUpdate = osUpdateService.findOsUpdate(id);
        return osUpdate.orElse(null);
    }

    @DgsMutation
    @RequiresPermission(Permissions.SOFTWARE_MANAGE)
    public OsUpdateResponse skipOsUpdate(@InputArgument String id) {
        String userId = getCurrentUserId();
        return osUpdateService.skipOsUpdate(id, userId);
    }

    @DgsMutation
    @RequiresPermission(Permissions.SOFTWARE_MANAGE)
    public OsUpdateResponse unskipOsUpdate(@InputArgument String id) {
        return osUpdateService.unskipOsUpdate(id);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public GenericConnection<GenericEdge<OsUpdateOnDeviceResponse>> osUpdateDevices(
            @InputArgument String osUpdateId, @InputArgument OsUpdateDeviceFilterInput filter,
            @InputArgument SortInput sort, @InputArgument Integer first, @InputArgument String after) {
        OsUpdateDeviceFilter osUpdateDeviceFilter = osUpdateGraphQLMapper.toOsUpdateDeviceFilter(filter);
        CursorPaginationCriteria pagination = osUpdateGraphQLMapper.toCursorPaginationCriteria(first, after);
        GenericQueryResult<OsUpdateOnDeviceResponse> devices =
                osUpdateOnDeviceService.listDevices(osUpdateId, osUpdateDeviceFilter, sort, pagination);
        return osUpdateGraphQLMapper.toDeviceConnection(devices);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public OsUpdateDeviceFilters osUpdateDeviceFilters(@InputArgument String osUpdateId,
                                                       @InputArgument OsUpdateDeviceFilterInput filter) {
        OsUpdateDeviceFilter osUpdateDeviceFilter = osUpdateGraphQLMapper.toOsUpdateDeviceFilter(filter);
        return osUpdateOnDeviceService.getDeviceFilters(osUpdateId, osUpdateDeviceFilter);
    }

    @DgsData(parentType = "OsUpdate", field = "pendingDeviceCount")
    public CompletableFuture<Integer> pendingDeviceCount(DgsDataFetchingEnvironment dfe) {
        return loadDeviceCounts(dfe).thenApply(OsUpdateDeviceCounts::getPendingDeviceCount);
    }

    @DgsData(parentType = "OsUpdate", field = "installedDeviceCount")
    public CompletableFuture<Integer> installedDeviceCount(DgsDataFetchingEnvironment dfe) {
        return loadDeviceCounts(dfe).thenApply(OsUpdateDeviceCounts::getInstalledDeviceCount);
    }

    @DgsData(parentType = "OsUpdate", field = "failedDeviceCount")
    public CompletableFuture<Integer> failedDeviceCount(DgsDataFetchingEnvironment dfe) {
        return loadDeviceCounts(dfe).thenApply(OsUpdateDeviceCounts::getFailedDeviceCount);
    }

    @DgsData(parentType = "OsUpdate", field = "skippedByUser")
    public CompletableFuture<UserResponse> skippedByUser(DgsDataFetchingEnvironment dfe) {
        OsUpdateResponse osUpdateResponse = dfe.getSource();
        String skippedBy = osUpdateResponse.getSkippedBy();
        if (skippedBy == null) {
            return CompletableFuture.completedFuture(null);
        }
        DataLoader<String, UserResponse> userDataLoader = dfe.getDataLoader(USER_DATA_LOADER);
        return userDataLoader.load(skippedBy);
    }

    @DgsData(parentType = "OsUpdate", field = "osProductNames")
    public CompletableFuture<List<String>> osProductNames(DgsDataFetchingEnvironment dfe) {
        DataLoader<OsUpdateDeviceCountsKey, List<String>> osProductNamesDataLoader =
                dfe.getDataLoader(OS_PRODUCT_NAMES_DATA_LOADER);
        return osProductNamesDataLoader.load(toDeviceCountsKey(dfe));
    }

    @DgsData(parentType = "OsUpdate", field = "stability")
    public CompletableFuture<OsUpdateTenantStability> stability(DgsDataFetchingEnvironment dfe) {
        OsUpdateResponse osUpdate = dfe.getSource();
        DataLoader<String, OsUpdateTenantStability> tenantStabilityDataLoader =
                dfe.getDataLoader(TENANT_STABILITY_DATA_LOADER);
        return tenantStabilityDataLoader.load(osUpdate.getIdentifier());
    }

    @DgsData(parentType = "OsUpdateOnDevice", field = "machine")
    public CompletableFuture<Machine> machine(DgsDataFetchingEnvironment dfe) {
        OsUpdateOnDeviceResponse device = dfe.getSource();
        DataLoader<String, Machine> machineDataLoader = dfe.getDataLoader(MACHINE_DATA_LOADER);
        return machineDataLoader.load(device.getMachineId());
    }

    @DgsData(parentType = "OsUpdateOnDevice", field = "stability")
    public CompletableFuture<OsUpdateStabilityResponse> deviceStability(DgsDataFetchingEnvironment dfe) {
        OsUpdateOnDeviceResponse device = dfe.getSource();
        DeviceOsUpdateStabilityKey key = DeviceOsUpdateStabilityKey.builder()
                .machineId(device.getMachineId())
                .identifier(device.getIdentifier())
                .build();
        DataLoader<DeviceOsUpdateStabilityKey, OsUpdateStabilityResponse> deviceStabilityDataLoader =
                dfe.getDataLoader(DEVICE_STABILITY_DATA_LOADER);
        return deviceStabilityDataLoader.load(key);
    }

    // Asking for several counts of one update loads them once: the loader keeps what it loaded for the request.
    private static CompletableFuture<OsUpdateDeviceCounts> loadDeviceCounts(DgsDataFetchingEnvironment dfe) {
        DataLoader<OsUpdateDeviceCountsKey, OsUpdateDeviceCounts> deviceCountsDataLoader =
                dfe.getDataLoader(DEVICE_COUNTS_DATA_LOADER);
        return deviceCountsDataLoader.load(toDeviceCountsKey(dfe));
    }

    // The update of the row within the device scope of the list it came with.
    private static OsUpdateDeviceCountsKey toDeviceCountsKey(DgsDataFetchingEnvironment dfe) {
        OsUpdateResponse osUpdate = dfe.getSource();
        OsUpdateDeviceScope osUpdateDeviceScope =
                Objects.requireNonNullElse(dfe.getLocalContext(), OsUpdateDeviceScope.EVERY_DEVICE);
        return OsUpdateDeviceCountsKey.builder()
                .osUpdateId(osUpdate.getId())
                .osUpdateDeviceScope(osUpdateDeviceScope)
                .build();
    }

    private String getCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Jwt jwt = (Jwt) authentication.getPrincipal();
        return AuthPrincipal.fromJwt(jwt).getId();
    }
}
