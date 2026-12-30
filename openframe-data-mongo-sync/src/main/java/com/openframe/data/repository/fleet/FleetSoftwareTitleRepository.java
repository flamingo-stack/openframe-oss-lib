package com.openframe.data.repository.fleet;

import com.openframe.data.document.fleet.FleetSoftwareTitle;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface FleetSoftwareTitleRepository extends MongoRepository<FleetSoftwareTitle, Long> {
}
