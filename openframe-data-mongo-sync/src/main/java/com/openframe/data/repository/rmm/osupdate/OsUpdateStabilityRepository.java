package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
import com.openframe.data.document.rmm.osupdate.OsUpdateDeviceInstalls;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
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

    // Each update with the latest install of it on each of the tenant's devices. An update no device installed has no
    // entry.
    // WARNING: an aggregation bypasses tenant scoping: tenantId must stay in the match.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'identifier': { '$in': ?1 } } }",
            "{ '$sort': { 'installedAt': -1 } }",
            // The latest install of each update on each device.
            "{ '$group': { '_id': { 'identifier': '$identifier', 'machineId': '$machineId' }, "
                    + "'install': { '$first': '$$ROOT' } } }",
            // The devices of each update.
            "{ '$group': { '_id': '$_id.identifier', 'title': { '$max': '$install.title' }, 'devices': { '$push': { "
                    + "'machineId': '$install.machineId', 'installedTogether': '$install.installedTogether', "
                    + "'status': '$install.status', 'score': '$install.score', 'closesAt': '$install.closesAt', "
                    + "'baseline': '$install.baseline', 'afterInstall': '$install.afterInstall' } } } }"
    })
    List<OsUpdateDeviceInstalls> findLatestInstallsByIdentifier(String tenantId, Collection<String> identifiers);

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
