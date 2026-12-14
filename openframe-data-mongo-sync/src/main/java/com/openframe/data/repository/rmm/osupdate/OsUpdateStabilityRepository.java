package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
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

    List<OsUpdateStability> findByTenantIdAndIdentifierIn(String tenantId, Collection<String> identifiers);

    List<OsUpdateStability> findByTenantIdAndMachineIdAndIdentifierIn(
            String tenantId, String machineId, Collection<String> identifiers);

    // The usual failure rates of the devices of one OS version, from their own logs only, the latest baseline of each
    // device once. Empty = no such device.
    // WARNING: an aggregation bypasses tenant scoping: tenantId must stay in the match.
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'osVersion': ?1, 'baseline.fromPeers': false, "
                    + "'baseline.systemDays': { '$gte': ?2 } } }",
            "{ '$sort': { 'installedAt': -1 } }",
            "{ '$group': { '_id': '$machineId', 'baseline': { '$first': '$baseline' } } }",
            "{ '$group': { '_id': null, 'blueScreensPerDay': { '$avg': '$baseline.blueScreensPerDay' }, "
                    + "'unexpectedShutdownsPerDay': { '$avg': '$baseline.unexpectedShutdownsPerDay' }, "
                    + "'appCrashesPerDay': { '$avg': '$baseline.appCrashesPerDay' } } }",
            "{ '$project': { '_id': 0 } }"
    })
    List<OsStabilityBaseline> averageOwnBaselines(String tenantId, String osVersion, double minBaselineDays);
}
