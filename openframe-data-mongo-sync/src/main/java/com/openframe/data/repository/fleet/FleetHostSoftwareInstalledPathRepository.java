package com.openframe.data.repository.fleet;

import com.openframe.data.document.fleet.FleetHostSoftwareInstalledPath;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface FleetHostSoftwareInstalledPathRepository extends MongoRepository<FleetHostSoftwareInstalledPath, Long> {

    List<FleetHostSoftwareInstalledPath> findBySoftwareIdInAndHostIdIn(Collection<Long> softwareIds, Collection<Long> hostIds);

    List<FleetHostSoftwareInstalledPath> findByHostIdIn(Collection<Long> hostIds);
}
