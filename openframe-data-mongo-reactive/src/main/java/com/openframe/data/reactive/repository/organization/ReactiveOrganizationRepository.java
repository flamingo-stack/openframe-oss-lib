package com.openframe.data.reactive.repository.organization;

import com.openframe.data.document.organization.Organization;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

import java.util.Collection;

@Repository
public interface ReactiveOrganizationRepository extends ReactiveMongoRepository<Organization, String> {

    Flux<Organization> findByTenantIdAndOrganizationIdIn(String tenantId, Collection<String> organizationIds);
}
