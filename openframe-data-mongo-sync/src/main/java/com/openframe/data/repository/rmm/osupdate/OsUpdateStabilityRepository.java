package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilitySummary;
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

    // The summary of each update across the tenant's devices, each device by its latest install of it. An update no
    // device installed has no entry. Grouped here, not in the service: a page of updates covers every device.
    // WARNING: an aggregation bypasses tenant scoping: tenantId must stay in the match.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'identifier': { '$in': ?1 } } }",
            // The latest install of each update on each device.
            "{ '$sort': { 'installedAt': -1 } }",
            "{ '$group': { '_id': { 'identifier': '$identifier', 'machineId': '$machineId' }, "
                    + "'install': { '$first': '$$ROOT' } } }",
            // Each device as 0/1 flags to sum, and its chance of a blue screen at its usual rate:
            // 1 - e^(-rate × days).
            "{ '$project': { '_id': 0, 'identifier': '$_id.identifier', 'title': '$install.title', "
                    + "'score': '$install.score', "
                    + "'installedTogether': { '$setUnion': [ { '$ifNull': [ '$install.installedTogether', [] ] } ] }, "
                    + "'rated': { '$cond': [ { '$isNumber': '$install.score' }, 1, 0 ] }, "
                    + "'worse': { '$cond': [ { '$and': [ { '$isNumber': '$install.score' }, "
                    + "{ '$lt': [ '$install.score', ?2 ] } ] }, 1, 0 ] }, "
                    + "'blueScreen': { '$cond': [ { '$gt': [ '$install.afterInstall.blueScreens', 0 ] }, 1, 0 ] }, "
                    + "'expectedBlueScreen': { '$subtract': [ 1, { '$exp': { '$multiply': [ -1, "
                    + "{ '$ifNull': [ '$install.baseline.blueScreensPerDay', 0 ] }, "
                    + "{ '$ifNull': [ '$install.afterInstall.days', 0 ] } ] } } ] }, "
                    + "'collecting': { '$cond': [ { '$and': [ { '$eq': [ '$install.status', 'COLLECTING' ] }, "
                    + "{ '$or': [ { '$not': [ '$install.closesAt' ] }, { '$gt': [ '$install.closesAt', ?3 ] } ] } ] }, "
                    + "1, 0 ] } } }",
            // The devices of each update summed up.
            "{ '$group': { '_id': '$identifier', 'title': { '$max': '$title' }, "
                    + "'collectingDeviceCount': { '$sum': '$collecting' }, 'scores': { '$push': '$score' }, "
                    + "'deviceCount': { '$sum': 1 }, 'ratedDeviceCount': { '$sum': '$rated' }, "
                    + "'worseDeviceCount': { '$sum': '$worse' }, 'blueScreenDeviceCount': { '$sum': '$blueScreen' }, "
                    + "'expectedBlueScreenDeviceCount': { '$sum': '$expectedBlueScreen' }, "
                    + "'deviceFlags': { '$push': { 'installedTogether': '$installedTogether', 'rated': '$rated', "
                    + "'worse': '$worse', 'blueScreen': '$blueScreen', "
                    + "'expectedBlueScreen': '$expectedBlueScreen' } } } }",
            "{ '$set': { 'scores': { '$sortArray': { "
                    + "'input': { '$filter': { 'input': '$scores', 'cond': { '$isNumber': '$$this' } } }, "
                    + "'sortBy': 1 } } } }",
            "{ '$project': { 'title': 1, 'collectingDeviceCount': 1, "
                    + "'devices': { 'deviceCount': '$deviceCount', 'ratedDeviceCount': '$ratedDeviceCount', "
                    + "'worseDeviceCount': '$worseDeviceCount', 'blueScreenDeviceCount': '$blueScreenDeviceCount', "
                    + "'expectedBlueScreenDeviceCount': '$expectedBlueScreenDeviceCount' }, "
                    // The middle score, or the average of the middle two.
                    + "'medianScore': { '$let': { "
                    + "'vars': { 'count': { '$size': '$scores' }, "
                    + "'middle': { '$toInt': { '$floor': { '$divide': [ { '$size': '$scores' }, 2 ] } } } }, "
                    + "'in': { '$switch': { 'branches': [ "
                    + "{ 'case': { '$eq': [ '$$count', 0 ] }, 'then': null }, "
                    + "{ 'case': { '$eq': [ { '$mod': [ '$$count', 2 ] }, 1 ] }, "
                    + "'then': { '$arrayElemAt': [ '$scores', '$$middle' ] } } ], "
                    + "'default': { '$avg': [ { '$arrayElemAt': [ '$scores', { '$subtract': [ '$$middle', 1 ] } ] }, "
                    + "{ '$arrayElemAt': [ '$scores', '$$middle' ] } ] } } } } }, "
                    // For every update installed together on at least one device: the same sums over those devices.
                    + "'installedTogether': { '$map': { "
                    + "'input': { '$reduce': { 'input': '$deviceFlags.installedTogether', 'initialValue': [], "
                    + "'in': { '$setUnion': [ '$$value', '$$this' ] } } }, "
                    + "'as': 'together', "
                    + "'in': { '$let': { 'vars': { 'withTogether': { '$filter': { 'input': '$deviceFlags', "
                    + "'cond': { '$in': [ '$$together', '$$this.installedTogether' ] } } } }, "
                    + "'in': { 'identifier': '$$together', 'devices': { "
                    + "'deviceCount': { '$size': '$$withTogether' }, "
                    + "'ratedDeviceCount': { '$sum': '$$withTogether.rated' }, "
                    + "'worseDeviceCount': { '$sum': '$$withTogether.worse' }, "
                    + "'blueScreenDeviceCount': { '$sum': '$$withTogether.blueScreen' }, "
                    + "'expectedBlueScreenDeviceCount': { '$sum': '$$withTogether.expectedBlueScreen' } } } } } } } } }"
    })
    List<OsUpdateStabilitySummary> summarize(String tenantId, Collection<String> identifiers, double worseThanScore,
                                             Instant now);

    List<OsUpdateStability> findByTenantIdAndMachineIdAndIdentifierIn(
            String tenantId, String machineId, Collection<String> identifiers);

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
