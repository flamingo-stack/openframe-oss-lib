package com.openframe.data.repository.installer;

import com.openframe.data.document.installer.InstallCode;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface InstallCodeRepository extends MongoRepository<InstallCode, String>, CustomInstallCodeRepository {

    @ReadPreference("primary")
    Optional<InstallCode> findByCodeHash(String codeHash);

    @ReadPreference("primary")
    Optional<InstallCode> findByLinkTokenHash(String linkTokenHash);

    @ReadPreference("primary")
    boolean existsByIdAndRevokedAtIsNull(String id);
}
