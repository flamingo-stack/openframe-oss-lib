package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class OsUpdateInstallOutcomeService {

    private final ObjectProvider<OsUpdateInstallOutcomeHandler> osUpdateInstallOutcomeHandler;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdateRepository osUpdateRepository;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final OsUpdateInstallMetrics osUpdateInstallMetrics;

    // osUpdateOnDevice: as it is saved with the change.
    // WARNING: never throws: the change is saved already and the result or the report that made it must still close.
    public void handle(OsUpdateOnDevice osUpdateOnDevice, OsUpdateInstallOutcome.Outcome outcome, Instant at) {
        String machineId = osUpdateOnDevice.getMachineId();
        String identifier = osUpdateOnDevice.getIdentifier();
        try {
            OsUpdateInstallOutcomeHandler handler = osUpdateInstallOutcomeHandler.getIfAvailable();
            if (handler == null) {
                return;
            }
            OsUpdateInstallOutcome osUpdateInstallOutcome = toOsUpdateInstallOutcome(osUpdateOnDevice, outcome, at);
            handler.handle(osUpdateInstallOutcome);
            osUpdateInstallMetrics.recordOutcomeHandedOver(outcome);
        } catch (Exception e) {
            osUpdateInstallMetrics.recordOutcomeLost(outcome);
            log.error("Could not hand over the OS update install outcome {} machineId={} identifier={}",
                    outcome, machineId, identifier, e);
        }
    }

    // True = the policy of the device opens an incident when an update fails on it.
    // WARNING: false where no handler opens incidents, whatever the policy asks: the failure is then told by the
    // notification, as by a policy with incidents off. False also when the policy cannot be read.
    public boolean opensIncident(OsUpdateOnDevice osUpdateOnDevice) {
        String tenantId = osUpdateOnDevice.getTenantId();
        String machineId = osUpdateOnDevice.getMachineId();
        try {
            boolean noHandler = osUpdateInstallOutcomeHandler.getIfAvailable() == null;
            if (noHandler) {
                return false;
            }
            return deviceOsStateRepository.findByTenantIdAndMachineId(tenantId, machineId)
                    .map(DeviceOsState::getOsUpdatePolicyId)
                    .flatMap(osUpdatePolicyId -> osUpdatePolicyRepository.findByTenantIdAndId(tenantId, osUpdatePolicyId))
                    .map(OsUpdatePolicy::getIncidentSettings)
                    .map(OsUpdateIncidentSettings::isCreateIncident)
                    .orElse(false);
        } catch (Exception e) {
            log.error("Could not read whether the OS update policy opens incidents machineId={}", machineId, e);
            return false;
        }
    }

    private OsUpdateInstallOutcome toOsUpdateInstallOutcome(OsUpdateOnDevice osUpdateOnDevice,
                                                            OsUpdateInstallOutcome.Outcome outcome, Instant at) {
        String tenantId = osUpdateOnDevice.getTenantId();
        String machineId = osUpdateOnDevice.getMachineId();
        String identifier = osUpdateOnDevice.getIdentifier();
        OsPlatform platform = osUpdateOnDevice.getPlatform();
        Optional<OsUpdate> osUpdate = findOsUpdate(tenantId, platform, identifier);
        String osUpdateId = osUpdate.map(OsUpdate::getId).orElse(null);
        String title = osUpdate.map(OsUpdate::getDisplayName).orElse(null);
        String osUpdatePolicyId = deviceOsStateRepository.findByTenantIdAndMachineId(tenantId, machineId)
                .map(DeviceOsState::getOsUpdatePolicyId)
                .orElse(null);
        return OsUpdateInstallOutcome.builder()
                .tenantId(tenantId)
                .machineId(machineId)
                .organizationId(osUpdateOnDevice.getOrganizationId())
                .osUpdateId(osUpdateId)
                .identifier(identifier)
                .title(title)
                .osUpdatePolicyId(osUpdatePolicyId)
                .outcome(outcome)
                .errorCode(osUpdateOnDevice.getLastInstallErrorCode())
                .at(at)
                .build();
    }

    private Optional<OsUpdate> findOsUpdate(String tenantId, OsPlatform platform, String identifier) {
        Set<String> identifiers = Set.of(identifier);
        List<OsUpdate> osUpdates =
                osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(tenantId, platform, identifiers);
        return osUpdates.stream().findFirst();
    }
}
