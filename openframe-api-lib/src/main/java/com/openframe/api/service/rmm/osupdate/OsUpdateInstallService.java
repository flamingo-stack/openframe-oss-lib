package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallRequestResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequest;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateType;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.nats.delivery.OsUpdateInstallDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

// Sends the install command: the delivery tells only that a device wrote it down, the outcome of each update comes
// from the device afterwards.
@Slf4j
@Service
@ConditionalOnProperty(name = {"openframe.rmm.os-update.enabled", "spring.cloud.stream.enabled"}, havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateInstallService {

    private static final Set<OsUpdateOnDeviceStatus> INSTALLABLE_STATUSES =
            EnumSet.of(OsUpdateOnDeviceStatus.NOT_INSTALLED, OsUpdateOnDeviceStatus.FAILED);
    private static final Set<OsUpdateOnDeviceStatus> FAILED_STATUSES = EnumSet.of(OsUpdateOnDeviceStatus.FAILED);

    private final OsUpdateService osUpdateService;
    private final OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    private final OsUpdateInstallRequestRepository osUpdateInstallRequestRepository;
    private final OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    private final DeviceService deviceService;
    private final DeliveryRouter deliveryRouter;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;

    public OsUpdateInstallRequestResponse installOsUpdates(OsUpdateInstallInput osUpdateInstallInput,
                                                           String initiatedBy, ExecutionSource source) {
        return send(osUpdateInstallInput, false, initiatedBy, source);
    }

    public OsUpdateInstallRequestResponse retryFailedOsUpdates(OsUpdateInstallInput osUpdateInstallInput,
                                                               String initiatedBy, ExecutionSource source) {
        return send(osUpdateInstallInput, true, initiatedBy, source);
    }

    // What installOsUpdates (failedOnly: retryFailedOsUpdates) would send now: the update on the most devices first.
    public List<OsUpdateInstallPreviewResponse> previewInstall(OsUpdateInstallInput osUpdateInstallInput,
                                                               boolean failedOnly) {
        List<OsUpdateOnDevice> sendableOsUpdateOnDevices = findSendable(osUpdateInstallInput, failedOnly);
        Map<OsPlatform, List<OsUpdateOnDevice>> sendableByPlatform = sendableOsUpdateOnDevices.stream()
                .collect(Collectors.groupingBy(OsUpdateOnDevice::getPlatform));
        List<OsUpdateInstallPreviewResponse> previewResponses = new ArrayList<>();
        sendableByPlatform.forEach((platform, sendableOfPlatform) ->
                previewResponses.addAll(toPreviewResponses(platform, sendableOfPlatform)));
        Comparator<OsUpdateInstallPreviewResponse> mostDevicesFirst = Comparator
                .comparing(OsUpdateInstallPreviewResponse::getDeviceCount, Comparator.reverseOrder())
                .thenComparing(OsUpdateInstallPreviewResponse::getIdentifier);
        previewResponses.sort(mostDevicesFirst);
        return previewResponses;
    }

    private List<OsUpdateInstallPreviewResponse> toPreviewResponses(OsPlatform platform,
                                                                    List<OsUpdateOnDevice> sendableOfPlatform) {
        Map<String, Long> deviceCountByIdentifier = sendableOfPlatform.stream()
                .collect(Collectors.groupingBy(OsUpdateOnDevice::getIdentifier, Collectors.counting()));
        Map<String, OsUpdateResponse> osUpdateResponseByIdentifier =
                osUpdateService.findOsUpdateResponsesByIdentifier(platform, deviceCountByIdentifier.keySet());
        return deviceCountByIdentifier.entrySet().stream()
                .map(deviceCountOfIdentifier -> {
                    String identifier = deviceCountOfIdentifier.getKey();
                    OsUpdateResponse osUpdateResponse = osUpdateResponseByIdentifier.get(identifier);
                    int deviceCount = deviceCountOfIdentifier.getValue().intValue();
                    return osUpdateResponseMapper.toInstallPreviewResponse(identifier, osUpdateResponse, deviceCount);
                })
                .toList();
    }

    // WARNING: the request and the command of every device are stored before anything is sent: a device may answer
    // before the loop ends.
    private OsUpdateInstallRequestResponse send(OsUpdateInstallInput osUpdateInstallInput, boolean failedOnly,
                                                String initiatedBy, ExecutionSource source) {
        String machineId = osUpdateInstallInput.getMachineId();
        if (machineId != null) {
            deviceService.verifyDispatchable(machineId);
        }
        List<OsUpdateOnDevice> sendableOsUpdateOnDevices = findSendable(osUpdateInstallInput, failedOnly);
        if (sendableOsUpdateOnDevices.isEmpty()) {
            throw new BadRequestException("No OS updates to install");
        }
        Map<String, List<String>> identifiersByMachineId = sendableOsUpdateOnDevices.stream()
                .collect(Collectors.groupingBy(OsUpdateOnDevice::getMachineId,
                        Collectors.mapping(OsUpdateOnDevice::getIdentifier, Collectors.toList())));

        String tenantId = tenantIdProvider.getTenantId();
        String requestId = UUID.randomUUID().toString();
        Instant createdAt = Instant.now();
        OsUpdateInstallRequest osUpdateInstallRequest = OsUpdateInstallRequest.builder()
                .id(requestId)
                .tenantId(tenantId)
                .initiatedBy(initiatedBy)
                .source(source)
                .machineId(machineId)
                .osUpdateId(osUpdateInstallInput.getOsUpdateId())
                .failedOnly(failedOnly)
                .deviceCount(identifiersByMachineId.size())
                .createdAt(createdAt)
                .build();
        osUpdateInstallRequestRepository.save(osUpdateInstallRequest);

        List<OsUpdateInstallRequestDevice> osUpdateInstallRequestDevices = identifiersByMachineId.entrySet().stream()
                .map(identifiersOfMachine -> OsUpdateInstallRequestDevice.builder()
                        .tenantId(tenantId)
                        .requestId(requestId)
                        .machineId(identifiersOfMachine.getKey())
                        .identifiers(identifiersOfMachine.getValue())
                        .status(OsUpdateInstallRequestDeviceStatus.SENT)
                        .createdAt(createdAt)
                        .build())
                .toList();
        osUpdateInstallRequestDeviceRepository.saveAll(osUpdateInstallRequestDevices);

        for (OsUpdateInstallRequestDevice osUpdateInstallRequestDevice : osUpdateInstallRequestDevices) {
            OsUpdateInstallDeliverySeed osUpdateInstallDeliverySeed = OsUpdateInstallDeliverySeed.builder()
                    .machineId(osUpdateInstallRequestDevice.getMachineId())
                    .requestId(requestId)
                    .identifiers(osUpdateInstallRequestDevice.getIdentifiers())
                    .build();
            deliveryRouter.dispatch(osUpdateInstallDeliverySeed);
        }
        log.info("Sent OS update install requestId={} devices={} machineId={} osUpdateId={} failedOnly={} source={}",
                requestId, identifiersByMachineId.size(), machineId, osUpdateInstallInput.getOsUpdateId(), failedOnly,
                source);
        return osUpdateResponseMapper.toInstallRequestResponse(osUpdateInstallRequest);
    }

    // The updates on devices an install request sends now: the ones still waiting (failedOnly: only the ones whose
    // last install failed), without the skipped updates, and without the drivers when no update is named.
    // WARNING: a device no delivery route reaches is left out: its agent does not know the install command.
    private List<OsUpdateOnDevice> findSendable(OsUpdateInstallInput osUpdateInstallInput, boolean failedOnly) {
        Set<OsUpdateOnDeviceStatus> statuses = failedOnly ? FAILED_STATUSES : INSTALLABLE_STATUSES;
        String machineId = osUpdateInstallInput.getMachineId();
        String osUpdateId = osUpdateInstallInput.getOsUpdateId();
        boolean everyUpdate = osUpdateId == null;
        List<OsUpdateOnDevice> waitingOsUpdateOnDevices = everyUpdate
                ? findWaiting(machineId, statuses)
                : findWaitingOfOsUpdate(machineId, osUpdateService.getOsUpdate(osUpdateId), statuses);
        List<OsUpdateOnDevice> allowedOsUpdateOnDevices = findAllowed(waitingOsUpdateOnDevices, everyUpdate);

        Set<String> machineIds = allowedOsUpdateOnDevices.stream()
                .map(OsUpdateOnDevice::getMachineId)
                .collect(Collectors.toSet());
        Set<String> reachableMachineIds = deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, machineIds);
        return allowedOsUpdateOnDevices.stream()
                .filter(osUpdateOnDevice -> reachableMachineIds.contains(osUpdateOnDevice.getMachineId()))
                .toList();
    }

    // machineId null = every device.
    private List<OsUpdateOnDevice> findWaiting(String machineId, Set<OsUpdateOnDeviceStatus> statuses) {
        String tenantId = tenantIdProvider.getTenantId();
        return machineId == null
                ? osUpdateOnDeviceRepository.findByTenantIdAndStatusIn(tenantId, statuses)
                : osUpdateOnDeviceRepository.findByTenantIdAndMachineIdAndStatusIn(tenantId, machineId, statuses);
    }

    // machineId null = every device.
    private List<OsUpdateOnDevice> findWaitingOfOsUpdate(String machineId, OsUpdate osUpdate,
                                                         Set<OsUpdateOnDeviceStatus> statuses) {
        List<OsUpdateOnDevice> waitingOsUpdateOnDevices = osUpdateOnDeviceRepository
                .findByTenantIdAndPlatformAndIdentifierAndStatusIn(
                        tenantIdProvider.getTenantId(), osUpdate.getPlatform(), osUpdate.getIdentifier(), statuses);
        return waitingOsUpdateOnDevices.stream()
                .filter(osUpdateOnDevice -> machineId == null || machineId.equals(osUpdateOnDevice.getMachineId()))
                .toList();
    }

    // An update the tenant's updates do not have is neither skipped nor a known driver: it stays.
    private List<OsUpdateOnDevice> findAllowed(List<OsUpdateOnDevice> osUpdateOnDevices, boolean driversLeftOut) {
        Map<OsPlatform, Set<String>> identifiersByPlatform = osUpdateOnDevices.stream()
                .collect(Collectors.groupingBy(OsUpdateOnDevice::getPlatform,
                        Collectors.mapping(OsUpdateOnDevice::getIdentifier, Collectors.toSet())));
        Map<OsPlatform, Map<String, OsUpdate>> osUpdateByIdentifierByPlatform = new HashMap<>();
        identifiersByPlatform.forEach((platform, identifiers) -> {
            Map<String, OsUpdate> osUpdateByIdentifier = osUpdateService.findOsUpdatesByIdentifier(platform, identifiers);
            osUpdateByIdentifierByPlatform.put(platform, osUpdateByIdentifier);
        });
        return osUpdateOnDevices.stream()
                .filter(osUpdateOnDevice -> {
                    Map<String, OsUpdate> osUpdateByIdentifier =
                            osUpdateByIdentifierByPlatform.get(osUpdateOnDevice.getPlatform());
                    OsUpdate osUpdate = osUpdateByIdentifier.get(osUpdateOnDevice.getIdentifier());
                    return osUpdate == null || isAllowed(osUpdate, driversLeftOut);
                })
                .toList();
    }

    private static boolean isAllowed(OsUpdate osUpdate, boolean driversLeftOut) {
        boolean skipped = osUpdate.getSkippedAt() != null;
        boolean leftOutDriver = driversLeftOut && osUpdate.getUpdateType() == OsUpdateType.DRIVER;
        return !skipped && !leftOutDriver;
    }
}
