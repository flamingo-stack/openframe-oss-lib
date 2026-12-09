package com.openframe.data.nats.osupdate;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateType;
import com.openframe.data.nats.delivery.OsUpdateInstallDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateIdentifiersOfMachine;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.Policy;
import com.openframe.delivery.dispatch.DeliveryHandOffFailedException;
import com.openframe.delivery.spec.DeliverySeed;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

// Picks the updates an install command may carry and sends the commands: the technician's install buttons and the
// auto-update of a policy go through it. The delivery tells only that a device wrote a command down, the outcome of
// each update comes from the device afterwards.
@Slf4j
@Service
@ConditionalOnProperty(name = {"openframe.rmm.os-update.enabled", "spring.cloud.stream.enabled"}, havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateInstallDispatchService {

    private final OsUpdateRepository osUpdateRepository;
    private final OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final DeliveryRouter deliveryRouter;
    private final DeliveryProperties deliveryProperties;
    private final TenantIdProvider tenantIdProvider;

    // osUpdateOnDevices: of any devices. A device with no row is absent.
    public List<OsUpdateIdentifiersOfMachine> toIdentifiersOfMachines(List<OsUpdateOnDevice> osUpdateOnDevices) {
        Map<String, List<OsUpdateOnDevice>> osUpdateOnDevicesByMachineId = osUpdateOnDevices.stream()
                .collect(Collectors.groupingBy(OsUpdateOnDevice::getMachineId));
        return osUpdateOnDevicesByMachineId.values().stream()
                .map(OsUpdateInstallDispatchService::toIdentifiersOfMachine)
                .toList();
    }

    // What a technician's install sends: the waiting updates without the skipped ones, without the drivers when
    // driversLeftOut, and without the ones a command on its way already names. An update the tenant's updates do not
    // have stays. machineId null = more than one device was asked.
    // WARNING: a device no delivery route reaches is left out: its agent does not know the install command.
    public List<OsUpdateIdentifiersOfMachine> findSendable(List<OsUpdateIdentifiersOfMachine> waiting,
                                                           boolean driversLeftOut, String machineId) {
        Predicate<OsUpdate> allowedOsUpdate = osUpdate -> isAllowedToTechnician(osUpdate, driversLeftOut);
        List<OsUpdateIdentifiersOfMachine> allowed = findAllowed(waiting, allowedOsUpdate);
        List<OsUpdateInstallRequestDevice> commandsOnTheWay = findCommandsOnTheWay(machineId);
        return findReachableNotOnTheWay(allowed, commandsOnTheWay);
    }

    // What the auto-update of a policy sends: the waiting updates released before releasedBefore, without the skipped
    // ones and the drivers, and without the ones a command on its way already names. An update without a known
    // release, or one the tenant's updates do not have, waits.
    public List<OsUpdateIdentifiersOfMachine> findSendableOfPolicy(List<OsUpdateIdentifiersOfMachine> waiting,
                                                                   Instant releasedBefore) {
        Predicate<OsUpdate> allowedOsUpdate = osUpdate -> isAllowedToPolicy(osUpdate, releasedBefore);
        List<OsUpdateIdentifiersOfMachine> allowed = findAllowed(waiting, allowedOsUpdate);
        Set<String> machineIds = allowed.stream()
                .map(OsUpdateIdentifiersOfMachine::getMachineId)
                .collect(Collectors.toSet());
        List<OsUpdateInstallRequestDevice> commandsOnTheWay = findCommandsOnTheWayOfMachines(machineIds);
        return findReachableNotOnTheWay(allowed, commandsOnTheWay);
    }

    // A technician's install: installed now, each device restarts as the policy that names it says.
    public OsUpdateInstallDispatch dispatch(List<OsUpdateIdentifiersOfMachine> sendable) {
        Map<String, OsUpdatePolicy> osUpdatePolicyByMachineId = findOsUpdatePolicyByMachineId(sendable);
        Map<String, Instant> noStartBefore = Map.of();
        return dispatch(sendable, osUpdatePolicyByMachineId::get, noStartBefore);
    }

    // The auto-update of osUpdatePolicy: its restart rules for every device. startBeforeByMachineId: the last
    // moment each device may start installing, a device absent from it installs now.
    public OsUpdateInstallDispatch dispatchOfPolicy(List<OsUpdateIdentifiersOfMachine> sendable,
                                                    OsUpdatePolicy osUpdatePolicy,
                                                    Map<String, Instant> startBeforeByMachineId) {
        return dispatch(sendable, machineId -> osUpdatePolicy, startBeforeByMachineId);
    }

    private List<OsUpdateIdentifiersOfMachine> findReachableNotOnTheWay(
            List<OsUpdateIdentifiersOfMachine> allowed, List<OsUpdateInstallRequestDevice> commandsOnTheWay) {
        List<OsUpdateIdentifiersOfMachine> notOnTheWay = findNotOnTheWay(allowed, commandsOnTheWay);

        Set<String> machineIds = notOnTheWay.stream()
                .map(OsUpdateIdentifiersOfMachine::getMachineId)
                .collect(Collectors.toSet());
        Set<String> reachableMachineIds = deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, machineIds);
        return notOnTheWay.stream()
                .filter(notOnTheWayOfMachine -> reachableMachineIds.contains(notOnTheWayOfMachine.getMachineId()))
                .toList();
    }

    // osUpdate null = the updates of the tenant do not have it.
    private static boolean isAllowedToTechnician(OsUpdate osUpdate, boolean driversLeftOut) {
        if (osUpdate == null) {
            return true;
        }
        boolean skipped = osUpdate.getSkippedAt() != null;
        boolean leftOutDriver = driversLeftOut && osUpdate.getUpdateType() == OsUpdateType.DRIVER;
        return !skipped && !leftOutDriver;
    }

    // osUpdate null = the updates of the tenant do not have it.
    private static boolean isAllowedToPolicy(OsUpdate osUpdate, Instant releasedBefore) {
        if (osUpdate == null) {
            return false;
        }
        boolean skipped = osUpdate.getSkippedAt() != null;
        boolean driver = osUpdate.getUpdateType() == OsUpdateType.DRIVER;
        Instant releasedAt = toReleasedAt(osUpdate);
        boolean released = releasedAt != null && releasedAt.isBefore(releasedBefore);
        return !skipped && !driver && released;
    }

    // Null = neither the device nor we know when it came out.
    private static Instant toReleasedAt(OsUpdate osUpdate) {
        Instant publishedAt = osUpdate.getPublishedAt();
        return publishedAt == null ? osUpdate.getFirstSeenAt() : publishedAt;
    }

    // WARNING: only for the rows of one device, at least one.
    private static OsUpdateIdentifiersOfMachine toIdentifiersOfMachine(
            List<OsUpdateOnDevice> osUpdateOnDevicesOfMachine) {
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

    // A device left with no update is absent.
    private List<OsUpdateIdentifiersOfMachine> findAllowed(List<OsUpdateIdentifiersOfMachine> waiting,
                                                           Predicate<OsUpdate> allowedOsUpdate) {
        Map<OsPlatform, Set<String>> identifiersByPlatform = waiting.stream()
                .collect(Collectors.groupingBy(OsUpdateIdentifiersOfMachine::getPlatform,
                        Collectors.flatMapping(waitingOfMachine -> waitingOfMachine.getIdentifiers().stream(),
                                Collectors.toSet())));
        Map<OsPlatform, Map<String, OsUpdate>> osUpdateByIdentifierByPlatform = new HashMap<>();
        identifiersByPlatform.forEach((platform, identifiers) -> {
            Map<String, OsUpdate> osUpdateByIdentifier = findOsUpdatesByIdentifier(platform, identifiers);
            osUpdateByIdentifierByPlatform.put(platform, osUpdateByIdentifier);
        });
        List<OsUpdateIdentifiersOfMachine> allowed = new ArrayList<>();
        for (OsUpdateIdentifiersOfMachine waitingOfMachine : waiting) {
            OsPlatform platform = waitingOfMachine.getPlatform();
            Map<String, OsUpdate> osUpdateByIdentifier = osUpdateByIdentifierByPlatform.get(platform);
            List<String> allowedIdentifiers = waitingOfMachine.getIdentifiers().stream()
                    .filter(identifier -> allowedOsUpdate.test(osUpdateByIdentifier.get(identifier)))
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

    private Map<String, OsUpdate> findOsUpdatesByIdentifier(OsPlatform platform, Set<String> identifiers) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdate> osUpdates =
                osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(tenantId, platform, identifiers);
        return osUpdates.stream()
                .collect(Collectors.toMap(OsUpdate::getIdentifier, Function.identity()));
    }

    // Without the updates a command on its way to the device already names: a device left with no update is absent.
    private static List<OsUpdateIdentifiersOfMachine> findNotOnTheWay(
            List<OsUpdateIdentifiersOfMachine> allowed, List<OsUpdateInstallRequestDevice> commandsOnTheWay) {
        Map<String, Set<String>> identifiersOnTheWayByMachineId = commandsOnTheWay.stream()
                .collect(Collectors.groupingBy(OsUpdateInstallRequestDevice::getMachineId,
                        Collectors.flatMapping(commandOnTheWay -> commandOnTheWay.getIdentifiers().stream(),
                                Collectors.toSet())));
        return allowed.stream()
                .map(allowedOfMachine -> leaveOutOnTheWay(allowedOfMachine, identifiersOnTheWayByMachineId))
                .filter(notOnTheWayOfMachine -> !notOnTheWayOfMachine.getIdentifiers().isEmpty())
                .toList();
    }

    private static OsUpdateIdentifiersOfMachine leaveOutOnTheWay(
            OsUpdateIdentifiersOfMachine allowedOfMachine, Map<String, Set<String>> identifiersOnTheWayByMachineId) {
        String machineId = allowedOfMachine.getMachineId();
        Set<String> identifiersOnTheWay = identifiersOnTheWayByMachineId.get(machineId);
        if (identifiersOnTheWay == null) {
            return allowedOfMachine;
        }
        List<String> identifiersNotOnTheWay = allowedOfMachine.getIdentifiers().stream()
                .filter(identifier -> !identifiersOnTheWay.contains(identifier))
                .toList();
        return OsUpdateIdentifiersOfMachine.builder()
                .machineId(machineId)
                .platform(allowedOfMachine.getPlatform())
                .identifiers(identifiersNotOnTheWay)
                .build();
    }

    // machineId null = more than one device was asked.
    private List<OsUpdateInstallRequestDevice> findCommandsOnTheWay(String machineId) {
        Instant now = Instant.now();
        Instant sentAfter = findOldestOnTheWay(now);
        List<OsUpdateInstallRequestDevice> sentCommands = machineId == null
                ? osUpdateInstallRequestDeviceRepository
                        .findByStatusAndCreatedAtAfter(OsUpdateInstallRequestDeviceStatus.SENT, sentAfter)
                : osUpdateInstallRequestDeviceRepository.findByStatusAndMachineIdAndCreatedAtAfter(
                        OsUpdateInstallRequestDeviceStatus.SENT, machineId, sentAfter);
        return leaveOutNotStartable(sentCommands, now);
    }

    private List<OsUpdateInstallRequestDevice> findCommandsOnTheWayOfMachines(Set<String> machineIds) {
        if (machineIds.isEmpty()) {
            return List.of();
        }
        Instant now = Instant.now();
        Instant sentAfter = findOldestOnTheWay(now);
        List<OsUpdateInstallRequestDevice> sentCommands = osUpdateInstallRequestDeviceRepository
                .findByStatusAndMachineIdInAndCreatedAtAfter(OsUpdateInstallRequestDeviceStatus.SENT, machineIds,
                        sentAfter);
        return leaveOutNotStartable(sentCommands, now);
    }

    // WARNING: a SENT command is on its way only for the reconnect window of its delivery type, the longest the
    // delivery waits for a device: a send that broke half-way leaves SENT commands no delivery stands behind.
    private Instant findOldestOnTheWay(Instant now) {
        Policy policy = deliveryProperties.resolve(DeliveryType.OS_UPDATE_INSTALL);
        long reconnectWindowSeconds = policy.getReconnectWindowSeconds();
        return now.minusSeconds(reconnectWindowSeconds);
    }

    // A command whose startBefore passed installs nothing when it arrives: its updates may go out again.
    private static List<OsUpdateInstallRequestDevice> leaveOutNotStartable(
            List<OsUpdateInstallRequestDevice> sentCommands, Instant now) {
        return sentCommands.stream()
                .filter(sentCommand -> isStillStartable(sentCommand, now))
                .toList();
    }

    private static boolean isStillStartable(OsUpdateInstallRequestDevice osUpdateInstallRequestDevice, Instant now) {
        Instant startBefore = osUpdateInstallRequestDevice.getStartBefore();
        return startBefore == null || now.isBefore(startBefore);
    }

    // A device no policy names is absent.
    private Map<String, OsUpdatePolicy> findOsUpdatePolicyByMachineId(List<OsUpdateIdentifiersOfMachine> sendable) {
        String tenantId = tenantIdProvider.getTenantId();
        List<String> machineIds = sendable.stream()
                .map(OsUpdateIdentifiersOfMachine::getMachineId)
                .toList();
        List<DeviceOsState> deviceOsStates = deviceOsStateRepository.findByTenantIdAndMachineIdIn(tenantId, machineIds);
        Map<String, OsUpdatePolicy> osUpdatePolicyById =
                osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(tenantId).stream()
                        .collect(Collectors.toMap(OsUpdatePolicy::getId, Function.identity()));
        Map<String, OsUpdatePolicy> osUpdatePolicyByMachineId = new HashMap<>();
        for (DeviceOsState deviceOsState : deviceOsStates) {
            String osUpdatePolicyId = deviceOsState.getOsUpdatePolicyId();
            OsUpdatePolicy osUpdatePolicy = osUpdatePolicyId == null ? null : osUpdatePolicyById.get(osUpdatePolicyId);
            if (osUpdatePolicy != null) {
                osUpdatePolicyByMachineId.put(deviceOsState.getMachineId(), osUpdatePolicy);
            }
        }
        return osUpdatePolicyByMachineId;
    }

    // osUpdatePolicyOfMachine: null for a device no policy names.
    // WARNING: the command of every device is stored before anything is sent: a device may answer before the
    // hand-off ends.
    private OsUpdateInstallDispatch dispatch(List<OsUpdateIdentifiersOfMachine> sendable,
                                             Function<String, OsUpdatePolicy> osUpdatePolicyOfMachine,
                                             Map<String, Instant> startBeforeByMachineId) {
        String tenantId = tenantIdProvider.getTenantId();
        String requestId = UUID.randomUUID().toString();
        Instant createdAt = Instant.now();
        List<OsUpdateInstallRequestDevice> osUpdateInstallRequestDevices = sendable.stream()
                .map(sendableOfMachine -> {
                    String machineId = sendableOfMachine.getMachineId();
                    Instant startBefore = startBeforeByMachineId.get(machineId);
                    return OsUpdateInstallRequestDevice.builder()
                            .tenantId(tenantId)
                            .requestId(requestId)
                            .machineId(machineId)
                            .identifiers(sendableOfMachine.getIdentifiers())
                            .status(OsUpdateInstallRequestDeviceStatus.SENT)
                            .createdAt(createdAt)
                            .startBefore(startBefore)
                            .build();
                })
                .toList();
        List<OsUpdateInstallRequestDevice> storedDevices =
                osUpdateInstallRequestDeviceRepository.saveAll(osUpdateInstallRequestDevices);
        List<OsUpdateInstallDeliverySeed> osUpdateInstallDeliverySeeds = storedDevices.stream()
                .map(storedDevice -> toDeliverySeed(storedDevice, osUpdatePolicyOfMachine))
                .toList();
        List<OsUpdateInstallRequestDevice> notCarriedDevices =
                dispatchCommands(requestId, storedDevices, osUpdateInstallDeliverySeeds);
        closeNotCarried(requestId, notCarriedDevices);
        int deviceCount = storedDevices.size() - notCarriedDevices.size();
        return OsUpdateInstallDispatch.builder()
                .requestId(requestId)
                .deviceCount(deviceCount)
                .createdAt(createdAt)
                .build();
    }

    // A device no policy names restarts when its user does.
    private static OsUpdateInstallDeliverySeed toDeliverySeed(
            OsUpdateInstallRequestDevice osUpdateInstallRequestDevice,
            Function<String, OsUpdatePolicy> osUpdatePolicyOfMachine) {
        String machineId = osUpdateInstallRequestDevice.getMachineId();
        OsUpdatePolicy osUpdatePolicy = osUpdatePolicyOfMachine.apply(machineId);
        Long restartDeadlineSeconds = osUpdatePolicy == null ? null : osUpdatePolicy.getRestartDeadlineSeconds();
        Integer restartCountdownSeconds = osUpdatePolicy == null ? null : osUpdatePolicy.getRestartCountdownSeconds();
        return OsUpdateInstallDeliverySeed.builder()
                .machineId(machineId)
                .requestId(osUpdateInstallRequestDevice.getRequestId())
                .identifiers(osUpdateInstallRequestDevice.getIdentifiers())
                .restartDeadlineSeconds(restartDeadlineSeconds)
                .restartCountdownSeconds(restartCountdownSeconds)
                .startBefore(osUpdateInstallRequestDevice.getStartBefore())
                .issuedAt(osUpdateInstallRequestDevice.getCreatedAt())
                .build();
    }

    // The commands no delivery route carried: the route of the device was there when the devices were picked and
    // is gone now (its agent changed, or the command was switched off).
    // WARNING: a hand-off that failed (Kafka away) closes the commands that did not leave before it fails the
    // request: left SENT they would keep their updates from being sent again for the whole reconnect window. Any
    // other failure does not tell what left: every command is closed, the delivery of one that did leave sets it
    // ACCEPTED afterwards.
    private List<OsUpdateInstallRequestDevice> dispatchCommands(
            String requestId, List<OsUpdateInstallRequestDevice> osUpdateInstallRequestDevices,
            List<OsUpdateInstallDeliverySeed> osUpdateInstallDeliverySeeds) {
        List<DeliverySeed> notCarriedSeeds;
        try {
            notCarriedSeeds = deliveryRouter.dispatchAll(osUpdateInstallDeliverySeeds);
        } catch (DeliveryHandOffFailedException handOffFailed) {
            List<String> notLeftMachineIds = handOffFailed.getMachineIds();
            List<OsUpdateInstallRequestDevice> notLeftDevices =
                    findDevicesOfMachines(osUpdateInstallRequestDevices, notLeftMachineIds);
            closeNotCarried(requestId, notLeftDevices);
            throw handOffFailed;
        } catch (RuntimeException sendBroke) {
            closeNotCarried(requestId, osUpdateInstallRequestDevices);
            throw sendBroke;
        }
        List<String> notCarriedMachineIds = notCarriedSeeds.stream()
                .map(DeliverySeed::getMachineId)
                .toList();
        return findDevicesOfMachines(osUpdateInstallRequestDevices, notCarriedMachineIds);
    }

    // WARNING: only among the commands of one request: one command per device.
    private static List<OsUpdateInstallRequestDevice> findDevicesOfMachines(
            List<OsUpdateInstallRequestDevice> osUpdateInstallRequestDevices, List<String> machineIds) {
        Set<String> askedMachineIds = new HashSet<>(machineIds);
        return osUpdateInstallRequestDevices.stream()
                .filter(osUpdateInstallRequestDevice -> isOfMachines(osUpdateInstallRequestDevice, askedMachineIds))
                .toList();
    }

    private static boolean isOfMachines(OsUpdateInstallRequestDevice osUpdateInstallRequestDevice,
                                        Set<String> machineIds) {
        String machineId = osUpdateInstallRequestDevice.getMachineId();
        return machineIds.contains(machineId);
    }

    // WARNING: the engine has no row of a command that did not leave (no route carried it, or the send broke):
    // left SENT it would read as still on its way to the device.
    private void closeNotCarried(String requestId, List<OsUpdateInstallRequestDevice> notCarriedDevices) {
        if (notCarriedDevices.isEmpty()) {
            return;
        }
        notCarriedDevices.forEach(notCarriedDevice ->
                notCarriedDevice.setStatus(OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED));
        osUpdateInstallRequestDeviceRepository.saveAll(notCarriedDevices);
        int notCarriedCount = notCarriedDevices.size();
        log.warn("OS update install commands that did not leave: requestId={} devices={}",
                requestId, notCarriedCount);
    }
}
