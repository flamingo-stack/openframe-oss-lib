package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import org.springframework.data.domain.Limit;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface OsUpdateOnDeviceRepository
        extends MongoRepository<OsUpdateOnDevice, String>, CustomOsUpdateOnDeviceRepository {

    List<OsUpdateOnDevice> findByTenantIdAndMachineId(String tenantId, String machineId);

    Optional<OsUpdateOnDevice> findByMachineIdAndIdentifier(String machineId, String identifier);

    // The updates still pending on the device first, the latest reported first, then the ones only installed,
    // the latest installed first: a null sorts last in a descending order.
    List<OsUpdateOnDevice> findByTenantIdAndMachineIdOrderByPendingSinceDescInstalledAtDescIdentifierAsc(
            String tenantId, String machineId);

    List<OsUpdateOnDevice> findByMachineIdAndStatusIn(String machineId, Collection<OsUpdateOnDeviceStatus> statuses);

    List<OsUpdateOnDevice> findByMachineIdInAndStatus(Collection<String> machineIds, OsUpdateOnDeviceStatus status);

    List<OsUpdateOnDevice> findByPlatformAndIdentifierAndStatusIn(OsPlatform platform, String identifier,
                                                                  Collection<OsUpdateOnDeviceStatus> statuses);

    List<OsUpdateOnDevice> findByStatusAndInstallingSinceBeforeOrderByIdAsc(OsUpdateOnDeviceStatus status,
                                                                            Instant installingSince, Limit limit);

    List<OsUpdateOnDevice> findByStatusAndInstallingSinceBeforeAndIdGreaterThanOrderByIdAsc(
            OsUpdateOnDeviceStatus status, Instant installingSince, String afterId, Limit limit);

    long deleteByTenantIdAndMachineId(String tenantId, String machineId);

    // tenantId stays the last parameter of every @Aggregation here: saas-lib's TenantRepositoryArchitectureTest
    // fails its build otherwise.

    // A device has one row per update, so the rows of an identifier are its devices. A status no device of an
    // update has is absent.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?2, 'platform': ?0, 'identifier': { '$in': ?1 } } }",
            "{ '$group': { '_id': { 'identifier': '$identifier', 'status': '$status' }, 'deviceCount': { '$sum': 1 } } }",
            "{ '$project': { '_id': 0, 'identifier': '$_id.identifier', 'status': '$_id.status', 'deviceCount': 1 } }"})
    List<OsUpdateOnDeviceStatusCount> countDevicesByIdentifierAndStatus(OsPlatform platform,
                                                                     Collection<String> identifiers, String tenantId);

    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?3, 'platform': ?0, 'identifier': { '$in': ?1 }, 'organizationId': { '$in': ?2 } } }",
            "{ '$group': { '_id': { 'identifier': '$identifier', 'status': '$status' }, 'deviceCount': { '$sum': 1 } } }",
            "{ '$project': { '_id': 0, 'identifier': '$_id.identifier', 'status': '$_id.status', 'deviceCount': 1 } }"})
    List<OsUpdateOnDeviceStatusCount> countDevicesByIdentifierAndStatusInOrganizations(
            OsPlatform platform, Collection<String> identifiers, Collection<String> organizationIds, String tenantId);

    // The product names the devices of each identifier reported, e.g. "Windows 11 Pro". A device that reported none
    // adds nothing; an identifier none of whose devices reported one is absent.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?2, 'platform': ?0, 'identifier': { '$in': ?1 } } }",
            "{ '$lookup': { 'from': 'device_os_states', 'let': { 'machineId': '$machineId' }, 'pipeline': ["
                    + " { '$match': { 'tenantId': ?2, '$expr': { '$eq': ['$machineId', '$$machineId'] } } },"
                    + " { '$project': { '_id': 0, 'osProductName': 1 } } ], 'as': 'deviceOsStates' } }",
            "{ '$unwind': '$deviceOsStates' }",
            "{ '$match': { 'deviceOsStates.osProductName': { '$nin': [null, ''] } } }",
            "{ '$group': { '_id': '$identifier', 'osProductNames': { '$addToSet': '$deviceOsStates.osProductName' } } }"})
    List<OsUpdateProductNamesOfIdentifier> findProductNamesByIdentifier(OsPlatform platform,
                                                                        Collection<String> identifiers, String tenantId);

    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?3, 'platform': ?0, 'identifier': { '$in': ?1 }, 'organizationId': { '$in': ?2 } } }",
            "{ '$lookup': { 'from': 'device_os_states', 'let': { 'machineId': '$machineId' }, 'pipeline': ["
                    + " { '$match': { 'tenantId': ?3, '$expr': { '$eq': ['$machineId', '$$machineId'] } } },"
                    + " { '$project': { '_id': 0, 'osProductName': 1 } } ], 'as': 'deviceOsStates' } }",
            "{ '$unwind': '$deviceOsStates' }",
            "{ '$match': { 'deviceOsStates.osProductName': { '$nin': [null, ''] } } }",
            "{ '$group': { '_id': '$identifier', 'osProductNames': { '$addToSet': '$deviceOsStates.osProductName' } } }"})
    List<OsUpdateProductNamesOfIdentifier> findProductNamesByIdentifierInOrganizations(
            OsPlatform platform, Collection<String> identifiers, Collection<String> organizationIds, String tenantId);

    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?1, 'organizationId': { '$in': ?0 } } }",
            "{ '$group': { '_id': '$platform', 'identifiers': { '$addToSet': '$identifier' } } }"})
    List<OsUpdateIdentifiersOfPlatform> findIdentifiersByPlatformInOrganizations(Collection<String> organizationIds,
                                                                                String tenantId);

    // One row per device that has an update in these statuses, with the identifiers of those updates: the whole
    // tenant is read as its devices, not as their updates. statusNames: OsUpdateOnDeviceStatus names.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?1, 'status': { '$in': ?0 } } }",
            "{ '$group': { '_id': '$machineId', 'platform': { '$first': '$platform' }, "
                    + "'identifiers': { '$addToSet': '$identifier' } } }"})
    List<OsUpdateIdentifiersOfMachine> findIdentifiersByMachineInStatuses(Collection<String> statusNames,
                                                                          String tenantId);

    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?2, 'status': { '$in': ?0 }, 'organizationId': { '$in': ?1 } } }",
            "{ '$group': { '_id': '$machineId', 'platform': { '$first': '$platform' }, "
                    + "'identifiers': { '$addToSet': '$identifier' } } }"})
    List<OsUpdateIdentifiersOfMachine> findIdentifiersByMachineInStatusesInOrganizations(
            Collection<String> statusNames, Collection<String> organizationIds, String tenantId);
}
