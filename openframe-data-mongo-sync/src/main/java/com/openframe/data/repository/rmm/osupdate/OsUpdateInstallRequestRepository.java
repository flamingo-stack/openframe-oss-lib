package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequest;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface OsUpdateInstallRequestRepository extends MongoRepository<OsUpdateInstallRequest, String> {
}
