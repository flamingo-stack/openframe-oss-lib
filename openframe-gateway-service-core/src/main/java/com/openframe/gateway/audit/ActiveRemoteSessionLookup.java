package com.openframe.gateway.audit;

import reactor.core.publisher.Mono;

public interface ActiveRemoteSessionLookup {

    Mono<String> findId(String tenantId, String machineId);
}
