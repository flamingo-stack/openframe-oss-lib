package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import org.springframework.data.domain.Limit;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface DeviceOsStateRepository
        extends MongoRepository<DeviceOsState, String>, CustomDeviceOsStateRepository {

    Optional<DeviceOsState> findByTenantIdAndMachineId(String tenantId, String machineId);

    boolean existsByTenantIdAndMachineId(String tenantId, String machineId);

    long deleteByTenantIdAndMachineId(String tenantId, String machineId);

    List<DeviceOsState> findByTenantIdAndMachineIdIn(String tenantId, Collection<String> machineIds);

    // WARNING: loads machineId, organizationId, platform, osProductType, manageability (state and reasons),
    // osUpdatePolicyId and osUpdateInstall only, every other field is null: never save what this returns.
    @Query(fields = "{ 'machineId': 1, 'organizationId': 1, 'platform': 1, 'osProductType': 1, "
            + "'manageability.state': 1, 'manageability.reasons': 1, 'osUpdatePolicyId': 1, 'osUpdateInstall': 1 }")
    List<DeviceOsState> findByTenantIdAndPlatform(String tenantId, OsPlatform platform);

    // WARNING: loads the same fields only, as findByTenantIdAndPlatform: never save what this returns.
    @Query(fields = "{ 'machineId': 1, 'organizationId': 1, 'platform': 1, 'osProductType': 1, "
            + "'manageability.state': 1, 'manageability.reasons': 1, 'osUpdatePolicyId': 1, 'osUpdateInstall': 1 }")
    List<DeviceOsState> findByTenantIdAndPlatformAndOrganizationIdIn(String tenantId, OsPlatform platform,
                                                                     Collection<String> organizationIds);

    // WARNING: loads machineId and osUpdatePolicyId only, every other field is null: never save what this returns.
    @Query(fields = "{ 'machineId': 1, 'osUpdatePolicyId': 1 }")
    List<DeviceOsState> findByTenantIdAndOsUpdatePolicyIdIn(String tenantId, Collection<String> osUpdatePolicyIds);

    // The devices that can install OS updates only (DeviceOsState.isOsUpdateInstallable).
    // WARNING: loads machineId only, every other field but the id is null: never save what this returns.
    @Query(fields = "{ 'machineId': 1 }")
    List<DeviceOsState> findByOsUpdatePolicyIdAndOsUpdateInstallTrueOrderByIdAsc(String osUpdatePolicyId, Limit limit);

    // The devices that can install OS updates only (DeviceOsState.isOsUpdateInstallable).
    // WARNING: loads machineId only, every other field but the id is null: never save what this returns.
    @Query(fields = "{ 'machineId': 1 }")
    List<DeviceOsState> findByOsUpdatePolicyIdAndOsUpdateInstallTrueAndIdGreaterThanOrderByIdAsc(
            String osUpdatePolicyId, String afterId, Limit limit);

    long countByTenantIdAndPlatformAndManageabilityState(String tenantId, OsPlatform platform,
                                                         OsUpdateManageabilityState manageabilityState);

    long countByTenantIdAndPlatformAndManageabilityStateAndOrganizationIdIn(
            String tenantId, OsPlatform platform, OsUpdateManageabilityState manageabilityState,
            Collection<String> organizationIds);

    @Query(value = "{ 'tenantId': ?0, 'platform': ?1, 'osVersion': ?2, 'machineId': { $gt: ?3 } }",
            sort = "{ 'machineId': 1 }")
    List<DeviceOsState> findOsVersionDevicePage(String tenantId, OsPlatform platform, String osVersion,
                                                String afterMachineId, Limit limit);

    @Query(value = "{ 'tenantId': ?0, 'platform': ?1, 'osVersion': ?2, 'machineId': { $gt: ?3, $in: ?4 } }",
            sort = "{ 'machineId': 1 }")
    List<DeviceOsState> findOsVersionDevicePageOnMachines(String tenantId, OsPlatform platform, String osVersion,
                                                          String afterMachineId, Collection<String> machineIds,
                                                          Limit limit);
}
