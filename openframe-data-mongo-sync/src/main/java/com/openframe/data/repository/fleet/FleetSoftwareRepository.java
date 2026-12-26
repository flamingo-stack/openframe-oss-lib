package com.openframe.data.repository.fleet;

import com.openframe.data.document.fleet.FleetSoftware;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface FleetSoftwareRepository extends MongoRepository<FleetSoftware, Long> {

    List<FleetSoftware> findByTitleIdIn(Collection<Long> titleIds);

    List<FleetSoftware> findBySource(String source);
}
