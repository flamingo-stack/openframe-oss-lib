package com.openframe.data.repository.mdm;

import com.openframe.data.document.mdm.LockScreenMessage;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface LockScreenMessageRepository extends MongoRepository<LockScreenMessage, String> {

    Optional<LockScreenMessage> findByOrganizationId(String organizationId);
}
