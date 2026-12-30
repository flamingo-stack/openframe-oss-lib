package com.openframe.data.repository.fleet;

import com.openframe.data.document.fleet.FleetHostSoftware;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface FleetHostSoftwareRepository extends MongoRepository<FleetHostSoftware, String> {

    List<FleetHostSoftware> findBySoftwareIdInAndHostIdIn(Collection<Long> softwareIds, Collection<Long> hostIds);
}
