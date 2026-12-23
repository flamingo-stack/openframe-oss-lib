package com.openframe.data.repository.mdm;

import com.openframe.data.document.mdm.MdmDeviceEventEntry;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface MdmDeviceEventRepository extends MongoRepository<MdmDeviceEventEntry, String> {

    List<MdmDeviceEventEntry> findByMachineId(String machineId, Pageable page);

    Optional<MdmDeviceEventEntry> findByIdAndMachineId(String id, String machineId);

    @Query("{ 'machineId': ?0, '$or': [ { 'at': { '$lt': ?1 } }, { 'at': ?1, '_id': { '$lt': ?2 } } ] }")
    List<MdmDeviceEventEntry> findByMachineIdBefore(String machineId, Instant at, String id, Pageable page);

    long deleteByTenantIdAndMachineId(String tenantId, String machineId);
}
