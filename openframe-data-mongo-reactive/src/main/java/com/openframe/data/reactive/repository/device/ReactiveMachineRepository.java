package com.openframe.data.reactive.repository.device;

import com.openframe.data.document.device.Machine;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;

@Repository
public interface ReactiveMachineRepository extends ReactiveMongoRepository<Machine, String> {

    Mono<Machine> findByMachineId(String machineId);

    Flux<Machine> findByMachineIdIn(Collection<String> machineIds);

    Mono<Machine> findByTenantIdAndMachineId(String tenantId, String machineId);

    Flux<Machine> findByTenantIdAndMachineIdIn(String tenantId, Collection<String> machineIds);
}
