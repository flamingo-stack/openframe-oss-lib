package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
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

    // Only the fields the tenant summary of an update reads: a page loads every device of its updates.
    @Query(value = "{ 'tenantId': ?0, 'identifier': { '$in': ?1 } }",
            fields = "{ 'machineId': 1, 'identifier': 1, 'title': 1, 'installedAt': 1, 'installedTogether': 1, "
                    + "'status': 1, 'score': 1, 'closesAt': 1, 'baseline.blueScreensPerDay': 1, "
                    + "'afterInstall.blueScreens': 1, 'afterInstall.days': 1 }")
    List<OsUpdateStability> findSummaryFieldsByTenantIdAndIdentifierIn(String tenantId, Collection<String> identifiers);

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
