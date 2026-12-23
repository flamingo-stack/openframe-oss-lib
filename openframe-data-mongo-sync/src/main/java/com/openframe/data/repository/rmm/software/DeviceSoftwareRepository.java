package com.openframe.data.repository.rmm.software;

import com.openframe.data.document.rmm.software.DeviceSoftware;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.Update;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface DeviceSoftwareRepository extends MongoRepository<DeviceSoftware, String>, CustomDeviceSoftwareRepository {

    Optional<DeviceSoftware> findByTenantIdAndMachineIdAndSoftwareTitleId(
            String tenantId, String machineId, Long softwareTitleId);

    List<DeviceSoftware> findByTenantIdAndMachineId(String tenantId, String machineId);

    List<DeviceSoftware> findByTenantIdAndSoftwareTitleIdAndMachineConnectedTrueOrderByMachineIdAsc(
            String tenantId, Long softwareTitleId);

    List<DeviceSoftware> findByTenantIdAndSoftwareTitleIdInAndMachineConnectedTrue(
            String tenantId, Collection<Long> softwareTitleIds);

    List<DeviceSoftware> findByTenantIdAndSoftwareTitleIdAndMachineIdIn(
            String tenantId, Long softwareTitleId, List<String> machineIds);

    List<DeviceSoftware> findByTenantIdAndMachineIdInAndSource(
            String tenantId, Collection<String> machineIds, String source);

    boolean existsByTenantIdAndMachineIdAndInstalledVersionsNotNull(String tenantId, String machineId);

    Optional<DeviceSoftware> findFirstByTenantIdAndMachineIdAndInstalledVersionsSoftwareId(
            String tenantId, String machineId, Long softwareId);

    List<DeviceSoftware> findByInstalledVersionsSoftwareId(Long softwareId);

    @Query("{ 'softwareTitleId': ?0 }")
    @Update("{ '$set': { 'name': ?1, 'upgradeCode': ?2, 'updatedAt': ?3 } }")
    long updateNameAndUpgradeCodeBySoftwareTitleId(Long softwareTitleId, String name, String upgradeCode, Instant updatedAt);

    long deleteByTenantIdAndMachineId(String tenantId, String machineId);

    @Query("{ 'tenantId': ?0, 'machineId': ?1, 'machineConnected': { '$ne': ?2 } }")
    @Update("{ '$set': { 'machineConnected': ?2 } }")
    long setMachineConnectedByTenantIdAndMachineId(String tenantId, String machineId, boolean connected);
}
