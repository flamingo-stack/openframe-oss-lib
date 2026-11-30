package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
// WARNING: the aggregations write the operation and result enum names out; a renamed constant matches nothing
public interface DeviceOsUpdateHistoryRepository
        extends MongoRepository<DeviceOsUpdateHistoryEntry, String>, CustomDeviceOsUpdateHistoryRepository {

    List<DeviceOsUpdateHistoryEntry> findByTenantIdAndMachineIdAndEntryKeyIn(
            String tenantId, String machineId, Collection<String> entryKeys);

    long deleteByTenantIdAndMachineId(String tenantId, String machineId);

    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?1, 'identifier': { '$in': ?0 }, 'operation': 'INSTALL', 'result': { '$in': ['SUCCEEDED', 'SUCCEEDED_WITH_ERRORS'] } } }",
            "{ '$group': { '_id': { 'identifier': '$identifier', 'machineId': '$machineId' } } }",
            "{ '$group': { '_id': '$_id.identifier', 'deviceCount': { '$sum': 1 } } }"})
    List<OsUpdateDeviceCount> countInstalledDevicesByIdentifier(Collection<String> identifiers, String tenantId);

    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?2, 'identifier': { '$in': ?0 }, 'machineId': { '$in': ?1 }, 'operation': 'INSTALL', 'result': { '$in': ['SUCCEEDED', 'SUCCEEDED_WITH_ERRORS'] } } }",
            "{ '$group': { '_id': { 'identifier': '$identifier', 'machineId': '$machineId' } } }",
            "{ '$group': { '_id': '$_id.identifier', 'deviceCount': { '$sum': 1 } } }"})
    List<OsUpdateDeviceCount> countInstalledDevicesByIdentifierOnMachines(Collection<String> identifiers,
                                                                          Collection<String> machineIds,
                                                                          String tenantId);

    // A device whose latest install of the update failed or was aborted: no other result came after it.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?1, 'identifier': { '$in': ?0 }, 'operation': 'INSTALL' } }",
            "{ '$group': { '_id': { 'identifier': '$identifier', 'machineId': '$machineId' }, "
                    + "'lastFailedAt': { '$max': { '$cond': [ { '$in': ['$result', ['FAILED', 'ABORTED']] }, '$installedAt', null ] } }, "
                    + "'lastOtherAt': { '$max': { '$cond': [ { '$in': ['$result', ['FAILED', 'ABORTED']] }, null, '$installedAt' ] } } } }",
            "{ '$match': { '$expr': { '$gt': ['$lastFailedAt', '$lastOtherAt'] } } }",
            "{ '$project': { '_id': 0, 'identifier': '$_id.identifier', 'machineId': '$_id.machineId' } }"})
    List<FailedOsUpdateInstall> findFailedInstalls(Collection<String> identifiers, String tenantId);

    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?2, 'identifier': { '$in': ?0 }, 'machineId': { '$in': ?1 }, 'operation': 'INSTALL' } }",
            "{ '$group': { '_id': { 'identifier': '$identifier', 'machineId': '$machineId' }, "
                    + "'lastFailedAt': { '$max': { '$cond': [ { '$in': ['$result', ['FAILED', 'ABORTED']] }, '$installedAt', null ] } }, "
                    + "'lastOtherAt': { '$max': { '$cond': [ { '$in': ['$result', ['FAILED', 'ABORTED']] }, null, '$installedAt' ] } } } }",
            "{ '$match': { '$expr': { '$gt': ['$lastFailedAt', '$lastOtherAt'] } } }",
            "{ '$project': { '_id': 0, 'identifier': '$_id.identifier', 'machineId': '$_id.machineId' } }"})
    List<FailedOsUpdateInstall> findFailedInstallsOnMachines(Collection<String> identifiers,
                                                             Collection<String> machineIds, String tenantId);

    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?1, 'machineId': { '$in': ?0 }, 'operation': 'INSTALL', 'result': { '$in': ['SUCCEEDED', 'SUCCEEDED_WITH_ERRORS'] } } }",
            "{ '$group': { '_id': '$identifier' } }"})
    List<String> findInstalledIdentifiersOnMachines(Collection<String> machineIds, String tenantId);
}
