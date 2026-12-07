package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewUpdateResponse;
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
import com.openframe.data.repository.rmm.osupdate.OsUpdateIdentifiersOfMachine;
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
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.springframework.util.CollectionUtils.isEmpty;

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
    public OsUpdateInstallPreviewResponse previewInstall(OsUpdateInstallInput osUpdateInstallInput,
                                                         boolean failedOnly) {
        List<OsUpdateIdentifiersOfMachine> sendable = findSendable(osUpdateInstallInput, failedOnly);
        List<OsUpdateInstallPreviewUpdateResponse> updates = toPreviewUpdateResponses(sendable);
        Set<String> machineIds = sendable.stream()
                .map(OsUpdateIdentifiersOfMachine::getMachineId)
                .collect(Collectors.toSet());
        int deviceCount = machineIds.size();
        int onlineDeviceCount = deviceService.countOnlineDevices(machineIds);
        return osUpdateResponseMapper.toInstallPreviewResponse(updates, deviceCount, onlineDeviceCount);
    }

    private List<OsUpdateInstallPreviewUpdateResponse> toPreviewUpdateResponses(
            List<OsUpdateIdentifiersOfMachine> sendable) {
        Map<OsPlatform, List<OsUpdateIdentifiersOfMachine>> sendableByPlatform = sendable.stream()
                .collect(Collectors.groupingBy(OsUpdateIdentifiersOfMachine::getPlatform));
        List<OsUpdateInstallPreviewUpdateResponse> previewResponses = new ArrayList<>();
        sendableByPlatform.forEach((platform, sendableOfPlatform) ->
                previewResponses.addAll(toPreviewResponses(platform, sendableOfPlatform)));
        Comparator<OsUpdateInstallPreviewUpdateResponse> mostDevicesFirst = Comparator
                .comparing(OsUpdateInstallPreviewUpdateResponse::getDeviceCount, Comparator.reverseOrder())
                .thenComparing(OsUpdateInstallPreviewUpdateResponse::getIdentifier);
        previewResponses.sort(mostDevicesFirst);
        return previewResponses;
    }

    private List<OsUpdateInstallPreviewUpdateResponse> toPreviewResponses(
            OsPlatform platform, List<OsUpdateIdentifiersOfMachine> sendableOfPlatform) {
        Map<String, Long> deviceCountByIdentifier = sendableOfPlatform.stream()
                .map(OsUpdateIdentifiersOfMachine::getIdentifiers)
                .flatMap(List::stream)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        Set<String> identifiers = deviceCountByIdentifier.keySet();
        Map<String, OsUpdateResponse> osUpdateResponseByIdentifier =
                osUpdateService.findOsUpdateResponsesByIdentifier(platform, identifiers);
        return deviceCountByIdentifier.entrySet().stream()
                .map(deviceCountOfIdentifier -> toPreviewResponse(deviceCountOfIdentifier, osUpdateResponseByIdentifier))
                .toList();
    }

    private OsUpdateInstallPreviewUpdateResponse toPreviewResponse(
            Map.Entry<String, Long> deviceCountOfIdentifier,
            Map<String, OsUpdateResponse> osUpdateResponseByIdentifier) {
        String identifier = deviceCountOfIdentifier.getKey();
        OsUpdateResponse osUpdateResponse = osUpdateResponseByIdentifier.get(identifier);
        int deviceCount = deviceCountOfIdentifier.getValue().intValue();
        return osUpdateResponseMapper.toInstallPreviewUpdateResponse(identifier, osUpdateResponse, deviceCount);
    }

    // WARNING: the command of every device is stored before anything is sent: a device may answer before the loop
    // ends. The request is stored last: it counts the devices a route carried the command to, and a press that
    // reached no device leaves no request.
    private OsUpdateInstallRequestResponse send(OsUpdateInstallInput osUpdateInstallInput, boolean failedOnly,
                                                String initiatedBy, ExecutionSource source) {
        String machineId = osUpdateInstallInput.getMachineId();
        String osUpdateId = osUpdateInstallInput.getOsUpdateId();
        List<String> organizationIds = osUpdateInstallInput.getOrganizationIds();
        if (machineId != null) {
            deviceService.verifyDispatchable(machineId);
        }
        List<OsUpdateIdentifiersOfMachine> sendable = findSendable(osUpdateInstallInput, failedOnly);
        if (sendable.isEmpty()) {
            throw new BadRequestException("No OS updates to install");
        }

        String tenantId = tenantIdProvider.getTenantId();
        String requestId = UUID.randomUUID().toString();
        Instant createdAt = Instant.now();
        List<OsUpdateInstallRequestDevice> osUpdateInstallRequestDevices = sendable.stream()
                .map(sendableOfMachine -> OsUpdateInstallRequestDevice.builder()
                        .tenantId(tenantId)
                        .requestId(requestId)
                        .machineId(sendableOfMachine.getMachineId())
                        .identifiers(sendableOfMachine.getIdentifiers())
                        .status(OsUpdateInstallRequestDeviceStatus.SENT)
                        .createdAt(createdAt)
                        .build())
                .toList();
        List<OsUpdateInstallRequestDevice> storedDevices =
                osUpdateInstallRequestDeviceRepository.saveAll(osUpdateInstallRequestDevices);
        List<OsUpdateInstallRequestDevice> notCarriedDevices = dispatchCommands(storedDevices);
        closeNotCarried(requestId, notCarriedDevices);
        int deviceCount = storedDevices.size() - notCarriedDevices.size();
        if (deviceCount == 0) {
            throw new BadRequestException("No OS updates to install");
        }

        OsUpdateInstallRequest osUpdateInstallRequest = OsUpdateInstallRequest.builder()
                .id(requestId)
                .tenantId(tenantId)
                .initiatedBy(initiatedBy)
                .source(source)
                .machineId(machineId)
                .osUpdateId(osUpdateId)
                .organizationIds(organizationIds)
                .failedOnly(failedOnly)
                .deviceCount(deviceCount)
                .createdAt(createdAt)
                .build();
        osUpdateInstallRequestRepository.save(osUpdateInstallRequest);
        log.info("Sent OS update install requestId={} devices={} machineId={} osUpdateId={} failedOnly={} source={}",
                requestId, deviceCount, machineId, osUpdateId, failedOnly, source);
        return osUpdateResponseMapper.toInstallRequestResponse(osUpdateInstallRequest);
    }

    // The commands no delivery route carried: the route of the device was there when the devices were picked and
    // is gone now (its agent changed, or the command was switched off).
    private List<OsUpdateInstallRequestDevice> dispatchCommands(
            List<OsUpdateInstallRequestDevice> osUpdateInstallRequestDevices) {
        List<OsUpdateInstallRequestDevice> notCarriedDevices = new ArrayList<>();
        for (OsUpdateInstallRequestDevice osUpdateInstallRequestDevice : osUpdateInstallRequestDevices) {
            OsUpdateInstallDeliverySeed osUpdateInstallDeliverySeed = OsUpdateInstallDeliverySeed.builder()
                    .machineId(osUpdateInstallRequestDevice.getMachineId())
                    .requestId(osUpdateInstallRequestDevice.getRequestId())
                    .identifiers(osUpdateInstallRequestDevice.getIdentifiers())
                    .build();
            boolean carried = deliveryRouter.dispatch(osUpdateInstallDeliverySeed);
            if (!carried) {
                notCarriedDevices.add(osUpdateInstallRequestDevice);
            }
        }
        return notCarriedDevices;
    }

    // WARNING: no delivery event ever comes for a command no route carried: left SENT it would read as still on its
    // way to the device.
    private void closeNotCarried(String requestId, List<OsUpdateInstallRequestDevice> notCarriedDevices) {
        if (notCarriedDevices.isEmpty()) {
            return;
        }
        notCarriedDevices.forEach(notCarriedDevice ->
                notCarriedDevice.setStatus(OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED));
        osUpdateInstallRequestDeviceRepository.saveAll(notCarriedDevices);
        int notCarriedCount = notCarriedDevices.size();
        log.warn("OS update install commands no delivery route carried: requestId={} devices={}",
                requestId, notCarriedCount);
    }

    // The devices an install request sends a command to now, each with the identifiers of its updates: the ones
    // still waiting (failedOnly: only the ones whose last install failed), without the skipped updates, and without
    // the drivers when no update is named.
    // WARNING: a device no delivery route reaches is left out: its agent does not know the install command.
    private List<OsUpdateIdentifiersOfMachine> findSendable(OsUpdateInstallInput osUpdateInstallInput,
                                                            boolean failedOnly) {
        Set<OsUpdateOnDeviceStatus> statuses = failedOnly ? FAILED_STATUSES : INSTALLABLE_STATUSES;
        List<OsUpdateIdentifiersOfMachine> waiting = findWaiting(osUpdateInstallInput, statuses);
        boolean driversLeftOut = osUpdateInstallInput.getOsUpdateId() == null;
        List<OsUpdateIdentifiersOfMachine> allowed = findAllowed(waiting, driversLeftOut);

        Set<String> machineIds = allowed.stream()
                .map(OsUpdateIdentifiersOfMachine::getMachineId)
                .collect(Collectors.toSet());
        Set<String> reachableMachineIds = deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, machineIds);
        return allowed.stream()
                .filter(allowedOfMachine -> reachableMachineIds.contains(allowedOfMachine.getMachineId()))
                .toList();
    }

    // WARNING: with no device and no update named the whole tenant is asked: it is read as one row per device
    // (findIdentifiersByMachineInStatuses), never as the rows of its updates.
    private List<OsUpdateIdentifiersOfMachine> findWaiting(OsUpdateInstallInput osUpdateInstallInput,
                                                           Set<OsUpdateOnDeviceStatus> statuses) {
        String tenantId = tenantIdProvider.getTenantId();
        String machineId = osUpdateInstallInput.getMachineId();
        String osUpdateId = osUpdateInstallInput.getOsUpdateId();
        if (machineId == null && osUpdateId == null) {
            List<String> organizationIds = osUpdateInstallInput.getOrganizationIds();
            return findWaitingOfTenant(organizationIds, statuses);
        }
        List<OsUpdateOnDevice> waiting = osUpdateId == null
                ? osUpdateOnDeviceRepository.findByTenantIdAndMachineIdAndStatusIn(tenantId, machineId, statuses)
                : findWaitingOfOsUpdate(osUpdateId, statuses);
        List<OsUpdateOnDevice> waitingOfAskedDevices = waiting.stream()
                .filter(osUpdateOnDevice -> isAsked(osUpdateOnDevice, osUpdateInstallInput))
                .toList();
        return toIdentifiersOfMachines(waitingOfAskedDevices);
    }

    private List<OsUpdateOnDevice> findWaitingOfOsUpdate(String osUpdateId, Set<OsUpdateOnDeviceStatus> statuses) {
        String tenantId = tenantIdProvider.getTenantId();
        OsUpdate osUpdate = osUpdateService.getOsUpdate(osUpdateId);
        OsPlatform platform = osUpdate.getPlatform();
        String identifier = osUpdate.getIdentifier();
        return osUpdateOnDeviceRepository
                .findByTenantIdAndPlatformAndIdentifierAndStatusIn(tenantId, platform, identifier, statuses);
    }

    private List<OsUpdateIdentifiersOfMachine> findWaitingOfTenant(List<String> organizationIds,
                                                                   Set<OsUpdateOnDeviceStatus> statuses) {
        String tenantId = tenantIdProvider.getTenantId();
        List<String> statusNames = statuses.stream()
                .map(OsUpdateOnDeviceStatus::name)
                .toList();
        if (isEmpty(organizationIds)) {
            return osUpdateOnDeviceRepository.findIdentifiersByMachineInStatuses(statusNames, tenantId);
        }
        return osUpdateOnDeviceRepository
                .findIdentifiersByMachineInStatusesInOrganizations(statusNames, organizationIds, tenantId);
    }

    private static boolean isAsked(OsUpdateOnDevice osUpdateOnDevice, OsUpdateInstallInput osUpdateInstallInput) {
        String machineId = osUpdateInstallInput.getMachineId();
        List<String> organizationIds = osUpdateInstallInput.getOrganizationIds();
        boolean askedMachine = machineId == null || machineId.equals(osUpdateOnDevice.getMachineId());
        boolean askedOrganization = isEmpty(organizationIds)
                || organizationIds.contains(osUpdateOnDevice.getOrganizationId());
        return askedMachine && askedOrganization;
    }

    private static List<OsUpdateIdentifiersOfMachine> toIdentifiersOfMachines(List<OsUpdateOnDevice> osUpdateOnDevices) {
        Map<String, List<OsUpdateOnDevice>> osUpdateOnDevicesByMachineId = osUpdateOnDevices.stream()
                .collect(Collectors.groupingBy(OsUpdateOnDevice::getMachineId));
        return osUpdateOnDevicesByMachineId.values().stream()
                .map(OsUpdateInstallService::toIdentifiersOfMachine)
                .toList();
    }

    // WARNING: only for the rows of one device, at least one.
    private static OsUpdateIdentifiersOfMachine toIdentifiersOfMachine(List<OsUpdateOnDevice> osUpdateOnDevicesOfMachine) {
        OsUpdateOnDevice anyOsUpdateOnDevice = osUpdateOnDevicesOfMachine.getFirst();
        List<String> identifiers = osUpdateOnDevicesOfMachine.stream()
                .map(OsUpdateOnDevice::getIdentifier)
                .toList();
        return OsUpdateIdentifiersOfMachine.builder()
                .machineId(anyOsUpdateOnDevice.getMachineId())
                .platform(anyOsUpdateOnDevice.getPlatform())
                .identifiers(identifiers)
                .build();
    }

    // A device left with no update is absent. An update the tenant's updates do not have is neither skipped nor a
    // known driver: it stays.
    private List<OsUpdateIdentifiersOfMachine> findAllowed(List<OsUpdateIdentifiersOfMachine> waiting,
                                                           boolean driversLeftOut) {
        Map<OsPlatform, Set<String>> identifiersByPlatform = waiting.stream()
                .collect(Collectors.groupingBy(OsUpdateIdentifiersOfMachine::getPlatform,
                        Collectors.flatMapping(waitingOfMachine -> waitingOfMachine.getIdentifiers().stream(),
                                Collectors.toSet())));
        Map<OsPlatform, Map<String, OsUpdate>> osUpdateByIdentifierByPlatform = new HashMap<>();
        identifiersByPlatform.forEach((platform, identifiers) -> {
            Map<String, OsUpdate> osUpdateByIdentifier = osUpdateService.findOsUpdatesByIdentifier(platform, identifiers);
            osUpdateByIdentifierByPlatform.put(platform, osUpdateByIdentifier);
        });
        List<OsUpdateIdentifiersOfMachine> allowed = new ArrayList<>();
        for (OsUpdateIdentifiersOfMachine waitingOfMachine : waiting) {
            Map<String, OsUpdate> osUpdateByIdentifier = osUpdateByIdentifierByPlatform.get(waitingOfMachine.getPlatform());
            List<String> allowedIdentifiers = waitingOfMachine.getIdentifiers().stream()
                    .filter(identifier -> isAllowed(osUpdateByIdentifier.get(identifier), driversLeftOut))
                    .toList();
            if (!allowedIdentifiers.isEmpty()) {
                OsUpdateIdentifiersOfMachine allowedOfMachine = OsUpdateIdentifiersOfMachine.builder()
                        .machineId(waitingOfMachine.getMachineId())
                        .platform(waitingOfMachine.getPlatform())
                        .identifiers(allowedIdentifiers)
                        .build();
                allowed.add(allowedOfMachine);
            }
        }
        return allowed;
    }

    // osUpdate null = the updates of the tenant do not have it.
    private static boolean isAllowed(OsUpdate osUpdate, boolean driversLeftOut) {
        if (osUpdate == null) {
            return true;
        }
        boolean skipped = osUpdate.getSkippedAt() != null;
        boolean leftOutDriver = driversLeftOut && osUpdate.getUpdateType() == OsUpdateType.DRIVER;
        return !skipped && !leftOutDriver;
    }
}
