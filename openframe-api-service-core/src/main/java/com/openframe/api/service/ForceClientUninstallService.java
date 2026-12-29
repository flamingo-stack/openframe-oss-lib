package com.openframe.api.service;

import com.openframe.api.dto.force.request.ForceClientUninstallRequest;
import com.openframe.api.dto.force.response.ForceAgentStatus;
import com.openframe.api.dto.force.response.ForceClientUninstallResponse;
import com.openframe.api.dto.force.response.ForceClientUninstallResponseItem;
import com.openframe.api.service.device.DeviceService;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.nats.delivery.ClientUninstallDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

import static com.openframe.data.document.device.DeviceStatus.DELETED;
import static com.openframe.data.document.device.DeviceStatus.PENDING_DELETION;
import static com.openframe.data.service.machine.MachineFields.STATUS;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;
import static org.apache.commons.lang3.ObjectUtils.isEmpty;

@Service
@RequiredArgsConstructor
@Slf4j
public class ForceClientUninstallService {

    private final MachineScopeGuard machineScopeGuard;
    private final MachineRepository machineRepository;
    private final MachineWriter machineWriter;
    private final DeliveryRouter deliveryRouter;
    private final DeviceService deviceService;
    private final ToolConnectionService toolConnectionService;
    private final InstalledAgentService installedAgentService;
    private final ApiServiceAudit apiServiceAudit;

    public ForceClientUninstallResponse process(ForceClientUninstallRequest request) {
        List<String> machineIds = request.getMachineIds();
        validateMachineIds(machineIds);
        machineScopeGuard.requireVisible(machineIds);

        log.info("Process force client uninstall request for machines {}", machineIds);

        List<ForceClientUninstallResponseItem> responseItems = machineIds.stream()
                .map(this::processMachine)
                .toList();

        ForceClientUninstallResponse response = new ForceClientUninstallResponse();
        response.setItems(responseItems);
        return response;
    }

    private ForceClientUninstallResponseItem processMachine(String machineId) {
        try {
            apiServiceAudit.requestUninstall(machineId, () -> uninstall(machineId));
            return buildResponseItem(machineId, ForceAgentStatus.PROCESSED);
        } catch (BaseException e) {
            log.warn("Skipping client uninstall for machine {}: {}", machineId, e.getMessage());
            return buildResponseItem(machineId, ForceAgentStatus.FAILED);
        } catch (RuntimeException e) {
            log.error("Failed to publish client uninstall command for machine {}", machineId, e);
            return buildResponseItem(machineId, ForceAgentStatus.FAILED);
        }
    }

    private void uninstall(String machineId) {
        Machine machine = machineRepository.findByMachineId(machineId)
                .orElseThrow(() -> new NotFoundException(ErrorCode.DEVICE_NOT_FOUND, "Unknown machine " + machineId));
        if (machine.getStatus() == DELETED) {
            throw new ConflictException("Machine " + machineId + " is already deleted");
        }
        if (machine.isWiped()) {
            deleteWithoutClient(machineId);
            return;
        }
        if (!deliveryRouter.dispatch(new ClientUninstallDeliverySeed(machineId))) {
            deleteWithoutClient(machineId);
            return;
        }
        markPendingDeletion(machine);
    }

    /**
     * The client is gone (the device was wiped) or no route reaches it (it is too old for the uninstall command), so
     * it will never report its own uninstall and PENDING_DELETION would never clear. The device is deleted right
     * away, the way a status change to DELETED through the API deletes it, and its tool connections and installed
     * agents are disconnected, as the client's own uninstall would have done. A client too old for the command stays
     * on the machine until it is removed by hand.
     */
    private void deleteWithoutClient(String machineId) {
        deviceService.updateStatusByMachineId(machineId, DELETED);
        disconnectDeleted(machineId);
        log.info("Machine {} deleted without a client uninstall: its agent is gone or cannot receive the command",
                machineId);
    }

    /**
     * Runs after the delete has been stored, so a failure here cannot undo it, and a repeated request stops at
     * "already deleted" before it gets here. The failure is logged and the delete is still reported as processed.
     */
    private void disconnectDeleted(String machineId) {
        try {
            toolConnectionService.disconnectAll(machineId);
            installedAgentService.disconnectAll(machineId);
        } catch (RuntimeException e) {
            log.error("Machine {} deleted, but its tool connections or installed agents were not disconnected",
                    machineId, e);
        }
    }

    private void markPendingDeletion(Machine machine) {
        if (machine.getStatus() == PENDING_DELETION) {
            return;
        }
        machineWriter.update(machine.getMachineId(), machineUpdate().set(STATUS, PENDING_DELETION));
        log.info("Machine {} marked PENDING_DELETION", machine.getMachineId());
    }

    private void validateMachineIds(List<String> machineIds) {
        if (isEmpty(machineIds)) {
            throw new BadRequestException("No machine ids provided");
        }
    }

    private ForceClientUninstallResponseItem buildResponseItem(String machineId, ForceAgentStatus status) {
        ForceClientUninstallResponseItem responseItem = new ForceClientUninstallResponseItem();
        responseItem.setMachineId(machineId);
        responseItem.setStatus(status);
        return responseItem;
    }
}
