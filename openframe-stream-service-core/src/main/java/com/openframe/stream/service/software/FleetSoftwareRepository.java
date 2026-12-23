package com.openframe.stream.service.software;

import com.openframe.stream.model.fleet.FleetSoftwareTitle;
import com.openframe.stream.model.fleet.FleetSoftwareVersion;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class FleetSoftwareRepository {

    private static final String ID = "_id";

    private final MongoTemplate mongoTemplate;

    public Optional<FleetSoftwareVersion> findSoftware(Long softwareId) {
        FleetSoftwareVersion software = mongoTemplate.findById(softwareId, FleetSoftwareVersion.class);
        return Optional.ofNullable(software);
    }

    public List<FleetSoftwareVersion> findSoftware(Collection<Long> softwareIds) {
        Query query = Query.query(Criteria.where(ID).in(softwareIds));
        return mongoTemplate.find(query, FleetSoftwareVersion.class);
    }

    public Optional<FleetSoftwareTitle> findTitle(Long titleId) {
        FleetSoftwareTitle title = mongoTemplate.findById(titleId, FleetSoftwareTitle.class);
        return Optional.ofNullable(title);
    }

    public void save(FleetSoftwareVersion software) {
        mongoTemplate.save(software);
    }

    public void save(FleetSoftwareTitle title) {
        mongoTemplate.save(title);
    }

    public void delete(FleetSoftwareVersion software) {
        mongoTemplate.remove(software);
    }

    public void delete(FleetSoftwareTitle title) {
        mongoTemplate.remove(title);
    }
}
