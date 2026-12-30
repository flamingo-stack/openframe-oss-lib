package com.openframe.api.service;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * For operations that take device ids and send to them without reading the device first (the force endpoints):
 * a device of a customer outside the caller's scope answers "not found", as any scoped read does (design doc #55,
 * section 5). A caller who is not limited is not checked, so nothing changes for them.
 */
@Component
@RequiredArgsConstructor
public class MachineScopeGuard {

    private final MachineRepository machineRepository;

    /**
     * Refuses when one of {@code machineIds} is not a device the caller can see.
     *
     * @throws DeviceNotFoundException naming the first device outside the caller's customers
     */
    public void requireVisible(Collection<String> machineIds) {
        if (CallerCustomers.restriction().isEmpty() || machineIds == null || machineIds.isEmpty()) {
            return;
        }
        Set<String> visible = machineRepository.findByMachineIdIn(new HashSet<>(machineIds)).stream()
                .map(Machine::getMachineId)
                .collect(Collectors.toSet());
        machineIds.stream()
                .filter(machineId -> !visible.contains(machineId))
                .findFirst()
                .ifPresent(machineId -> {
                    throw new DeviceNotFoundException("Device not found: " + machineId);
                });
    }
}
