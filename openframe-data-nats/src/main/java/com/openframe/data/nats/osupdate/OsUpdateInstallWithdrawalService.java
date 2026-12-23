package com.openframe.data.nats.osupdate;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.nats.rmm.model.OsUpdateInstallMessage;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.dispatch.DeliveryRefresher;
import com.openframe.delivery.track.DeliveryTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

// Takes back the install commands a device has not received yet: a device that is offline gets a command when it comes
// back, up to 30 days after it was sent. A command the device already took runs to its end.
@Slf4j
@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateInstallWithdrawalService {

    public static final String POLICY_TURNED_OFF = "the policy is turned off";
    public static final String MOVED_TO_ANOTHER_POLICY = "the device moved to another policy";
    public static final String LEFT_THE_POLICY = "the device left the policy";
    private static final String SKIPPED = "the updates were skipped";

    private final OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final DeliveryTracker deliveryTracker;
    private final DeliveryRefresher deliveryRefresher;
    private final TenantIdProvider tenantIdProvider;

    // The commands of the policy's auto-update only: an install a technician asked for stays.
    public void withdrawOfPolicy(Collection<String> machineIds, String reason) {
        if (machineIds.isEmpty()) {
            return;
        }
        List<OsUpdateInstallRequestDevice> sentCommands = osUpdateInstallRequestDeviceRepository
                .findByStatusAndMachineIdIn(OsUpdateInstallRequestDeviceStatus.SENT, machineIds);
        sentCommands.stream()
                .filter(sentCommand -> sentCommand.getRequestedBy() == null)
                .forEach(policyCommand -> cancel(policyCommand, reason));
    }

    // The commands of a technician too. A command that names other updates as well goes on with those.
    public void withdrawSkipped(Collection<String> skippedIdentifiers) {
        List<OsUpdateInstallRequestDevice> sentCommands = osUpdateInstallRequestDeviceRepository
                .findByStatusAndIdentifiersIn(OsUpdateInstallRequestDeviceStatus.SENT, skippedIdentifiers);
        sentCommands.forEach(sentCommand -> withdrawSkipped(sentCommand, skippedIdentifiers));
    }

    private void withdrawSkipped(OsUpdateInstallRequestDevice sentCommand, Collection<String> skippedIdentifiers) {
        List<String> keptIdentifiers = sentCommand.getIdentifiers().stream()
                .filter(identifier -> !skippedIdentifiers.contains(identifier))
                .toList();
        if (keptIdentifiers.isEmpty()) {
            cancel(sentCommand, SKIPPED);
            return;
        }
        OsUpdateInstallMessage keptMessage = toMessage(sentCommand, keptIdentifiers);
        boolean replaced = deliveryRefresher.refresh(DeliveryType.OS_UPDATE_INSTALL, sentCommand.getRequestId(),
                sentCommand.getMachineId(), keptMessage);
        if (replaced) {
            sentCommand.setIdentifiers(keptIdentifiers);
            osUpdateInstallRequestDeviceRepository.save(sentCommand);
        }
    }

    private void cancel(OsUpdateInstallRequestDevice sentCommand, String reason) {
        deliveryTracker.cancelUndelivered(DeliveryType.OS_UPDATE_INSTALL, sentCommand.getRequestId(),
                sentCommand.getMachineId(), reason);
    }

    private OsUpdateInstallMessage toMessage(OsUpdateInstallRequestDevice sentCommand, List<String> identifiers) {
        Optional<OsUpdatePolicy> osUpdatePolicy = findOsUpdatePolicy(sentCommand.getMachineId());
        Long restartDeadlineSeconds = osUpdatePolicy.map(OsUpdatePolicy::getRestartDeadlineSeconds).orElse(null);
        Integer restartCountdownSeconds = osUpdatePolicy.map(OsUpdatePolicy::getRestartCountdownSeconds).orElse(null);
        return OsUpdateInstallMessage.builder()
                .requestId(sentCommand.getRequestId())
                .identifiers(identifiers)
                .restartDeadlineSeconds(restartDeadlineSeconds)
                .restartCountdownSeconds(restartCountdownSeconds)
                .startBefore(sentCommand.getStartBefore())
                .build();
    }

    private Optional<OsUpdatePolicy> findOsUpdatePolicy(String machineId) {
        String tenantId = tenantIdProvider.getTenantId();
        return deviceOsStateRepository.findByTenantIdAndMachineId(tenantId, machineId)
                .map(DeviceOsState::getOsUpdatePolicyId)
                .flatMap(osUpdatePolicyId -> osUpdatePolicyRepository.findByTenantIdAndId(tenantId, osUpdatePolicyId));
    }
}
