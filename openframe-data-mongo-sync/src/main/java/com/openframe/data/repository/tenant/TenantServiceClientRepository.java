package com.openframe.data.repository.tenant;

import com.openframe.data.document.tenant.TenantServiceClient;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface TenantServiceClientRepository extends MongoRepository<TenantServiceClient, String> {
    Optional<TenantServiceClient> findByTenantId(String tenantId);
}
