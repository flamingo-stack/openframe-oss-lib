package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.rmm.osupdate.notification.OsUpdateInstallFailedSpec;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateListConfidence;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.nats.rmm.model.OsUpdateInstallResultMessage;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.Policy;
import com.openframe.delivery.track.DeliveryTracker;
import com.openframe.notification.NotificationEmitter;
import com.openframe.notification.NotificationRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static org.springframework.util.CollectionUtils.isEmpty;
import static org.springframework.util.StringUtils.hasText;

@Service
@Slf4j
public class OsUpdateOnDeviceService {

    // Set by the backend: Windows rolled the update back during the restart its install asked for.
    static final String ROLLED_BACK_ERROR_CODE = "ROLLED_BACK";

    private static final Set<OsUpdateOnDeviceStatus> INSTALLABLE_STATUSES =
            EnumSet.of(OsUpdateOnDeviceStatus.NOT_INSTALLED, OsUpdateOnDeviceStatus.FAILED);

    private static final Set<OsUpdateInstallResult> SUCCEEDED_RESULTS =
            EnumSet.of(OsUpdateInstallResult.SUCCEEDED, OsUpdateInstallResult.SUCCEEDED_WITH_ERRORS);

    private static final Set<OsUpdateOnDeviceStatus> INSTALLED_STATUSES =
            EnumSet.of(OsUpdateOnDeviceStatus.RESTART_PENDING, OsUpdateOnDeviceStatus.INSTALLED);

    // FAILED with one of these codes: the agent refused the update before Windows tried it, nothing failed.
    private static final Set<String> REFUSAL_ERROR_CODES = Set.of("NOT_OFFERED", "HIDDEN");
    private static final String EXCLUSION_ERROR_CODE_PREFIX = "EXCLUDED_";
    private static final List<String> UNREADABLE_ONLY = List.of("UNREADABLE");

    // "Fails twice": a single failed install is only sent again, by the policy's next window or a Retry.
    private static final int TOLD_FAILED_INSTALL_COUNT = 2;

    private static final int PAGE_SIZE = 500;
    private static final Limit PAGE_LIMIT = Limit.of(PAGE_SIZE);

    private final OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    private final OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    private final DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    private final DeliveryTracker deliveryTracker;
    private final DeliveryProperties deliveryProperties;
    private final MachineRepository machineRepository;
    private final OsUpdateRepository osUpdateRepository;
    private final NotificationEmitter notificationEmitter;
    private final OsUpdateInstallOutcomeService osUpdateInstallOutcomeService;
    private final OsUpdateInstallMetrics osUpdateInstallMetrics;
    private final AgentAudit agentAudit;

    // WARNING: counted from the moment the device wrote the command down, not from the moment it was sent: a device
    // that is offline gets the command when it is back.
    private final Duration installAnswerTimeout;

    // WARNING: the timeout is annotated here and not on its field: a field annotation is also applied to a mock of
    // this service in a context without Spring Boot's conversions, which cannot read a Duration.
    public OsUpdateOnDeviceService(
            OsUpdateOnDeviceRepository osUpdateOnDeviceRepository,
            OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository,
            DeviceOsUpdateHistoryService deviceOsUpdateHistoryService,
            DeliveryTracker deliveryTracker,
            DeliveryProperties deliveryProperties,
            MachineRepository machineRepository,
            OsUpdateRepository osUpdateRepository,
            NotificationEmitter notificationEmitter,
            OsUpdateInstallOutcomeService osUpdateInstallOutcomeService,
            OsUpdateInstallMetrics osUpdateInstallMetrics,
            AgentAudit agentAudit,
            @Value("${openframe.rmm.os-update.install.answer-timeout:PT5H}") Duration installAnswerTimeout) {
        this.osUpdateOnDeviceRepository = osUpdateOnDeviceRepository;
        this.osUpdateInstallRequestDeviceRepository = osUpdateInstallRequestDeviceRepository;
        this.deviceOsUpdateHistoryService = deviceOsUpdateHistoryService;
        this.deliveryTracker = deliveryTracker;
        this.deliveryProperties = deliveryProperties;
        this.machineRepository = machineRepository;
        this.osUpdateRepository = osUpdateRepository;
        this.notificationEmitter = notificationEmitter;
        this.osUpdateInstallOutcomeService = osUpdateInstallOutcomeService;
        this.osUpdateInstallMetrics = osUpdateInstallMetrics;
        this.agentAudit = agentAudit;
        this.installAnswerTimeout = installAnswerTimeout;
    }

