package com.openframe.data.nats.osupdate;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateType;
import com.openframe.data.nats.delivery.OsUpdateInstallDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.delivery.route.NatsAudit;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateIdentifiersOfMachine;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.dispatch.DeliveryHandOffFailedException;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.delivery.track.DeliveryTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

// Install commands of the technician's buttons and of the policy auto-update.
@Slf4j
@Service
@ConditionalOnProperty(name = {"openframe.rmm.os-update.enabled", "spring.cloud.stream.enabled"}, havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateInstallDispatchService {

    private final OsUpdateRepository osUpdateRepository;
    private final OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final MachineRepository machineRepository;
    private final DeliveryRouter deliveryRouter;
    private final DeliveryProperties deliveryProperties;
    private final DeliveryTracker deliveryTracker;
    private final TenantIdProvider tenantIdProvider;
    private final NatsAudit natsAudit;

    public List<OsUpdateIdentifiersOfMachine> toIdentifiersOfMachines(List<OsUpdateOnDevice> osUpdateOnDevices) {
        return osUpdateOnDevices.stream()
                .collect(Collectors.groupingBy(OsUpdateOnDevice::getMachineId))
                .values().stream()
                .map(OsUpdateInstallDispatchService::toIdentifiersOfMachine)
                .toList();
    }

    // machineId null = more than one device was asked.
    public List<OsUpdateIdentifiersOfMachine> findSendable(List<OsUpdateIdentifiersOfMachine> waiting,
                                                           String machineId) {
        List<OsUpdateIdentifiersOfMachine> allowed =
                findAllowed(waiting, OsUpdateInstallDispatchService::isAllowedToTechnician);
        List<OsUpdateInstallRequestDevice> commandsOnTheWay = findCommandsOnTheWay(machineId);
        return findReachableNotOnTheWay(allowed, commandsOnTheWay);
    }

    public List<OsUpdateIdentifiersOfMachine> findSendableOfPolicy(List<OsUpdateIdentifiersOfMachine> waiting,
                                                                   Instant releasedBefore) {
        Predicate<OsUpdate> allowedOsUpdate = osUpdate -> isAllowedToPolicy(osUpdate, releasedBefore);
        List<OsUpdateIdentifiersOfMachine> allowed = findAllowed(waiting, allowedOsUpdate);
        Set<String> machineIds = toMachineIds(allowed);
        List<OsUpdateInstallRequestDevice> commandsOnTheWay = findCommandsOnTheWayOfMachines(machineIds);
        return findReachableNotOnTheWay(allowed, commandsOnTheWay);
    }

    // requestedBy: User.id of the technician who asked for the install.
    public OsUpdateInstallDispatch dispatch(List<OsUpdateIdentifiersOfMachine> sendable, String requestedBy) {
        Map<String, OsUpdatePolicy> osUpdatePolicyByMachineId = findOsUpdatePolicyByMachineId(sendable);
        String requestId = UUID.randomUUID().toString();
        Instant createdAt = Instant.now();
        Map<String, Instant> noStartBefore = Map.of();
        List<OsUpdateInstallRequestDevice> commands = toCommands(sendable, requestId, createdAt, noStartBefore);
        commands.forEach(command -> command.setRequestedBy(requestedBy));
        return dispatch(requestId, createdAt, commands, osUpdatePolicyByMachineId::get);
    }

    public OsUpdateInstallDispatch dispatchOfPolicy(List<OsUpdateIdentifiersOfMachine> sendable,
                                                    OsUpdatePolicy osUpdatePolicy,
                                                    Map<String, Instant> startBeforeByMachineId) {
        List<String> machineIds = sendable.stream()
                .map(OsUpdateIdentifiersOfMachine::getMachineId)
                .toList();
        return natsAudit.installOsUpdatesOfPolicy(osUpdatePolicy, machineIds,
                () -> sendOfPolicy(sendable, osUpdatePolicy, startBeforeByMachineId));
    }

    private OsUpdateInstallDispatch sendOfPolicy(List<OsUpdateIdentifiersOfMachine> sendable,
                                                 OsUpdatePolicy osUpdatePolicy,
                                                 Map<String, Instant> startBeforeByMachineId) {
        String requestId = UUID.randomUUID().toString();
        Instant createdAt = Instant.now();
        List<OsUpdateInstallRequestDevice> commands =
                toCommands(sendable, requestId, createdAt, startBeforeByMachineId);
        return dispatch(requestId, createdAt, commands, machineId -> osUpdatePolicy);
    }

    private static boolean isAllowedToTechnician(OsUpdate osUpdate) {
        if (osUpdate == null) {
            return true;
        }
        return osUpdate.getSkippedAt() == null && !isRefusedByTheAgent(osUpdate);
    }

    private static boolean isAllowedToPolicy(OsUpdate osUpdate, Instant releasedBefore) {
        boolean notSendable = osUpdate == null || osUpdate.getSkippedAt() != null || isRefusedByTheAgent(osUpdate);
        if (notSendable) {
            return false;
        }
        Instant publishedAt = osUpdate.getPublishedAt();
        Instant releasedAt = publishedAt == null ? osUpdate.getFirstSeenAt() : publishedAt;
        return releasedAt != null && releasedAt.isBefore(releasedBefore);
    }

    // WARNING: the agent never installs these (os_updates/update/plan.rs of the client) and refuses every command
    // that names them; a change of its rule goes here too.
    private static boolean isRefusedByTheAgent(OsUpdate osUpdate) {
        return osUpdate.getUpdateType() == OsUpdateType.DRIVER
                || osUpdate.getClassification() == OsUpdateClassification.OS_VERSION
                || Boolean.TRUE.equals(osUpdate.getBrowseOnly())
                || Boolean.TRUE.equals(osUpdate.getCanRequestUserInput())
                || Boolean.FALSE.equals(osUpdate.getEulaAccepted());
    }

    private List<OsUpdateIdentifiersOfMachine> findAllowed(List<OsUpdateIdentifiersOfMachine> waiting,
                                                           Predicate<OsUpdate> allowedOsUpdate) {
        Map<OsPlatform, Map<String, OsUpdate>> osUpdatesByPlatform = findOsUpdatesByPlatform(waiting);
        return keepIdentifiers(waiting, (waitingOfMachine, identifier) -> {
            OsUpdate osUpdate = osUpdatesByPlatform.get(waitingOfMachine.getPlatform()).get(identifier);
            return allowedOsUpdate.test(osUpdate);
        });
    }

    private Map<OsPlatform, Map<String, OsUpdate>> findOsUpdatesByPlatform(List<OsUpdateIdentifiersOfMachine> waiting) {
        String tenantId = tenantIdProvider.getTenantId();
        Map<OsPlatform, Set<String>> identifiersByPlatform = waiting.stream()
                .collect(Collectors.groupingBy(OsUpdateIdentifiersOfMachine::getPlatform,
                        Collectors.flatMapping(waitingOfMachine -> waitingOfMachine.getIdentifiers().stream(),
                                Collectors.toSet())));
        Map<OsPlatform, Map<String, OsUpdate>> osUpdatesByPlatform = new EnumMap<>(OsPlatform.class);
        identifiersByPlatform.forEach((platform, identifiers) -> {
            List<OsUpdate> osUpdates =
                    osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(tenantId, platform, identifiers);
            Map<String, OsUpdate> osUpdateByIdentifier = osUpdates.stream()
                    .collect(Collectors.toMap(OsUpdate::getIdentifier, Function.identity()));
            osUpdatesByPlatform.put(platform, osUpdateByIdentifier);
        });
        return osUpdatesByPlatform;
    }

    private List<OsUpdateIdentifiersOfMachine> findReachableNotOnTheWay(
            List<OsUpdateIdentifiersOfMachine> allowed, List<OsUpdateInstallRequestDevice> commandsOnTheWay) {
        Map<String, Set<String>> identifiersOnTheWayByMachineId = commandsOnTheWay.stream()
                .collect(Collectors.groupingBy(OsUpdateInstallRequestDevice::getMachineId,
                        Collectors.flatMapping(commandOnTheWay -> commandOnTheWay.getIdentifiers().stream(),
                                Collectors.toSet())));
        List<OsUpdateIdentifiersOfMachine> notOnTheWay = keepIdentifiers(allowed, (allowedOfMachine, identifier) -> {
            Set<String> identifiersOnTheWay =
                    identifiersOnTheWayByMachineId.getOrDefault(allowedOfMachine.getMachineId(), Set.of());
            return !identifiersOnTheWay.contains(identifier);
        });
        Set<String> notOnTheWayMachineIds = toMachineIds(notOnTheWay);
        Set<String> connectedMachineIds = findConnectedMachineIds(notOnTheWayMachineIds);
        Set<String> reachableMachineIds =
                deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, connectedMachineIds);
        return notOnTheWay.stream()
                .filter(notOnTheWayOfMachine -> reachableMachineIds.contains(notOnTheWayOfMachine.getMachineId()))
                .toList();
    }

    // WARNING: an archived or a pending-deletion device keeps its OS rows and its policy: only the status of the
    // machine tells it gets no command. OFFLINE is connected: the delivery waits for the device.
    private Set<String> findConnectedMachineIds(Set<String> machineIds) {
        if (machineIds.isEmpty()) {
            return Set.of();
        }
        return machineRepository.findMachineIdsByMachineIdInAndStatusIn(machineIds, DeviceStatus.CONNECTED).stream()
                .map(MachineIdView::getMachineId)
                .collect(Collectors.toSet());
    }

    // A device with no identifier left is dropped.
    private static List<OsUpdateIdentifiersOfMachine> keepIdentifiers(
            List<OsUpdateIdentifiersOfMachine> identifiersOfMachines,
            BiPredicate<OsUpdateIdentifiersOfMachine, String> kept) {
        List<OsUpdateIdentifiersOfMachine> keptOfMachines = new ArrayList<>();
        for (OsUpdateIdentifiersOfMachine identifiersOfMachine : identifiersOfMachines) {
            List<String> keptIdentifiers = identifiersOfMachine.getIdentifiers().stream()
                    .filter(identifier -> kept.test(identifiersOfMachine, identifier))
                    .toList();
            if (!keptIdentifiers.isEmpty()) {
                keptOfMachines.add(OsUpdateIdentifiersOfMachine.builder()
                        .machineId(identifiersOfMachine.getMachineId())
                        .platform(identifiersOfMachine.getPlatform())
                        .identifiers(keptIdentifiers)
                        .build());
            }
        }
        return keptOfMachines;
    }

    private List<OsUpdateInstallRequestDevice> findCommandsOnTheWay(String machineId) {
        Instant now = Instant.now();
        Instant sentAfter = findOldestOnTheWay(now);
        List<OsUpdateInstallRequestDevice> sentCommands = machineId == null
                ? osUpdateInstallRequestDeviceRepository
                        .findByStatusAndCreatedAtAfter(OsUpdateInstallRequestDeviceStatus.SENT, sentAfter)
                : osUpdateInstallRequestDeviceRepository.findByStatusAndMachineIdAndCreatedAtAfter(
                        OsUpdateInstallRequestDeviceStatus.SENT, machineId, sentAfter);
        withdrawPassed(sentCommands, now);
        return keepStartable(sentCommands, now);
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
        withdrawPassed(sentCommands, now);
        return keepStartable(sentCommands, now);
    }

    // WARNING: a SENT command older than the reconnect window is not on its way any more: a send that broke
    // half-way leaves SENT commands no delivery stands behind.
    private Instant findOldestOnTheWay(Instant now) {
        long reconnectWindowSeconds =
                deliveryProperties.resolve(DeliveryType.OS_UPDATE_INSTALL).getReconnectWindowSeconds();
        return now.minusSeconds(reconnectWindowSeconds);
    }

    // WARNING: a command of a window that passed is no longer on its way, so the next window sends a new one; the
    // engine would still hold the old one for an offline device and publish both when it comes back.
    private void withdrawPassed(List<OsUpdateInstallRequestDevice> sentCommands, Instant now) {
        sentCommands.stream()
                .filter(sentCommand -> !isStartable(sentCommand, now))
                .forEach(this::withdraw);
    }

    private void withdraw(OsUpdateInstallRequestDevice passedCommand) {
        boolean withdrawn = deliveryTracker.cancelUndelivered(DeliveryType.OS_UPDATE_INSTALL,
                passedCommand.getRequestId(), passedCommand.getMachineId(), "its install window passed");
        if (withdrawn) {
            natsAudit.recordInstallWindowPassed(passedCommand);
        }
    }

    private static List<OsUpdateInstallRequestDevice> keepStartable(List<OsUpdateInstallRequestDevice> sentCommands,
                                                                    Instant now) {
        return sentCommands.stream()
                .filter(sentCommand -> isStartable(sentCommand, now))
                .toList();
    }

    private static boolean isStartable(OsUpdateInstallRequestDevice sentCommand, Instant now) {
        Instant startBefore = sentCommand.getStartBefore();
        return startBefore == null || now.isBefore(startBefore);
    }

    private Map<String, OsUpdatePolicy> findOsUpdatePolicyByMachineId(List<OsUpdateIdentifiersOfMachine> sendable) {
        String tenantId = tenantIdProvider.getTenantId();
        Map<String, OsUpdatePolicy> osUpdatePolicyById =
                osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(tenantId).stream()
                        .collect(Collectors.toMap(OsUpdatePolicy::getId, Function.identity()));
        List<String> machineIds = sendable.stream()
                .map(OsUpdateIdentifiersOfMachine::getMachineId)
                .toList();
        List<DeviceOsState> deviceOsStates = deviceOsStateRepository.findByTenantIdAndMachineIdIn(tenantId, machineIds);
        Map<String, OsUpdatePolicy> osUpdatePolicyByMachineId = new HashMap<>();
        for (DeviceOsState deviceOsState : deviceOsStates) {
            String osUpdatePolicyId = deviceOsState.getOsUpdatePolicyId();
            if (osUpdatePolicyId != null && osUpdatePolicyById.containsKey(osUpdatePolicyId)) {
                osUpdatePolicyByMachineId.put(deviceOsState.getMachineId(), osUpdatePolicyById.get(osUpdatePolicyId));
            }
        }
        return osUpdatePolicyByMachineId;
    }

    private List<OsUpdateInstallRequestDevice> toCommands(List<OsUpdateIdentifiersOfMachine> sendable,
                                                          String requestId, Instant createdAt,
                                                          Map<String, Instant> startBeforeByMachineId) {
        return sendable.stream()
                .map(sendableOfMachine -> toCommand(sendableOfMachine, requestId, createdAt, startBeforeByMachineId))
                .toList();
    }

    // osUpdatePolicyOfMachine: null for a device no policy names.
    // WARNING: every command is stored before anything is sent: a device may answer before the hand-off ends.
    private OsUpdateInstallDispatch dispatch(String requestId, Instant createdAt,
                                             List<OsUpdateInstallRequestDevice> commands,
                                             Function<String, OsUpdatePolicy> osUpdatePolicyOfMachine) {
        List<OsUpdateInstallRequestDevice> storedCommands = osUpdateInstallRequestDeviceRepository.saveAll(commands);
        List<OsUpdateInstallDeliverySeed> seeds = storedCommands.stream()
                .map(storedCommand -> toDeliverySeed(storedCommand, osUpdatePolicyOfMachine))
                .toList();
        List<OsUpdateInstallRequestDevice> notCarriedCommands = dispatchCommands(requestId, storedCommands, seeds);
        closeNotCarried(requestId, notCarriedCommands);
        int deviceCount = storedCommands.size() - notCarriedCommands.size();
        return OsUpdateInstallDispatch.builder()
                .requestId(requestId)
                .deviceCount(deviceCount)
                .createdAt(createdAt)
                .build();
    }

    private OsUpdateInstallRequestDevice toCommand(OsUpdateIdentifiersOfMachine sendableOfMachine, String requestId,
                                                   Instant createdAt, Map<String, Instant> startBeforeByMachineId) {
        String machineId = sendableOfMachine.getMachineId();
        return OsUpdateInstallRequestDevice.builder()
                .tenantId(tenantIdProvider.getTenantId())
                .requestId(requestId)
                .machineId(machineId)
                .identifiers(sendableOfMachine.getIdentifiers())
                .status(OsUpdateInstallRequestDeviceStatus.SENT)
                .createdAt(createdAt)
                .startBefore(startBeforeByMachineId.get(machineId))
                .parentEventId(natsAudit.parentEventId())
                .rootEventId(natsAudit.rootEventId())
                .build();
    }

    private static OsUpdateInstallDeliverySeed toDeliverySeed(
            OsUpdateInstallRequestDevice command, Function<String, OsUpdatePolicy> osUpdatePolicyOfMachine) {
        String machineId = command.getMachineId();
        OsUpdatePolicy osUpdatePolicy = osUpdatePolicyOfMachine.apply(machineId);
        Long restartDeadlineSeconds = osUpdatePolicy == null ? null : osUpdatePolicy.getRestartDeadlineSeconds();
        Integer restartCountdownSeconds = osUpdatePolicy == null ? null : osUpdatePolicy.getRestartCountdownSeconds();
        return OsUpdateInstallDeliverySeed.builder()
                .machineId(machineId)
                .requestId(command.getRequestId())
                .identifiers(command.getIdentifiers())
                .restartDeadlineSeconds(restartDeadlineSeconds)
                .restartCountdownSeconds(restartCountdownSeconds)
                .startBefore(command.getStartBefore())
                .build();
    }

    // Returns the commands no delivery route carried.
    // WARNING: on a failed hand-off the commands that did not leave are closed before the failure is thrown: left
    // SENT they would block their updates for the whole reconnect window.
    private List<OsUpdateInstallRequestDevice> dispatchCommands(String requestId,
                                                                List<OsUpdateInstallRequestDevice> commands,
                                                                List<OsUpdateInstallDeliverySeed> seeds) {
        List<DeliverySeed> notCarriedSeeds;
        try {
            notCarriedSeeds = deliveryRouter.dispatchAll(seeds);
        } catch (DeliveryHandOffFailedException handOffFailed) {
            List<OsUpdateInstallRequestDevice> notLeftCommands =
                    findCommandsOfMachines(commands, handOffFailed.getMachineIds());
            closeNotCarried(requestId, notLeftCommands);
            throw handOffFailed;
        } catch (RuntimeException sendBroke) {
            closeNotCarried(requestId, commands);
            throw sendBroke;
        }
        List<String> notCarriedMachineIds = notCarriedSeeds.stream()
                .map(DeliverySeed::getMachineId)
                .toList();
        return findCommandsOfMachines(commands, notCarriedMachineIds);
    }

    private static List<OsUpdateInstallRequestDevice> findCommandsOfMachines(
            List<OsUpdateInstallRequestDevice> commands, Collection<String> machineIds) {
        Set<String> machineIdSet = Set.copyOf(machineIds);
        return commands.stream()
                .filter(command -> machineIdSet.contains(command.getMachineId()))
                .toList();
    }

    private void closeNotCarried(String requestId, List<OsUpdateInstallRequestDevice> notCarriedCommands) {
        if (notCarriedCommands.isEmpty()) {
            return;
        }
        notCarriedCommands.forEach(command -> command.setStatus(OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED));
        osUpdateInstallRequestDeviceRepository.saveAll(notCarriedCommands);
        log.warn("OS update install commands that did not leave: requestId={} devices={}",
                requestId, notCarriedCommands.size());
    }

    private static Set<String> toMachineIds(List<OsUpdateIdentifiersOfMachine> identifiersOfMachines) {
        return identifiersOfMachines.stream()
                .map(OsUpdateIdentifiersOfMachine::getMachineId)
                .collect(Collectors.toSet());
    }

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
}
