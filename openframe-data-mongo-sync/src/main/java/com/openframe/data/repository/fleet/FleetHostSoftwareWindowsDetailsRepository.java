package com.openframe.data.repository.fleet;

import com.openframe.data.document.fleet.FleetHostSoftwareWindowsDetails;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface FleetHostSoftwareWindowsDetailsRepository extends MongoRepository<FleetHostSoftwareWindowsDetails, String> {

    void deleteBySoftwareId(Long softwareId);
}
