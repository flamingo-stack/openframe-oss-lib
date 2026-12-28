package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import org.springframework.data.domain.Limit;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface OsUpdateInstallRequestDeviceRepository extends MongoRepository<OsUpdateInstallRequestDevice, String> {

    List<OsUpdateInstallRequestDevice> findByStatusOrderByIdAsc(OsUpdateInstallRequestDeviceStatus status,
                                                                Limit limit);

    List<OsUpdateInstallRequestDevice> findByStatusAndIdGreaterThanOrderByIdAsc(
            OsUpdateInstallRequestDeviceStatus status, String afterId, Limit limit);

    List<OsUpdateInstallRequestDevice> findByStatusAndCreatedAtAfter(OsUpdateInstallRequestDeviceStatus status,
                                                                     Instant createdAt);

    Optional<OsUpdateInstallRequestDevice> findByRequestIdAndMachineId(String requestId, String machineId);

    List<OsUpdateInstallRequestDevice> findByStatusAndMachineIdAndCreatedAtAfter(
            OsUpdateInstallRequestDeviceStatus status, String machineId, Instant createdAt);

    List<OsUpdateInstallRequestDevice> findByStatusAndMachineIdIn(OsUpdateInstallRequestDeviceStatus status,
                                                                  Collection<String> machineIds);

    List<OsUpdateInstallRequestDevice> findByStatusAndIdentifiersIn(OsUpdateInstallRequestDeviceStatus status,
                                                                    Collection<String> identifiers);

    List<OsUpdateInstallRequestDevice> findByStatusAndMachineIdInAndCreatedAtAfter(
            OsUpdateInstallRequestDeviceStatus status, Collection<String> machineIds, Instant createdAt);
}
