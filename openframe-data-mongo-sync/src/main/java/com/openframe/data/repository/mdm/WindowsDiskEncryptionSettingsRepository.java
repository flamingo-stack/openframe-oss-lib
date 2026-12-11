package com.openframe.data.repository.mdm;

import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface WindowsDiskEncryptionSettingsRepository extends MongoRepository<WindowsDiskEncryptionSettings, String> {

    Optional<WindowsDiskEncryptionSettings> findFirstBy();
}
