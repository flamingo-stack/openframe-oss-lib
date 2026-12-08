package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface OsUpdateSettingsRepository extends MongoRepository<OsUpdateSettings, String> {

    Optional<OsUpdateSettings> findByTenantId(String tenantId);
}
