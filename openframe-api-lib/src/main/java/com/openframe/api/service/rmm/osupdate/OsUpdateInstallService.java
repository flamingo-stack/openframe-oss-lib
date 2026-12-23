package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallRequestResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.nats.osupdate.OsUpdateInstallDispatch;
import com.openframe.data.nats.osupdate.OsUpdateInstallDispatchService;
import com.openframe.data.repository.rmm.osupdate.OsUpdateIdentifiersOfMachine;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_INSTALL;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_RETRY;
import static com.openframe.data.document.audit.AuditDetailKey.DEVICE_COUNT;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.OS_UPDATE_ID;
import static com.openframe.data.document.audit.AuditDetailKey.REQUEST_ID;
import static org.springframework.util.CollectionUtils.isEmpty;

// A technician's install: Install, Update All and Retry.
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
    private final DeviceService deviceService;
    private final OsUpdateInstallDispatchService osUpdateInstallDispatchService;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;

    // requestedBy: User.id of the technician who asked for the install.
    @Audited(action = OS_UPDATE_INSTALL, compare = false, targetId = "#osUpdateInstallInput.machineId",
            details = {
                    @AuditDetail(key = OS_UPDATE_ID, value = "#osUpdateInstallInput.osUpdateId"),
                    @AuditDetail(key = ORGANIZATION_IDS, value = "#osUpdateInstallInput.organizationIds"),
                    @AuditDetail(key = REQUEST_ID, value = "#result.id"),
                    @AuditDetail(key = DEVICE_COUNT,
                            value = "#osUpdateInstallInput.machineId == null ? #result?.deviceCount : null")})
    public OsUpdateInstallRequestResponse installOsUpdates(OsUpdateInstallInput osUpdateInstallInput,
                                                           String requestedBy) {
        return send(osUpdateInstallInput, INSTALLABLE_STATUSES, requestedBy);
    }

    @Audited(action = OS_UPDATE_RETRY, compare = false, targetId = "#osUpdateInstallInput.machineId",
            details = {
                    @AuditDetail(key = OS_UPDATE_ID, value = "#osUpdateInstallInput.osUpdateId"),
                    @AuditDetail(key = ORGANIZATION_IDS, value = "#osUpdateInstallInput.organizationIds"),
                    @AuditDetail(key = REQUEST_ID, value = "#result.id"),
                    @AuditDetail(key = DEVICE_COUNT,
                            value = "#osUpdateInstallInput.machineId == null ? #result?.deviceCount : null")})
    public OsUpdateInstallRequestResponse retryFailedOsUpdates(OsUpdateInstallInput osUpdateInstallInput,
                                                               String requestedBy) {
        return send(osUpdateInstallInput, FAILED_STATUSES, requestedBy);
    }

    // What installOsUpdates would send now: the update on the most devices first.
    public OsUpdateInstallPreviewResponse previewInstall(OsUpdateInstallInput osUpdateInstallInput) {
        return preview(osUpdateInstallInput, INSTALLABLE_STATUSES);
    }

    // What retryFailedOsUpdates would send now: the update on the most devices first.
    public OsUpdateInstallPreviewResponse previewRetryFailed(OsUpdateInstallInput osUpdateInstallInput) {
        return preview(osUpdateInstallInput, FAILED_STATUSES);
    }

    private OsUpdateInstallPreviewResponse preview(OsUpdateInstallInput osUpdateInstallInput,
                                                   Set<OsUpdateOnDeviceStatus> statuses) {
        List<OsUpdateIdentifiersOfMachine> sendable = findSendable(osUpdateInstallInput, statuses);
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

    private OsUpdateInstallRequestResponse send(OsUpdateInstallInput osUpdateInstallInput,
                                                Set<OsUpdateOnDeviceStatus> statuses, String requestedBy) {
        String machineId = osUpdateInstallInput.getMachineId();
        String osUpdateId = osUpdateInstallInput.getOsUpdateId();
        if (machineId != null) {
            deviceService.verifyDispatchable(machineId);
        }
        List<OsUpdateIdentifiersOfMachine> sendable = findSendable(osUpdateInstallInput, statuses);
        if (sendable.isEmpty()) {
            throw new BadRequestException("No OS updates to install");
        }

        OsUpdateInstallDispatch osUpdateInstallDispatch =
                osUpdateInstallDispatchService.dispatch(sendable, requestedBy);
        String requestId = osUpdateInstallDispatch.getRequestId();
        int deviceCount = osUpdateInstallDispatch.getDeviceCount();
        if (deviceCount == 0) {
            throw new BadRequestException("No OS updates to install");
        }

        log.info("Sent OS update install requestId={} devices={} machineId={} osUpdateId={} statuses={}",
                requestId, deviceCount, machineId, osUpdateId, statuses);
        Instant createdAt = osUpdateInstallDispatch.getCreatedAt();
        return osUpdateResponseMapper.toInstallRequestResponse(requestId, deviceCount, createdAt);
    }

    // The devices an install request sends a command to now, each with the identifiers of its updates: the ones
    // in one of the statuses, without the skipped updates, without the ones the agent refuses (drivers, upgrades,
    // optional ones), and without the updates a command on its way to the device names.
    private List<OsUpdateIdentifiersOfMachine> findSendable(OsUpdateInstallInput osUpdateInstallInput,
                                                            Set<OsUpdateOnDeviceStatus> statuses) {
        List<OsUpdateIdentifiersOfMachine> waiting = findWaiting(osUpdateInstallInput, statuses);
        String machineId = osUpdateInstallInput.getMachineId();
        return osUpdateInstallDispatchService.findSendable(waiting, machineId);
    }

    // WARNING: with no device and no update named the whole tenant is asked: it is read as one row per device
    // (findIdentifiersByMachineInStatuses), never as the rows of its updates.
    private List<OsUpdateIdentifiersOfMachine> findWaiting(OsUpdateInstallInput osUpdateInstallInput,
                                                           Set<OsUpdateOnDeviceStatus> statuses) {
        String machineId = osUpdateInstallInput.getMachineId();
        String osUpdateId = osUpdateInstallInput.getOsUpdateId();
        if (machineId == null && osUpdateId == null) {
            List<String> organizationIds = osUpdateInstallInput.getOrganizationIds();
            return findWaitingOfTenant(organizationIds, statuses);
        }
        List<OsUpdateOnDevice> waiting = osUpdateId == null
                ? osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(machineId, statuses)
                : findWaitingOfOsUpdate(osUpdateId, statuses);
        List<OsUpdateOnDevice> waitingOfAskedDevices = waiting.stream()
                .filter(osUpdateOnDevice -> isAsked(osUpdateOnDevice, osUpdateInstallInput))
                .toList();
        return osUpdateInstallDispatchService.toIdentifiersOfMachines(waitingOfAskedDevices);
    }

    private List<OsUpdateOnDevice> findWaitingOfOsUpdate(String osUpdateId, Set<OsUpdateOnDeviceStatus> statuses) {
        OsUpdate osUpdate = osUpdateService.getOsUpdate(osUpdateId);
        OsPlatform platform = osUpdate.getPlatform();
        String identifier = osUpdate.getIdentifier();
        return osUpdateOnDeviceRepository.findByPlatformAndIdentifierAndStatusIn(platform, identifier, statuses);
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
}