    // pendingUpdates: the device's pending updates as they are stored now. ratedStabilities: the stabilities the
    // report rated; a row of none of them keeps its stored score.
    // WARNING: an installed update stays until its retention ends, whatever the later reports name: a report may
    // carry a shorter history than the one before.
    public void replaceOsUpdateOnDevices(Machine machine, DeviceOsState deviceOsState,
                                       List<DeviceOsPendingUpdate> pendingUpdates,
                                       List<DeviceOsUpdateHistoryEntry> reportedHistoryEntries,
                                       List<OsUpdateStability> ratedStabilities) {
        if (isUnreadableOnly(deviceOsState)) {
            log.debug("OS update rows kept: Windows Update did not answer machineId={}", machine.getMachineId());
            return;
        }
        String tenantId = machine.getTenantId();
        String machineId = machine.getMachineId();
        List<OsUpdateOnDevice> storedOsUpdateOnDevices =
                osUpdateOnDeviceRepository.findByTenantIdAndMachineId(tenantId, machineId);
        Map<String, OsUpdateOnDevice> storedByIdentifier = storedOsUpdateOnDevices.stream()
                .collect(Collectors.toMap(OsUpdateOnDevice::getIdentifier, Function.identity()));
        Map<String, DeviceOsPendingUpdate> pendingByIdentifier = toPendingByIdentifier(deviceOsState, pendingUpdates);
        List<DeviceOsUpdateHistoryEntry> retainedHistoryEntries =
                deviceOsUpdateHistoryService.findWithinRetention(reportedHistoryEntries);
        Map<String, DeviceOsUpdateHistoryEntry> latestSucceededByIdentifier =
                toLatestByIdentifier(retainedHistoryEntries, OsUpdateOnDeviceService::isSucceeded);
        Map<String, DeviceOsUpdateHistoryEntry> latestInstallByIdentifier =
                toLatestByIdentifier(reportedHistoryEntries, OsUpdateOnDeviceService::isInstall);
        Map<String, OsUpdateStability> latestStabilityByIdentifier = ratedStabilities.stream()
                .collect(Collectors.toMap(OsUpdateStability::getIdentifier, Function.identity(),
                        BinaryOperator.maxBy(Comparator.comparing(OsUpdateStability::getInstalledAt))));

        Set<String> identifiers = new LinkedHashSet<>(storedByIdentifier.keySet());
        identifiers.addAll(pendingByIdentifier.keySet());
        identifiers.addAll(latestSucceededByIdentifier.keySet());
        List<OsUpdateOnDevice> osUpdateOnDevices = new ArrayList<>();
        for (String identifier : identifiers) {
            OsUpdateOnDevice storedOsUpdateOnDevice = storedByIdentifier.get(identifier);
            DeviceOsPendingUpdate pendingUpdate = pendingByIdentifier.get(identifier);
            DeviceOsUpdateHistoryEntry latestSucceeded = latestSucceededByIdentifier.get(identifier);
            DeviceOsUpdateHistoryEntry latestInstall = latestInstallByIdentifier.get(identifier);
            OsUpdateStability latestStability = latestStabilityByIdentifier.get(identifier);
            Instant installedAt = toInstalledAt(latestSucceeded, storedOsUpdateOnDevice);
            boolean pendingOrInstalled = pendingUpdate != null || installedAt != null;
            if (pendingOrInstalled) {
                OsUpdateOnDevice osUpdateOnDevice = toOsUpdateOnDevice(machine, deviceOsState, identifier,
                        storedOsUpdateOnDevice, pendingUpdate, installedAt, latestInstall, latestStability);
                osUpdateOnDevices.add(osUpdateOnDevice);
            }
        }

        Set<String> listedIdentifiers = osUpdateOnDevices.stream()
                .map(OsUpdateOnDevice::getIdentifier)
                .collect(Collectors.toSet());
        List<OsUpdateOnDevice> noLongerListed = storedOsUpdateOnDevices.stream()
                .filter(storedOsUpdateOnDevice -> !listedIdentifiers.contains(storedOsUpdateOnDevice.getIdentifier()))
                .toList();
        List<OsUpdateOnDevice> newOrChanged = osUpdateOnDevices.stream()
                .filter(osUpdateOnDevice -> !osUpdateOnDevice.equals(storedByIdentifier.get(osUpdateOnDevice.getIdentifier())))
                .toList();

        osUpdateOnDeviceRepository.deleteAll(noLongerListed);
        osUpdateOnDeviceRepository.saveAll(newOrChanged);
        Instant receivedAt = deviceOsState.getReceivedAt();
        for (OsUpdateOnDevice osUpdateOnDevice : newOrChanged) {
            OsUpdateOnDevice storedOsUpdateOnDevice = storedByIdentifier.get(osUpdateOnDevice.getIdentifier());
            boolean failedBefore = storedOsUpdateOnDevice != null && isFailed(storedOsUpdateOnDevice);
            int failedInstallCountBefore =
                    storedOsUpdateOnDevice == null ? 0 : storedOsUpdateOnDevice.getFailedInstallCount();
            handleOutcome(failedBefore, failedInstallCountBefore, osUpdateOnDevice, receivedAt, null);
            if (hasJustRolledBack(storedOsUpdateOnDevice, osUpdateOnDevice)) {
                osUpdateInstallMetrics.recordRolledBack();
            }
            recordFailedAtRestart(storedOsUpdateOnDevice, osUpdateOnDevice);
        }
        // A failed update the device no longer lists was replaced or withdrawn: its failure is over.
        noLongerListed.stream()
                .filter(OsUpdateOnDeviceService::isFailed)
                .forEach(osUpdateOnDevice -> osUpdateInstallOutcomeService.handle(osUpdateOnDevice,
                        OsUpdateInstallOutcome.Outcome.RECOVERED, receivedAt));
    }

    private void recordFailedAtRestart(OsUpdateOnDevice storedOsUpdateOnDevice, OsUpdateOnDevice osUpdateOnDevice) {
        String requestId = storedOsUpdateOnDevice == null ? null : storedOsUpdateOnDevice.getRestartPendingRequestId();
        if (requestId == null || osUpdateOnDevice.getStatus() != OsUpdateOnDeviceStatus.FAILED) {
            return;
        }
        String osUpdateId = osUpdateIdOf(osUpdateOnDevice);
        osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(requestId, osUpdateOnDevice.getMachineId())
                .ifPresent(command -> agentAudit.recordOsUpdateFailedAtRestart(command, osUpdateId));
    }

    // Returns the number of install commands that stopped being SENT, each by what became of its delivery.
    // WARNING: every run walks all SENT commands page by page: a command still on its way does not hold back the
    // ones after it.
    public int closeSentInstallCommands() {
        OsUpdateInstallRequestDeviceStatus sent = OsUpdateInstallRequestDeviceStatus.SENT;
        List<OsUpdateInstallRequestDevice> page =
                osUpdateInstallRequestDeviceRepository.findByStatusOrderByIdAsc(sent, PAGE_LIMIT);
        int closedCount = closeSentCommandsOfPage(page);
        while (page.size() == PAGE_SIZE) {
            String afterId = page.getLast().getId();
            page = osUpdateInstallRequestDeviceRepository
                    .findByStatusAndIdGreaterThanOrderByIdAsc(sent, afterId, PAGE_LIMIT);
            closedCount += closeSentCommandsOfPage(page);
        }
        return closedCount;
    }

    // Returns the number of updates on devices that stopped waiting for the device's answer.
    public int closeUnansweredInstalls() {
        OsUpdateOnDeviceStatus installing = OsUpdateOnDeviceStatus.INSTALLING;
        Instant now = Instant.now();
        Instant oldestWaited = now.minus(installAnswerTimeout);
        List<OsUpdateOnDevice> page = osUpdateOnDeviceRepository
                .findByStatusAndInstallingSinceBeforeOrderByIdAsc(installing, oldestWaited, PAGE_LIMIT);
        int closedCount = closeUnansweredInstallsOfPage(page, now);
        while (page.size() == PAGE_SIZE) {
            String afterId = page.getLast().getId();
            page = osUpdateOnDeviceRepository.findByStatusAndInstallingSinceBeforeAndIdGreaterThanOrderByIdAsc(
                    installing, oldestWaited, afterId, PAGE_LIMIT);
            closedCount += closeUnansweredInstallsOfPage(page, now);
        }
        return closedCount;
    }

    // osUpdateInstallResultMessage: with a requestId, an identifier and an outcome.
    // WARNING: the device's next OS report rebuilds the row from Windows' own state and stays the source of truth:
    // the result only makes the outcome visible at once. It is applied whatever the row's status, and also to a row
    // with no installRequestId: the cron may not have marked the row INSTALLING yet. A row INSTALLING by another
    // command keeps it: the answer of an older command must not overwrite a newer one. The moment of the outcome is
    // the backend's on purpose: the cron's guard compares it with the delivery's finishedAt.
    public void applyInstallResult(String machineId, OsUpdateInstallResultMessage osUpdateInstallResultMessage,
                                   Instant receivedAt) {
        OsUpdateInstallResultMessage.Outcome outcome = osUpdateInstallResultMessage.getOutcome();
        boolean didNotStart = outcome == OsUpdateInstallResultMessage.Outcome.NOT_STARTED
                || isRefusal(osUpdateInstallResultMessage);
        String errorCode = osUpdateInstallResultMessage.getErrorCode();
        if (didNotStart) {
            closeNotStarted(machineId, osUpdateInstallResultMessage, receivedAt);
            osUpdateInstallMetrics.recordInstallResult(OsUpdateInstallResultMessage.Outcome.NOT_STARTED, errorCode);
            return;
        }
        String requestId = osUpdateInstallResultMessage.getRequestId();
        String identifier = osUpdateInstallResultMessage.getIdentifier();
        Optional<OsUpdateOnDevice> storedOsUpdateOnDevice = osUpdateOnDeviceRepository
                .findByMachineIdAndIdentifier(machineId, identifier)
                .filter(osUpdateOnDevice -> isOfCommand(osUpdateOnDevice, requestId));
        storedOsUpdateOnDevice.ifPresentOrElse(
                osUpdateOnDevice -> saveInstallResult(osUpdateOnDevice, osUpdateInstallResultMessage, receivedAt),
                () -> log.debug("OS update install result: no row of the command requestId={} machineId={} "
                        + "identifier={}", requestId, machineId, identifier));
        Optional<OsUpdateInstallRequestDevice> answeredCommand =
                osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(requestId, machineId);
        String osUpdateId = storedOsUpdateOnDevice.map(this::osUpdateIdOf).orElse(identifier);
        answeredCommand.ifPresent(command -> {
            recordInstallResult(command, osUpdateId, outcome);
            closeAnsweredCommand(command);
        });
        osUpdateInstallMetrics.recordInstallResult(outcome, errorCode);
    }

