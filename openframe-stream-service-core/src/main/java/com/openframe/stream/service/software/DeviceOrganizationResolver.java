package com.openframe.stream.service.software;

import com.openframe.data.repository.device.MachineRepository;
import com.openframe.stream.handler.software.FleetHostResolver.FleetHostRef;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class DeviceOrganizationResolver {

    private final MachineRepository machineRepository;

    public Optional<String> organizationIdOf(FleetHostRef host) {
        String machineId = host.machineId();
        Map<String, String> organizationIds = machineRepository.findCurrentOrganizationIds(host.tenantId(), List.of(machineId));
        String organizationId = organizationIds.get(machineId);
        return Optional.ofNullable(organizationId);
    }
}
