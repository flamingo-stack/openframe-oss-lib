package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateDevice;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface OsUpdateDeviceRepository
        extends MongoRepository<OsUpdateDevice, String>, CustomOsUpdateDeviceRepository {

    List<OsUpdateDevice> findByTenantIdAndMachineId(String tenantId, String machineId);

    long deleteByTenantIdAndMachineId(String tenantId, String machineId);

    // A device has one row per update, so the rows of an identifier are its devices. A status no device of an
    // update has is absent.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'platform': ?1, 'identifier': { '$in': ?2 } } }",
            "{ '$group': { '_id': { 'identifier': '$identifier', 'status': '$status' }, 'deviceCount': { '$sum': 1 } } }",
            "{ '$project': { '_id': 0, 'identifier': '$_id.identifier', 'status': '$_id.status', 'deviceCount': 1 } }"})
    List<OsUpdateDeviceStatusCount> countDevicesByIdentifierAndStatus(String tenantId, OsPlatform platform,
                                                                     Collection<String> identifiers);

    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'platform': ?1, 'identifier': { '$in': ?2 }, 'organizationId': { '$in': ?3 } } }",
            "{ '$group': { '_id': { 'identifier': '$identifier', 'status': '$status' }, 'deviceCount': { '$sum': 1 } } }",
            "{ '$project': { '_id': 0, 'identifier': '$_id.identifier', 'status': '$_id.status', 'deviceCount': 1 } }"})
    List<OsUpdateDeviceStatusCount> countDevicesByIdentifierAndStatusInOrganizations(
            String tenantId, OsPlatform platform, Collection<String> identifiers, Collection<String> organizationIds);

    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'organizationId': { '$in': ?1 } } }",
            "{ '$group': { '_id': '$platform', 'identifiers': { '$addToSet': '$identifier' } } }"})
    List<OsUpdateIdentifiersOfPlatform> findIdentifiersByPlatformInOrganizations(String tenantId,
                                                                                Collection<String> organizationIds);
}