    private String osUpdateIdOf(OsUpdateOnDevice osUpdateOnDevice) {
        return findOsUpdate(osUpdateOnDevice).map(OsUpdate::getId).orElse(osUpdateOnDevice.getIdentifier());
    }

    private Optional<OsUpdate> findOsUpdate(OsUpdateOnDevice osUpdateOnDevice) {
        return osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(osUpdateOnDevice.getTenantId(),
                        osUpdateOnDevice.getPlatform(), Set.of(osUpdateOnDevice.getIdentifier()))
                .stream()
                .findFirst();
    }

    private void recordInstallResult(OsUpdateInstallRequestDevice command, String osUpdateId,
                                     OsUpdateInstallResultMessage.Outcome outcome) {
        if (outcome == OsUpdateInstallResultMessage.Outcome.FAILED) {
            agentAudit.recordOsUpdateFailed(command, osUpdateId);
        } else {
            agentAudit.recordOsUpdateInstalled(command, osUpdateId);
        }
    }

    // storedOsUpdateOnDevice null = the report is the first to name the update.
    private static boolean hasJustRolledBack(OsUpdateOnDevice storedOsUpdateOnDevice, OsUpdateOnDevice osUpdateOnDevice) {
        boolean restartWasPending = storedOsUpdateOnDevice != null
                && storedOsUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.RESTART_PENDING;
        return restartWasPending
                && osUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.FAILED
                && ROLLED_BACK_ERROR_CODE.equals(osUpdateOnDevice.getLastInstallErrorCode());
    }

    // The device answered, so the command reached it: left SENT until the cron reads the engine's delivery, it would
    // keep a Retry of the failed update refused as "on its way". Closed after the answered row is saved, so the
    // command's other updates are marked INSTALLING and this one is not.
    // WARNING: a write lost to the cron is dropped, not thrown: the cron closed the command, and a thrown result would
    // be applied again and notify its failure twice.
    private void closeAnsweredCommand(OsUpdateInstallRequestDevice command) {
        if (command.getStatus() != OsUpdateInstallRequestDeviceStatus.SENT) {
            return;
        }
        try {
            closeAnswered(command);
        } catch (OptimisticLockingFailureException lostWrite) {
            log.debug("OS update install command closed by the cron requestId={} machineId={}",
                    command.getRequestId(), command.getMachineId());
        }
    }

