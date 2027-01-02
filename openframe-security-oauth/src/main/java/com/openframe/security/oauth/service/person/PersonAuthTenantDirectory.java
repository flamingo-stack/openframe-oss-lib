package com.openframe.security.oauth.service.person;

import reactor.core.publisher.Mono;

public interface PersonAuthTenantDirectory {

    Mono<PersonAuthTenant> findByHost(String host);
}
