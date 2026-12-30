package com.openframe.gateway.audit;

import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.Set;

public interface ActiveRemoteSessionLookup {

    Mono<Map<String, String>> sessionIdByMachineId(String tenantId, Set<String> machineIds);
}
