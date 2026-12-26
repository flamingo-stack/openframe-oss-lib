package com.openframe.data.repository.fleet;

import com.openframe.data.document.fleet.FleetHostSoftwarePath;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface FleetHostSoftwarePathRepository extends MongoRepository<FleetHostSoftwarePath, Long> {

    List<FleetHostSoftwarePath> findBySoftwareIdInAndHostIdIn(Collection<Long> softwareIds, Collection<Long> hostIds);

    List<FleetHostSoftwarePath> findByHostIdIn(Collection<Long> hostIds);
}
