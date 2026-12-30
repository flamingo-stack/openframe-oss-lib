package com.openframe.data.reactive.repository.access;

import com.openframe.data.document.access.Role;
import org.springframework.data.repository.Repository;
import reactor.core.publisher.Mono;

/**
 * A tenant's stored roles, read by the gateway. Every method names the tenant and none of the tenant-less
 * {@code ReactiveMongoRepository} methods is exposed, as in the servlet {@code RoleRepository}.
 */
@org.springframework.stereotype.Repository
public interface ReactiveRoleRepository extends Repository<Role, String> {

    /** The role with this id in this tenant. */
    Mono<Role> findByTenantIdAndId(String tenantId, String id);

    /** The tenant's edited copy of a built-in role ({@code TECHNICIAN}, {@code READ_ONLY}), if it has one. */
    Mono<Role> findByTenantIdAndOverrides(String tenantId, String builtInRoleId);
}