    private void closeAnswered(OsUpdateInstallRequestDevice sentCommand) {
        markInstalling(sentCommand, sentCommand.getCreatedAt());
        sentCommand.setStatus(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
        osUpdateInstallRequestDeviceRepository.save(sentCommand);
    }

    private static boolean isRefusal(OsUpdateInstallResultMessage osUpdateInstallResultMessage) {
        String errorCode = osUpdateInstallResultMessage.getErrorCode();
        boolean failed = osUpdateInstallResultMessage.getOutcome() == OsUpdateInstallResultMessage.Outcome.FAILED;
        return failed && errorCode != null
                && (REFUSAL_ERROR_CODES.contains(errorCode) || errorCode.startsWith(EXCLUSION_ERROR_CODE_PREFIX));
    }

    private static boolean isOfCommand(OsUpdateOnDevice osUpdateOnDevice, String requestId) {
        String installRequestId = osUpdateOnDevice.getInstallRequestId();
        return installRequestId == null || installRequestId.equals(requestId);
    }

    // The command is closed before the update: left SENT, closeSentInstallCommands would mark the update INSTALLING
    // afterwards. A wrong clock does not pass by itself: the update is FAILED with DEVICE_CLOCK_WRONG, so only the
    // technician's Retry sends it again. Any other reason does: the update goes back to its status before the
    // install and the auto-update sends it in the next window.
    // WARNING: a run of closeSentInstallCommands that read the command before this write still marks the update
    // INSTALLING: it waits for the answer timeout.
    private void closeNotStarted(String machineId, OsUpdateInstallResultMessage osUpdateInstallResultMessage,
                                 Instant receivedAt) {
        String requestId = osUpdateInstallResultMessage.getRequestId();
        String identifier = osUpdateInstallResultMessage.getIdentifier();
        String reason = osUpdateInstallResultMessage.getErrorCode();
        Optional<OsUpdateInstallRequestDevice> answeredCommand =
                osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(requestId, machineId);
        answeredCommand
                .filter(osUpdateInstallRequestDevice -> isOpen(osUpdateInstallRequestDevice.getStatus()))
                .ifPresent(this::saveNotStarted);
        Optional<OsUpdateOnDevice> storedOsUpdateOnDevice =
                osUpdateOnDeviceRepository.findByMachineIdAndIdentifier(machineId, identifier);
        if (OsUpdateInstallResultMessage.DEVICE_CLOCK_WRONG.equals(reason)) {
            storedOsUpdateOnDevice
                    .filter(osUpdateOnDevice -> isWaitingFor(osUpdateOnDevice, requestId))
                    .ifPresent(osUpdateOnDevice -> saveClockWrong(osUpdateOnDevice, receivedAt));
        } else {
            storedOsUpdateOnDevice
                    .filter(osUpdateOnDevice -> isInstallingBy(osUpdateOnDevice, requestId))
                    .ifPresent(this::saveStatusBeforeInstall);
        }
        String osUpdateId = storedOsUpdateOnDevice.map(this::osUpdateIdOf).orElse(identifier);
        answeredCommand.ifPresent(command -> agentAudit.recordOsUpdateNotStarted(command, osUpdateId));
        log.info("OS update install not started requestId={} machineId={} identifier={} reason={}",
                requestId, machineId, identifier, reason);
    }

    // ACCEPTED: the device wrote the command down, which it does before it looks at startBefore.
    private static boolean isOpen(OsUpdateInstallRequestDeviceStatus osUpdateInstallRequestDeviceStatus) {
        return osUpdateInstallRequestDeviceStatus == OsUpdateInstallRequestDeviceStatus.SENT
                || osUpdateInstallRequestDeviceStatus == OsUpdateInstallRequestDeviceStatus.ACCEPTED;
    }

    private void saveNotStarted(OsUpdateInstallRequestDevice osUpdateInstallRequestDevice) {
        osUpdateInstallRequestDevice.setStatus(OsUpdateInstallRequestDeviceStatus.NOT_STARTED);
        osUpdateInstallRequestDeviceRepository.save(osUpdateInstallRequestDevice);
    }

    private static boolean isInstallingBy(OsUpdateOnDevice osUpdateOnDevice, String requestId) {
        boolean installing = osUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.INSTALLING;
        return installing && requestId.equals(osUpdateOnDevice.getInstallRequestId());
    }

    // An update the cron has not marked INSTALLING yet waits for the command too.
    private static boolean isWaitingFor(OsUpdateOnDevice osUpdateOnDevice, String requestId) {
        boolean notMarkedYet = INSTALLABLE_STATUSES.contains(osUpdateOnDevice.getStatus());
        return notMarkedYet || isInstallingBy(osUpdateOnDevice, requestId);
    }

    // WARNING: a wrong clock is told at once, not at the second failure: no install is tried, and the update is not
    // sent again until the technician's Retry.
    private void saveClockWrong(OsUpdateOnDevice osUpdateOnDevice, Instant receivedAt) {
        boolean failedBefore = isFailed(osUpdateOnDevice);
        osUpdateOnDevice.setStatus(OsUpdateOnDeviceStatus.FAILED);
        osUpdateOnDevice.setLastInstallErrorCode(OsUpdateInstallResultMessage.DEVICE_CLOCK_WRONG);
        clearInstall(osUpdateOnDevice);
        setStatusAt(osUpdateOnDevice);
        osUpdateOnDeviceRepository.save(osUpdateOnDevice);
        if (!failedBefore) {
            osUpdateInstallOutcomeService.handle(osUpdateOnDevice, OsUpdateInstallOutcome.Outcome.FAILED, receivedAt);
        }
    }

    private static boolean isClockWrong(OsUpdateOnDevice osUpdateOnDevice) {
        String lastInstallErrorCode = osUpdateOnDevice.getLastInstallErrorCode();
        return OsUpdateInstallResultMessage.DEVICE_CLOCK_WRONG.equals(lastInstallErrorCode);
    }

    private static void clearInstall(OsUpdateOnDevice osUpdateOnDevice) {
        osUpdateOnDevice.setInstallRequestId(null);
        osUpdateOnDevice.setInstallingSince(null);
        osUpdateOnDevice.setInstallStartBefore(null);
    }

    private void saveStatusBeforeInstall(OsUpdateOnDevice osUpdateOnDevice) {
        setStatusBeforeInstall(osUpdateOnDevice);
        osUpdateOnDeviceRepository.save(osUpdateOnDevice);
    }

    private static void setStatusBeforeInstall(OsUpdateOnDevice osUpdateOnDevice) {
        boolean failedBefore = hasFailedInstall(osUpdateOnDevice);
        OsUpdateOnDeviceStatus statusBeforeInstall = failedBefore
                ? OsUpdateOnDeviceStatus.FAILED
                : OsUpdateOnDeviceStatus.NOT_INSTALLED;
        osUpdateOnDevice.setStatus(statusBeforeInstall);
        clearInstall(osUpdateOnDevice);
        setStatusAt(osUpdateOnDevice);
    }

    // WARNING: a write lost to a report of the device or to the cron is thrown, not tried again.
    private void saveInstallResult(OsUpdateOnDevice osUpdateOnDevice,
                                   OsUpdateInstallResultMessage osUpdateInstallResultMessage, Instant receivedAt) {
        boolean failedBefore = isFailed(osUpdateOnDevice);
        int failedInstallCountBefore = osUpdateOnDevice.getFailedInstallCount();
        OsUpdateInstallResultMessage.Outcome outcome = osUpdateInstallResultMessage.getOutcome();
        switch (outcome) {
            case INSTALLED -> markInstalled(osUpdateOnDevice, receivedAt);
            case RESTART_PENDING -> markRestartPending(osUpdateOnDevice);
            case FAILED -> markFailed(osUpdateOnDevice, osUpdateInstallResultMessage, receivedAt);
        }
        String requestId = osUpdateInstallResultMessage.getRequestId();
        boolean restartPending = outcome == OsUpdateInstallResultMessage.Outcome.RESTART_PENDING;
        clearInstall(osUpdateOnDevice);
        osUpdateOnDevice.setRestartPendingRequestId(restartPending ? requestId : null);
        setStatusAt(osUpdateOnDevice);
        osUpdateOnDeviceRepository.save(osUpdateOnDevice);
        handleOutcome(failedBefore, failedInstallCountBefore, osUpdateOnDevice, receivedAt, requestId);
    }

    // failedBefore, failedInstallCountBefore: of the update before the change, osUpdateOnDevice: as saved with it.
    // requestId: of the command whose answer made the change. Null = a report of the device made it.
    // WARNING: a recovery is told after any failure, also one never told: the incident may have been opened by a
    // single failure before the count, and a recovery with no incident open changes nothing.
    private void handleOutcome(boolean failedBefore, int failedInstallCountBefore, OsUpdateOnDevice osUpdateOnDevice,
                               Instant at, String requestId) {
        boolean installed = INSTALLED_STATUSES.contains(osUpdateOnDevice.getStatus());
        if (failedBefore && installed) {
            osUpdateInstallOutcomeService.handle(osUpdateOnDevice, OsUpdateInstallOutcome.Outcome.RECOVERED, at);
            return;
        }
        boolean toldBefore = failedBefore && failedInstallCountBefore >= TOLD_FAILED_INSTALL_COUNT;
        boolean failedTwice = isFailed(osUpdateOnDevice)
                && osUpdateOnDevice.getFailedInstallCount() >= TOLD_FAILED_INSTALL_COUNT;
        if (failedTwice && !toldBefore) {
            tellFailed(osUpdateOnDevice, at, requestId);
        }
    }

    // The policy form: an incident, or with incidents off the notification instead.
    private void tellFailed(OsUpdateOnDevice osUpdateOnDevice, Instant at, String requestId) {
        osUpdateInstallOutcomeService.handle(osUpdateOnDevice, OsUpdateInstallOutcome.Outcome.FAILED, at);
        if (!osUpdateInstallOutcomeService.opensIncident(osUpdateOnDevice)) {
            notifyFailed(osUpdateOnDevice, requestId);
        }
    }

    // WARNING: an update retried after a failure stays failed while INSTALLING: else a retry that fails again would
    // be told as a new failure and one that installs would not be told as recovered.
    private static boolean isFailed(OsUpdateOnDevice osUpdateOnDevice) {
        OsUpdateOnDeviceStatus status = osUpdateOnDevice.getStatus();
        boolean installingAfterFailure =
                status == OsUpdateOnDeviceStatus.INSTALLING && hasFailedInstall(osUpdateOnDevice);
        return status == OsUpdateOnDeviceStatus.FAILED || installingAfterFailure;
    }

    private static boolean hasFailedInstall(OsUpdateOnDevice osUpdateOnDevice) {
        return osUpdateOnDevice.getLastInstallFailedAt() != null || isClockWrong(osUpdateOnDevice);
    }

    // requestId null = no command: the owners are told.
    private void notifyFailed(OsUpdateOnDevice osUpdateOnDevice, String requestId) {
        String machineId = osUpdateOnDevice.getMachineId();
        String requestedBy = requestId == null ? null : osUpdateInstallRequestDeviceRepository
                .findByRequestIdAndMachineId(requestId, machineId)
                .map(OsUpdateInstallRequestDevice::getRequestedBy)
                .orElse(null);
        String deviceName = machineRepository.findByMachineId(machineId)
                .map(OsUpdateOnDeviceService::nameOf)
                .orElse(machineId);
        String identifier = osUpdateOnDevice.getIdentifier();
        Optional<OsUpdate> osUpdate = findOsUpdate(osUpdateOnDevice);
        String osUpdateId = osUpdate.map(OsUpdate::getId).orElse(null);
        String osUpdateName = osUpdate.map(OsUpdateOnDeviceService::nameOf).orElse(identifier);
        OsUpdateInstallFailedSpec.Seed seed = new OsUpdateInstallFailedSpec.Seed(machineId, deviceName, osUpdateId,
                osUpdateName, osUpdateOnDevice.getLastInstallErrorCode(), osUpdateOnDevice.getLastInstallFailedAt(),
                requestedBy);
        notificationEmitter.notify(NotificationRequest.of(seed));
    }

    private static String nameOf(Machine machine) {
        String nickname = machine.getNickname();
        return hasText(nickname) ? nickname : machine.getHostname();
    }

    private static String nameOf(OsUpdate osUpdate) {
        List<String> kbArticleIds = osUpdate.getKbArticleIds();
        if (!isEmpty(kbArticleIds)) {
            return "KB" + kbArticleIds.getFirst();
        }
        String displayName = osUpdate.getDisplayName();
        return hasText(displayName) ? displayName : osUpdate.getIdentifier();
    }

    private static void markInstalled(OsUpdateOnDevice osUpdateOnDevice, Instant installedAt) {
        osUpdateOnDevice.setStatus(OsUpdateOnDeviceStatus.INSTALLED);
        osUpdateOnDevice.setInstalledAt(installedAt);
        osUpdateOnDevice.setPendingSince(null);
        osUpdateOnDevice.setFailedInstallCount(0);
        clearLastFailedInstall(osUpdateOnDevice);
    }

    // WARNING: the failed installs stay counted until the restart: Windows may roll the update back during it, and
    // an update that rolls back at every restart would never fail twice.
    private static void markRestartPending(OsUpdateOnDevice osUpdateOnDevice) {
        osUpdateOnDevice.setStatus(OsUpdateOnDeviceStatus.RESTART_PENDING);
        clearLastFailedInstall(osUpdateOnDevice);
    }

    private static void clearLastFailedInstall(OsUpdateOnDevice osUpdateOnDevice) {
        osUpdateOnDevice.setLastInstallFailedAt(null);
        osUpdateOnDevice.setLastInstallErrorCode(null);
    }

    private static void markFailed(OsUpdateOnDevice osUpdateOnDevice,
                                   OsUpdateInstallResultMessage osUpdateInstallResultMessage, Instant failedAt) {
        String errorCode = osUpdateInstallResultMessage.getErrorCode();
        osUpdateOnDevice.setStatus(OsUpdateOnDeviceStatus.FAILED);
        osUpdateOnDevice.setLastInstallFailedAt(failedAt);
        osUpdateOnDevice.setLastInstallErrorCode(errorCode);
        osUpdateOnDevice.setFailedInstallCount(osUpdateOnDevice.getFailedInstallCount() + 1);
    }

    private int closeSentCommandsOfPage(List<OsUpdateInstallRequestDevice> sentCommands) {
        Map<String, List<OsUpdateInstallRequestDevice>> sentCommandsByRequestId = sentCommands.stream()
                .collect(Collectors.groupingBy(OsUpdateInstallRequestDevice::getRequestId));
        int closedCount = 0;
        for (List<OsUpdateInstallRequestDevice> sentCommandsOfRequest : sentCommandsByRequestId.values()) {
            closedCount += closeSentCommandsOfRequestSafely(sentCommandsOfRequest);
        }
        return closedCount;
    }

    // WARNING: a request whose deliveries cannot be read is skipped, not the run: the other requests still close.
    private int closeSentCommandsOfRequestSafely(List<OsUpdateInstallRequestDevice> sentCommandsOfRequest) {
        try {
            return closeSentCommandsOfRequest(sentCommandsOfRequest);
        } catch (Exception e) {
            OsUpdateInstallRequestDevice anySentCommand = sentCommandsOfRequest.getFirst();
            String requestId = anySentCommand.getRequestId();
            log.error("Could not close the OS update install commands of requestId={}", requestId, e);
            return 0;
        }
    }

    // WARNING: only for the SENT commands of one request, at least one: their deliveries are read in one go.
    private int closeSentCommandsOfRequest(List<OsUpdateInstallRequestDevice> sentCommandsOfRequest) {
        OsUpdateInstallRequestDevice anySentCommand = sentCommandsOfRequest.getFirst();
        String requestId = anySentCommand.getRequestId();
        List<String> machineIds = sentCommandsOfRequest.stream()
                .map(OsUpdateInstallRequestDevice::getMachineId)
                .toList();
        List<MachineDelivery> deliveries =
                deliveryTracker.findAll(DeliveryType.OS_UPDATE_INSTALL, requestId, machineIds);
        Map<String, MachineDelivery> deliveryByMachineId = deliveries.stream()
                .collect(Collectors.toMap(MachineDelivery::getMachineId, Function.identity()));
        int closedCount = 0;
        for (OsUpdateInstallRequestDevice sentCommand : sentCommandsOfRequest) {
            String machineId = sentCommand.getMachineId();
            MachineDelivery delivery = deliveryByMachineId.get(machineId);
            boolean closed = closeSentCommand(sentCommand, delivery);
            if (closed) {
                closedCount++;
            }
        }
        return closedCount;
    }

    // delivery null = the engine has no row of the command.
    // WARNING: a write lost to a report of the device is not tried again: the command stays SENT for the next run.
    private boolean closeSentCommand(OsUpdateInstallRequestDevice sentCommand, MachineDelivery delivery) {
        String requestId = sentCommand.getRequestId();
        String machineId = sentCommand.getMachineId();
        try {
            return closeByDelivery(sentCommand, delivery);
        } catch (OptimisticLockingFailureException lostWrite) {
            log.debug("OS update install command left for the next run requestId={} machineId={}",
                    requestId, machineId);
            return false;
        } catch (Exception e) {
            log.error("Could not close the OS update install command requestId={} machineId={}",
                    requestId, machineId, e);
            return false;
        }
    }

    // WARNING: the rows of the updates are saved before the status of the command: a failure in between leaves the
    // command SENT and the next run does it again (an update already INSTALLING is not picked by findInstallable).
    private boolean closeByDelivery(OsUpdateInstallRequestDevice sentCommand, MachineDelivery delivery) {
        OsUpdateInstallRequestDeviceStatus closedStatus = toClosedStatus(sentCommand, delivery);
        if (closedStatus == null) {
            return false;
        }
        if (closedStatus == OsUpdateInstallRequestDeviceStatus.ACCEPTED) {
            Instant installingSince = toInstallingSince(delivery);
            markInstalling(sentCommand, installingSince);
        }
        sentCommand.setStatus(closedStatus);
        osUpdateInstallRequestDeviceRepository.save(sentCommand);
        return true;
    }

    // Null = the command is still on its way. delivery null = the engine has no row of the command.
    private OsUpdateInstallRequestDeviceStatus toClosedStatus(OsUpdateInstallRequestDevice sentCommand,
                                                              MachineDelivery delivery) {
        if (delivery == null) {
            return toClosedStatusWithoutDelivery(sentCommand);
        }
        DeliveryStatus deliveryStatus = delivery.getStatus();
        return switch (deliveryStatus) {
            case DONE -> OsUpdateInstallRequestDeviceStatus.ACCEPTED;
            case FAILED -> toClosedStatusOfFailed(delivery);
            case CANCELLED -> OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED;
            case PENDING, ACKED -> null;
        };
    }

    // WARNING: AGENT_ERROR alone means the device got the command and refused it: after any other failure the
    // command never reached the device.
    private static OsUpdateInstallRequestDeviceStatus toClosedStatusOfFailed(MachineDelivery delivery) {
        boolean refusedByDevice = delivery.getFailure() == DeliveryFailure.AGENT_ERROR;
        return refusedByDevice
                ? OsUpdateInstallRequestDeviceStatus.REJECTED
                : OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED;
    }

    // Null = the command is still on its way.
    // WARNING: the engine writes its row a moment after the command is stored, and writes none for a command that
    // did not leave: the command waits for the row as long as the delivery waits for a device.
    private OsUpdateInstallRequestDeviceStatus toClosedStatusWithoutDelivery(
            OsUpdateInstallRequestDevice sentCommand) {
        Policy policy = deliveryProperties.resolve(DeliveryType.OS_UPDATE_INSTALL);
        long reconnectWindowSeconds = policy.getReconnectWindowSeconds();
        Instant createdAt = sentCommand.getCreatedAt();
        Instant onTheWayUntil = createdAt.plusSeconds(reconnectWindowSeconds);
        Instant now = Instant.now();
        boolean onTheWay = now.isBefore(onTheWayUntil);
        return onTheWay ? null : OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED;
    }

    private static Instant toInstallingSince(MachineDelivery delivery) {
        Instant finishedAt = delivery.getFinishedAt();
        return finishedAt == null ? Instant.now() : finishedAt;
    }

    private void markInstalling(OsUpdateInstallRequestDevice osUpdateInstallRequestDevice, Instant installingSince) {
        List<OsUpdateOnDevice> namedOsUpdateOnDevices = findInstallable(osUpdateInstallRequestDevice, installingSince);
        String requestId = osUpdateInstallRequestDevice.getRequestId();
        Instant startBefore = osUpdateInstallRequestDevice.getStartBefore();
        for (OsUpdateOnDevice osUpdateOnDevice : namedOsUpdateOnDevices) {
            osUpdateOnDevice.setStatus(OsUpdateOnDeviceStatus.INSTALLING);
            osUpdateOnDevice.setInstallRequestId(requestId);
            osUpdateOnDevice.setInstallingSince(installingSince);
            osUpdateOnDevice.setInstallStartBefore(startBefore);
            setStatusAt(osUpdateOnDevice);
        }
        osUpdateOnDeviceRepository.saveAll(namedOsUpdateOnDevices);
    }

    // The updates the command names that still wait on its device and have no outcome since installingSince.
    private List<OsUpdateOnDevice> findInstallable(OsUpdateInstallRequestDevice osUpdateInstallRequestDevice,
                                                   Instant installingSince) {
        String machineId = osUpdateInstallRequestDevice.getMachineId();
        List<String> identifiers = osUpdateInstallRequestDevice.getIdentifiers();
        Set<String> namedIdentifiers = Set.copyOf(identifiers);
        List<OsUpdateOnDevice> installableOsUpdateOnDevices =
                osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(machineId, INSTALLABLE_STATUSES);
        return installableOsUpdateOnDevices.stream()
                .filter(osUpdateOnDevice -> namedIdentifiers.contains(osUpdateOnDevice.getIdentifier()))
                .filter(osUpdateOnDevice -> !isFailedSince(osUpdateOnDevice, installingSince))
                .toList();
    }

    private int closeUnansweredInstallsOfPage(List<OsUpdateOnDevice> unansweredOsUpdateOnDevices, Instant now) {
        int closedCount = 0;
        for (OsUpdateOnDevice osUpdateOnDevice : unansweredOsUpdateOnDevices) {
            boolean closed = !isAnswerStillDue(osUpdateOnDevice, now) && closeUnansweredInstall(osUpdateOnDevice);
            if (closed) {
                closedCount++;
            }
        }
        return closedCount;
    }

    // A command with a startBefore may start its last batch of installs then: its answer is waited for the answer
    // timeout after that moment, not after installingSince.
    private boolean isAnswerStillDue(OsUpdateOnDevice osUpdateOnDevice, Instant now) {
        Instant installStartBefore = osUpdateOnDevice.getInstallStartBefore();
        if (installStartBefore == null) {
            return false;
        }
        Instant answerDueUntil = installStartBefore.plus(installAnswerTimeout);
        return now.isBefore(answerDueUntil);
    }

    // WARNING: a write lost to a report or a result of the device is not tried again: that write has the newer state.
    private boolean closeUnansweredInstall(OsUpdateOnDevice osUpdateOnDevice) {
        String machineId = osUpdateOnDevice.getMachineId();
        String identifier = osUpdateOnDevice.getIdentifier();
        String requestId = osUpdateOnDevice.getInstallRequestId();
        setStatusBeforeInstall(osUpdateOnDevice);
        try {
            osUpdateOnDeviceRepository.save(osUpdateOnDevice);
            osUpdateInstallMetrics.recordNoAnswer();
            String osUpdateId = osUpdateIdOf(osUpdateOnDevice);
            osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(requestId, machineId)
                    .ifPresent(command -> agentAudit.recordOsUpdateUnanswered(command, osUpdateId, installAnswerTimeout));
            return true;
        } catch (OptimisticLockingFailureException lostWrite) {
            log.debug("OS update install left to the device's newer write machineId={} identifier={}",
                    machineId, identifier);
            return false;
        } catch (Exception e) {
            log.error("Could not close the unanswered OS update install machineId={} identifier={}",
                    machineId, identifier, e);
            return false;
        }
    }

    // WARNING: a failure the device reported after it got the command is already the outcome of that command. Marked
    // INSTALLING, such an update would stay so until the answer timeout: the next reports show nothing new.
    private static boolean isFailedSince(OsUpdateOnDevice osUpdateOnDevice, Instant installingSince) {
        Instant lastInstallFailedAt = osUpdateOnDevice.getLastInstallFailedAt();
        boolean everFailed = lastInstallFailedAt != null;
        return everFailed && lastInstallFailedAt.isAfter(installingSince);
    }

    // WARNING: Windows Update that did not answer says nothing about the updates: removing the rows would drop an
    // install in progress and close a failure as RECOVERED. Old agents report it after every restart with an update.
    private static boolean isUnreadableOnly(DeviceOsState deviceOsState) {
        OsUpdateManageability manageability = deviceOsState.getManageability();
        return manageability != null
                && manageability.getState() == OsUpdateManageabilityState.NOT_MANAGEABLE
                && UNREADABLE_ONLY.equals(manageability.getReasons());
    }

    // WARNING: a device we cannot manage has no pending part here, as in every list and count of pending updates.
    private static Map<String, DeviceOsPendingUpdate> toPendingByIdentifier(DeviceOsState deviceOsState,
                                                                            List<DeviceOsPendingUpdate> pendingUpdates) {
        OsUpdateManageability manageability = deviceOsState.getManageability();
        boolean notManageable = manageability != null
                && manageability.getState() == OsUpdateManageabilityState.NOT_MANAGEABLE;
        if (notManageable) {
            return Map.of();
        }
        return pendingUpdates.stream()
                .collect(Collectors.toMap(DeviceOsPendingUpdate::getIdentifier, Function.identity()));
    }

    // WARNING: of an install and an uninstall at the same moment the install is the latest.
    private static Map<String, DeviceOsUpdateHistoryEntry> toLatestByIdentifier(
            List<DeviceOsUpdateHistoryEntry> historyEntries, Predicate<DeviceOsUpdateHistoryEntry> counted) {
        Comparator<DeviceOsUpdateHistoryEntry> latestLast = Comparator
                .comparing(DeviceOsUpdateHistoryEntry::getInstalledAt)
                .thenComparing(historyEntry -> historyEntry.getOperation() == OsUpdateOperation.INSTALL);
        return historyEntries.stream()
                .filter(counted)
                .collect(Collectors.toMap(DeviceOsUpdateHistoryEntry::getIdentifier, Function.identity(),
                        BinaryOperator.maxBy(latestLast)));
    }

    private static boolean isSucceeded(DeviceOsUpdateHistoryEntry historyEntry) {
        return historyEntry.getOperation() != null && SUCCEEDED_RESULTS.contains(historyEntry.getResult());
    }

    private static boolean isInstall(DeviceOsUpdateHistoryEntry historyEntry) {
        return historyEntry.getOperation() == OsUpdateOperation.INSTALL;
    }

    // WARNING: only for an update that is pending on the device or installed on it (pendingUpdate or installedAt).
    private static OsUpdateOnDevice toOsUpdateOnDevice(Machine machine, DeviceOsState deviceOsState, String identifier,
                                                   OsUpdateOnDevice storedOsUpdateOnDevice,
                                                   DeviceOsPendingUpdate pendingUpdate, Instant installedAt,
                                                   DeviceOsUpdateHistoryEntry latestInstall,
                                                   OsUpdateStability latestStability) {
        String id = storedOsUpdateOnDevice == null ? null : storedOsUpdateOnDevice.getId();
        Instant pendingSince = pendingUpdate == null ? null : pendingUpdate.getDiscoveredAt();
        Instant lastInstallFailedAt = pendingUpdate == null ? null : pendingUpdate.getLastInstallFailedAt();
        boolean fromTheStoredList = isFromTheStoredList(deviceOsState, storedOsUpdateOnDevice);
        boolean rolledBack = !fromTheStoredList && isRolledBack(storedOsUpdateOnDevice, pendingUpdate);
        OsUpdateOnDeviceStatus reportedStatus = rolledBack
                ? OsUpdateOnDeviceStatus.FAILED
                : toStatus(pendingUpdate, storedOsUpdateOnDevice);
        boolean statusKept = fromTheStoredList
                || isStatusKept(storedOsUpdateOnDevice, reportedStatus, lastInstallFailedAt);
        OsUpdateOnDeviceStatus status = statusKept ? storedOsUpdateOnDevice.getStatus() : reportedStatus;
        String lastInstallErrorCode = statusKept
                ? storedOsUpdateOnDevice.getLastInstallErrorCode()
                : toLastInstallErrorCode(rolledBack, lastInstallFailedAt, latestInstall, storedOsUpdateOnDevice);
        Instant reportedFailedAt = rolledBack ? deviceOsState.getReceivedAt() : lastInstallFailedAt;
        Instant keptOrReportedFailedAt =
                statusKept ? storedOsUpdateOnDevice.getLastInstallFailedAt() : reportedFailedAt;
        String installRequestId = statusKept ? storedOsUpdateOnDevice.getInstallRequestId() : null;
        Instant installingSince = statusKept ? storedOsUpdateOnDevice.getInstallingSince() : null;
        Instant installStartBefore = statusKept ? storedOsUpdateOnDevice.getInstallStartBefore() : null;
        boolean restartStillPending = storedOsUpdateOnDevice != null
                && status == OsUpdateOnDeviceStatus.RESTART_PENDING;
        String restartPendingRequestId =
                restartStillPending ? storedOsUpdateOnDevice.getRestartPendingRequestId() : null;
        Long version = storedOsUpdateOnDevice == null ? null : storedOsUpdateOnDevice.getVersion();
        int failedInstallCount = toFailedInstallCount(storedOsUpdateOnDevice, status);
        Double stabilityScore = toStabilityScore(latestStability, storedOsUpdateOnDevice);
        return OsUpdateOnDevice.builder()
                .id(id)
                .version(version)
                .tenantId(machine.getTenantId())
                .machineId(machine.getMachineId())
                .organizationId(machine.getOrganizationId())
                .platform(deviceOsState.getPlatform())
                .osProductName(deviceOsState.getOsProductName())
                .identifier(identifier)
                .stabilityScore(stabilityScore)
                .status(status)
                .statusAt(toStatusAt(status, installedAt, keptOrReportedFailedAt))
                .pendingSince(pendingSince)
                .installedAt(installedAt)
                .lastInstallFailedAt(keptOrReportedFailedAt)
                .lastInstallErrorCode(lastInstallErrorCode)
                .failedInstallCount(failedInstallCount)
                .installRequestId(installRequestId)
                .installingSince(installingSince)
                .installStartBefore(installStartBefore)
                .restartPendingRequestId(restartPendingRequestId)
                .build();
    }

    // latestStability null = the report rated no install of the update: the stored score stays.
    private static Double toStabilityScore(OsUpdateStability latestStability,
                                           OsUpdateOnDevice storedOsUpdateOnDevice) {
        if (latestStability != null) {
            return latestStability.getScore();
        }
        return storedOsUpdateOnDevice == null ? null : storedOsUpdateOnDevice.getStabilityScore();
    }

    private static Instant toStatusAt(OsUpdateOnDeviceStatus status, Instant installedAt,
                                      Instant lastInstallFailedAt) {
        return status == OsUpdateOnDeviceStatus.FAILED ? lastInstallFailedAt : installedAt;
    }

    private static void setStatusAt(OsUpdateOnDevice osUpdateOnDevice) {
        Instant statusAt = toStatusAt(osUpdateOnDevice.getStatus(), osUpdateOnDevice.getInstalledAt(),
                osUpdateOnDevice.getLastInstallFailedAt());
        osUpdateOnDevice.setStatusAt(statusAt);
    }

    // WARNING: a failure a report shows of an update that was INSTALLING or FAILED is not counted: the answer of the
    // command counts it, and a failure Windows dates later may still be the same one, by the device's clock.
    private static int toFailedInstallCount(OsUpdateOnDevice storedOsUpdateOnDevice, OsUpdateOnDeviceStatus status) {
        if (status == OsUpdateOnDeviceStatus.INSTALLED) {
            return 0;
        }
        int storedCount = storedOsUpdateOnDevice == null ? 0 : storedOsUpdateOnDevice.getFailedInstallCount();
        boolean countedByTheAnswer = storedOsUpdateOnDevice != null
                && (storedOsUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.INSTALLING
                || storedOsUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.FAILED);
        boolean newFailure = status == OsUpdateOnDeviceStatus.FAILED && !countedByTheAnswer;
        return newFailure ? storedCount + 1 : storedCount;
    }

    // WARNING: a report keeps the status the backend set while it shows nothing new of the update: INSTALLING until
    // the outcome of the command, FAILED (by an install result or DEVICE_CLOCK_WRONG) until Windows installs the
    // update or fails it later. Windows may know nothing of a failure the agent reported: back to NOT_INSTALLED,
    // the update would never be told as recovered.
    // WARNING: a report whose pending updates are not CONFIRMED brings back the stored list, not what the device
    // has now: a status read from it would put an installed update back to NOT_INSTALLED and the policy would
    // send its install again. The stored status stays until a confirmed list.
    private static boolean isFromTheStoredList(DeviceOsState deviceOsState, OsUpdateOnDevice storedOsUpdateOnDevice) {
        return storedOsUpdateOnDevice != null
                && deviceOsState.getPendingUpdatesConfidence() != OsUpdateListConfidence.CONFIRMED;
    }

    private static boolean isStatusKept(OsUpdateOnDevice storedOsUpdateOnDevice,
                                        OsUpdateOnDeviceStatus reportedStatus, Instant lastInstallFailedAt) {
        boolean setByTheBackend = storedOsUpdateOnDevice != null
                && (storedOsUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.INSTALLING
                || storedOsUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.FAILED);
        return setByTheBackend && isUnchangedSince(storedOsUpdateOnDevice, reportedStatus, lastInstallFailedAt);
    }

    // The report shows the update still waiting, with no failed install later than the stored one.
    private static boolean isUnchangedSince(OsUpdateOnDevice storedOsUpdateOnDevice,
                                            OsUpdateOnDeviceStatus reportedStatus, Instant lastInstallFailedAt) {
        Instant storedLastInstallFailedAt = storedOsUpdateOnDevice.getLastInstallFailedAt();
        boolean failedLater = lastInstallFailedAt != null
                && (storedLastInstallFailedAt == null || lastInstallFailedAt.isAfter(storedLastInstallFailedAt));
        return INSTALLABLE_STATUSES.contains(reportedStatus) && !failedLater;
    }

    // WARNING: a report may carry a shorter history than the one before: without a later successful install or
    // uninstall in it the stored install stays.
    private static Instant toInstalledAt(DeviceOsUpdateHistoryEntry latestSucceeded,
                                         OsUpdateOnDevice storedOsUpdateOnDevice) {
        Instant storedInstalledAt = storedOsUpdateOnDevice == null ? null : storedOsUpdateOnDevice.getInstalledAt();
        boolean laterReported = latestSucceeded != null
                && (storedInstalledAt == null || !latestSucceeded.getInstalledAt().isBefore(storedInstalledAt));
        if (!laterReported) {
            return storedInstalledAt;
        }
        return latestSucceeded.getOperation() == OsUpdateOperation.INSTALL ? latestSucceeded.getInstalledAt() : null;
    }

    // lastInstallFailedAt is the time of the device's latest install when that install failed.
    // WARNING: the failed install may be missing from this report: then the code stored with the same failure stays.
    private static String toLastInstallErrorCode(boolean rolledBack, Instant lastInstallFailedAt,
                                                 DeviceOsUpdateHistoryEntry latestInstall,
                                                 OsUpdateOnDevice storedOsUpdateOnDevice) {
        if (rolledBack) {
            return ROLLED_BACK_ERROR_CODE;
        }
        if (lastInstallFailedAt == null) {
            return null;
        }
        if (latestInstall != null && lastInstallFailedAt.equals(latestInstall.getInstalledAt())) {
            return latestInstall.getErrorCode();
        }
        boolean sameFailureStored = storedOsUpdateOnDevice != null
                && lastInstallFailedAt.equals(storedOsUpdateOnDevice.getLastInstallFailedAt());
        return sameFailureStored ? storedOsUpdateOnDevice.getLastInstallErrorCode() : null;
    }

    // An update the device installed up to its restart that is waiting again after the restart, with no failure in
    // Windows' history: Windows rolled it back during the restart.
    // WARNING: Windows may write no failed install for a rollback: without this the update would only go back to
    // NOT_INSTALLED, with no incident and nothing for the technician to see.
    private static boolean isRolledBack(OsUpdateOnDevice storedOsUpdateOnDevice, DeviceOsPendingUpdate pendingUpdate) {
        boolean restartPendingStored = storedOsUpdateOnDevice != null
                && storedOsUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.RESTART_PENDING;
        return restartPendingStored && pendingUpdate != null
                && Boolean.FALSE.equals(pendingUpdate.getRebootRequired())
                && pendingUpdate.getLastInstallFailedAt() == null;
    }

    // WARNING: a stored RESTART_PENDING stays while Windows still asks for the restart: an update installed after an
    // earlier failure keeps that failure as its latest install in Windows' history until the restart, and read as
    // FAILED it would reopen the incident its install just resolved.
    private static OsUpdateOnDeviceStatus toStatus(DeviceOsPendingUpdate pendingUpdate,
                                                   OsUpdateOnDevice storedOsUpdateOnDevice) {
        if (pendingUpdate == null) {
            return OsUpdateOnDeviceStatus.INSTALLED;
        }
        boolean rebootRequired = Boolean.TRUE.equals(pendingUpdate.getRebootRequired());
        boolean restartPendingStored = storedOsUpdateOnDevice != null
                && storedOsUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.RESTART_PENDING;
        if (rebootRequired && restartPendingStored) {
            return OsUpdateOnDeviceStatus.RESTART_PENDING;
        }
        if (pendingUpdate.getLastInstallFailedAt() != null) {
            return OsUpdateOnDeviceStatus.FAILED;
        }
        return rebootRequired ? OsUpdateOnDeviceStatus.RESTART_PENDING : OsUpdateOnDeviceStatus.NOT_INSTALLED;
    }
}
