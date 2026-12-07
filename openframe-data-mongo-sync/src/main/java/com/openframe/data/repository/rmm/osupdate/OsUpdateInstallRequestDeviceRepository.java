package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface OsUpdateInstallRequestDeviceRepository extends MongoRepository<OsUpdateInstallRequestDevice, String> {

    Optional<OsUpdateInstallRequestDevice> findByTenantIdAndRequestIdAndMachineId(String tenantId, String requestId,
                                                                                  String machineId);

    List<OsUpdateInstallRequestDevice> findByTenantIdAndStatusAndCreatedAtAfter(
            String tenantId, OsUpdateInstallRequestDeviceStatus status, Instant createdAt);

    List<OsUpdateInstallRequestDevice> findByTenantIdAndStatusAndMachineIdAndCreatedAtAfter(
            String tenantId, OsUpdateInstallRequestDeviceStatus status, String machineId, Instant createdAt);
}
