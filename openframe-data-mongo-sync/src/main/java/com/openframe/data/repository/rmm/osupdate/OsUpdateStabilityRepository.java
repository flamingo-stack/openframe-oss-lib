package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstalledTogetherCount;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityCounts;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

@Repository
public interface OsUpdateStabilityRepository extends MongoRepository<OsUpdateStability, String> {

    List<OsUpdateStability> findByTenantIdAndMachineIdAndStatusIn(
            String tenantId, String machineId, Collection<OsUpdateStabilityStatus> statuses);

    List<OsUpdateStability> findByTenantIdAndMachineIdAndInstalledAtIn(
            String tenantId, String machineId, Collection<Instant> installedAts);

    List<OsUpdateStability> findByTenantIdAndMachineIdAndUnstableNotifiedAtIsNotNullAndInstalledAtAfter(
            String tenantId, String machineId, Instant installedAfter);

    // The devices that installed one of the updates, the deleted ones too.
    // WARNING: an aggregation bypasses tenant scoping: tenantId must stay in the match.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'identifier': { '$in': ?1 } } }",
            "{ '$group': { '_id': '$machineId' } }"
    })
    List<String> findMachineIds(String tenantId, Collection<String> identifiers);

    // Each update across the tenant's devices, each device by its latest install of it. An update no device installed
    // has no entry. leftOutMachineIds: devices that are not counted.
    // WARNING: an aggregation bypasses tenant scoping: tenantId must stay in the match.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'identifier': { '$in': ?1 }, 'machineId': { '$nin': ?3 } } }",
            "{ '$sort': { 'installedAt': -1 } }",
            // The latest install of each update on each device.
            "{ '$group': { '_id': { 'identifier': '$identifier', 'machineId': '$machineId' }, "
                    + "'status': { '$first': '$status' }, 'closesAt': { '$first': '$closesAt' }, "
                    + "'score': { '$first': '$score' }, 'blueScreens': { '$first': '$afterInstall.blueScreens' }, "
                    + "'blueScreensPerDay': { '$first': '$baseline.blueScreensPerDay' }, "
                    + "'days': { '$first': '$afterInstall.days' } } }",
            // The devices of each update.
            "{ '$group': { '_id': '$_id.identifier', 'deviceCount': { '$sum': 1 }, "
                    + "'collectingDeviceCount': { '$sum': { '$cond': [ { '$and': [ "
                    + "{ '$eq': [ '$status', 'COLLECTING' ] }, "
                    + "{ '$or': [ { '$not': [ '$closesAt' ] }, { '$gt': [ '$closesAt', ?2 ] } ] } ] }, 1, 0 ] } }, "
                    + "'blueScreenDeviceCount': { '$sum': { '$cond': [ { '$gt': [ '$blueScreens', 0 ] }, 1, 0 ] } }, "
                    + "'scores': { '$push': '$score' }, "
                    + "'expectedBlueScreens': { '$push': { '$multiply': [ "
                    + "{ '$ifNull': [ '$blueScreensPerDay', 0 ] }, { '$ifNull': [ '$days', 0 ] } ] } } } }"
    })
    List<OsUpdateStabilityCounts> countLatestInstalls(String tenantId, Collection<String> identifiers, Instant now,
                                                      Collection<String> leftOutMachineIds);

    // For each update, every update installed together with it and on how many devices, by their latest install of it.
    // leftOutMachineIds: devices that are not counted.
    // WARNING: an aggregation bypasses tenant scoping: tenantId must stay in the match.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'identifier': { '$in': ?1 }, 'machineId': { '$nin': ?2 } } }",
            "{ '$sort': { 'installedAt': -1 } }",
            "{ '$group': { '_id': { 'identifier': '$identifier', 'machineId': '$machineId' }, "
                    + "'installedTogether': { '$first': '$installedTogether' } } }",
            "{ '$unwind': '$installedTogether' }",
            "{ '$group': { '_id': { 'identifier': '$_id.identifier', 'together': '$installedTogether' }, "
                    + "'deviceCount': { '$sum': 1 } } }",
            "{ '$project': { '_id': 0, 'identifier': '$_id.identifier', 'togetherIdentifier': '$_id.together', "
                    + "'deviceCount': 1 } }"
    })
    List<OsUpdateInstalledTogetherCount> countInstalledTogether(String tenantId, Collection<String> identifiers,
                                                                Collection<String> leftOutMachineIds);

    // The title of each update, from its latest install; only identifier and title are set.
    // WARNING: an aggregation bypasses tenant scoping: tenantId must stay in the match.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'identifier': { '$in': ?1 } } }",
            "{ '$sort': { 'identifier': 1, 'installedAt': -1 } }",
            "{ '$group': { '_id': '$identifier', 'title': { '$first': '$title' } } }",
            "{ '$project': { '_id': 0, 'identifier': '$_id', 'title': 1 } }"
    })
    List<OsUpdateStability> findTitles(String tenantId, Collection<String> identifiers);

    List<OsUpdateStability> findByTenantIdAndMachineIdInAndIdentifierIn(
            String tenantId, Collection<String> machineIds, Collection<String> identifiers);

    // The usual failure rates of the devices of one OS version, from their own logs only, the latest baseline of each
    // device once, over the newest `limit` installs: a few hundred devices give the same average as all of them.
    // Empty = no such device.
    // WARNING: an aggregation bypasses tenant scoping: tenantId must stay in the match.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'osVersion': ?1, 'baseline.fromPeers': false, "
                    + "'baseline.systemDays': { '$gte': ?2 } } }",
            "{ '$sort': { 'installedAt': -1 } }",
            "{ '$limit': ?3 }",
            "{ '$group': { '_id': '$machineId', 'baseline': { '$first': '$baseline' } } }",
            "{ '$group': { '_id': null, 'blueScreensPerDay': { '$avg': '$baseline.blueScreensPerDay' }, "
                    + "'unexpectedShutdownsPerDay': { '$avg': '$baseline.unexpectedShutdownsPerDay' }, "
                    + "'appCrashesPerDay': { '$avg': '$baseline.appCrashesPerDay' } } }",
            "{ '$project': { '_id': 0 } }"
    })
    List<OsStabilityBaseline> averageOwnBaselines(String tenantId, String osVersion, double minBaselineDays,
                                                  int limit);
}
