package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.data.mongodb.repository.Update;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Finds delivery status for Windows profiles within a workspace. */
@Repository
public interface WindowsProfileDeviceStatusRepository extends MongoRepository<WindowsProfileDeviceStatus, String> {

    String PRIMARY_READ_PREFERENCE = "primary";

    @ReadPreference(PRIMARY_READ_PREFERENCE)
    @Query("{'_id': ?0, 'tenantId': ?1}")
    Optional<WindowsProfileDeviceStatus> findForProjection(String id, String tenantId);

    List<WindowsProfileDeviceStatus> findByTenantIdAndProfileUuidAndRemovedFalse(String tenantId, String profileUuid);

    List<WindowsProfileDeviceStatus> findByTenantIdAndMachineIdAndRemovedFalse(String tenantId, String machineId);

    long deleteByTenantIdAndMachineId(String tenantId, String machineId);

    @ReadPreference(PRIMARY_READ_PREFERENCE)
    Optional<WindowsProfileDeviceStatus> findByTenantIdAndProfileUuidAndMachineIdAndRemovedFalse(
            String tenantId, String profileUuid, String machineId);

    @ReadPreference(PRIMARY_READ_PREFERENCE)
    @Query(fields = "{'_id': 1, 'fleetHostId': 1, 'version': 1}")
    List<StatusRepairCandidate> findByTenantIdAndProfileUuidAndRemovedFalseAndStatusIn(
            String tenantId, String profileUuid, Collection<WindowsProfileStatus> statuses);

    @Query("{'_id': ?0, 'tenantId': ?1, 'profileUuid': ?2, 'version': ?3, 'removed': false}")
    @Update("{'$set': {'status': ?4}, '$unset': {'detail': ''}, '$inc': {'version': 1}}")
    long updateStatusAndClearDetailIfUnchanged(String id, String tenantId, String profileUuid, long version,
                                               WindowsProfileStatus status);

    List<WindowsProfileDeviceStatus> findByTenantIdAndProfileUuidAndRemovedFalseAndStatusInOrderByStatusAscMachineIdAsc(
            String tenantId, String profileUuid, Collection<WindowsProfileStatus> statuses, Pageable pageable);

    long countByTenantIdAndProfileUuidAndRemovedFalseAndStatus(
            String tenantId, String profileUuid, WindowsProfileStatus status);

    /** Captures the status row identity and version before consulting Fleet. */
    record StatusRepairCandidate(String id, long fleetHostId, Long version) {
    }
}
