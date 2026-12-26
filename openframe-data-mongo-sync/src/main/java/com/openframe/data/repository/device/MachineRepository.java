package com.openframe.data.repository.device;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceType;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.device.model.MachineOrganizationView;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Stores registered devices and provides their enrollment and lifecycle lookups. */
@Repository
public interface MachineRepository extends MongoRepository<Machine, String>, CustomMachineRepository{
    Optional<Machine> findByMachineId(String machineId);

    @ReadPreference("primary")
    Optional<Machine> findOnPrimaryByMachineId(String machineId);

    // primary on purpose: registration checks the machine milliseconds after it saved it
    @ReadPreference("primary")
    boolean existsByMachineId(String machineId);

    List<Machine> findByHostnameContainingIgnoreCase(String hostname);

    List<Machine> findByTypeAndHostnameContainingIgnoreCase(DeviceType deviceType, String hostname);

    List<Machine> findByType(DeviceType deviceType);

    List<Machine> findByMachineIdIn(Collection<String> machineIds);

    List<Machine> findByTenantIdAndMachineIdIn(String tenantId, Collection<String> machineIds);

    @ReadPreference("primary")
    List<Machine> findOnPrimaryByTenantIdAndMachineIdIn(String tenantId, Collection<String> machineIds);

    Page<Machine> findByTenantIdAndMachineIdIn(String tenantId, Collection<String> machineIds, Pageable pageable);

    Page<Machine> findByTenantIdAndMachineIdInAndHostnameContainingIgnoreCase(
            String tenantId, Collection<String> machineIds, String hostname, Pageable pageable);

    List<Machine> findByTenantIdAndOsUuidIn(String tenantId, Collection<String> osUuids);

    List<Machine> findByTenantIdAndSerialNumberIn(String tenantId, Collection<String> serialNumbers);

    List<Machine> findByTenantIdAndHostnameIn(String tenantId, Collection<String> hostnames);

    Optional<Machine> findByTenantIdAndMachineId(String tenantId, String machineId);

    @Query(fields = "{ 'mdmEnrollment': 1 }")
    Optional<Machine> findMdmEnrollmentByTenantIdAndMachineId(String tenantId, String machineId);

    @ReadPreference("primary")
    boolean existsByTenantIdAndMachineIdAndWipeState(String tenantId, String machineId, DeviceWipeState wipeState);

    @ReadPreference("primary")
    Optional<Machine> findOnPrimaryByTenantIdAndMachineId(String tenantId, String machineId);

    @ReadPreference("primary")
    List<MachineOrganizationView> findByTenantIdAndOrganizationIdInAndOsTypeAndStatusIn(
            String tenantId, Collection<String> organizationIds, OsType osType, Collection<DeviceStatus> statuses);

    List<Machine> findByMachineIdInAndStatus(Collection<String> machineIds, DeviceStatus status);

    List<Machine> findByMachineIdInAndTelemetryStatus(Collection<String> machineIds, TelemetryStatus telemetryStatus);

    long countByMachineIdInAndTelemetryStatus(Collection<String> machineIds, TelemetryStatus telemetryStatus);

    List<Machine> findByMachineIdInAndStatusIn(Collection<String> machineIds, Collection<DeviceStatus> statuses);

    List<MachineIdView> findMachineIdsByMachineIdInAndStatusIn(Collection<String> machineIds,
                                                               Collection<DeviceStatus> statuses);

    List<MachineIdView> findMachineIdsByMachineIdInAndStatusNotIn(Collection<String> machineIds,
                                                                  Collection<DeviceStatus> statuses);

    List<Machine> findByMachineIdInAndStatusInAndTelemetryStatus(Collection<String> machineIds,
                                                                 Collection<DeviceStatus> statuses,
                                                                 TelemetryStatus telemetryStatus);

    List<Machine> findByStatusIn(Collection<DeviceStatus> statuses);

    List<Machine> findByStatusInAndIdGreaterThanOrderByIdAsc(Collection<DeviceStatus> statuses, String id, Limit limit);

    long countByStatusIn(Collection<DeviceStatus> statuses);

    long countByStatusInAndTelemetryStatus(Collection<DeviceStatus> statuses, TelemetryStatus telemetryStatus);

    // A device from before pendingSince existed is PENDING since its registration
    @Query("{ 'status': 'PENDING', '$or': [ { 'pendingSince': { '$lt': ?0 } }, { 'pendingSince': null, 'registeredAt': { '$lt': ?0 } } ] }")
    List<Machine> findPendingSinceBefore(Instant before);

    List<Machine> findByTelemetryStatusAndLastSeenBefore(TelemetryStatus telemetryStatus, Instant lastSeenBefore);

    List<Machine> findByStatusAndRegisteredAtBeforeAndStuckNotifiedAtIsNull(DeviceStatus status, Instant before);

    boolean existsByOrganizationId(String organizationId);

    boolean existsByOrganizationIdAndStatusNotIn(String organizationId, Collection<DeviceStatus> statuses);

    // Only the names of a reconcile batch's machines, across tenants; only the shared stream calls it.
    @Query(fields = "{ 'tenantId': 1, 'machineId': 1, 'hostname': 1, 'nickname': 1 }")
    List<Machine> findByTenantIdInAndMachineIdIn(Collection<String> tenantIds, Collection<String> machineIds);

    // An insight check's devices inside one customer or a set of machines: counts and bare machine ids only.
    long countByStatusInAndOsTypeInAndOrganizationId(Collection<DeviceStatus> statuses, Collection<OsType> osTypes,
                                                     String organizationId);

    long countByStatusInAndOsTypeInAndMachineIdIn(Collection<DeviceStatus> statuses, Collection<OsType> osTypes,
                                                  Collection<String> machineIds);

    List<MachineIdView> findByStatusInAndOsTypeInAndOrganizationId(Collection<DeviceStatus> statuses,
                                                                   Collection<OsType> osTypes, String organizationId);

    List<MachineIdView> findByStatusInAndOsTypeInAndMachineIdIn(Collection<DeviceStatus> statuses,
                                                                Collection<OsType> osTypes, Collection<String> machineIds);

    List<MachineIdView> findByStatusInAndOsTypeAndOrganizationIdIn(Collection<DeviceStatus> statuses, OsType osType,
                                                                  Collection<String> organizationIds);
}
