package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsResponse;
import com.openframe.api.mapper.OsUpdateSettingsResponseMapper;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSettingsRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;

import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_SETTINGS_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.ADD_NEW_DEVICES_AUTOMATICALLY;
import static com.openframe.data.document.audit.AuditDetailKey.INCIDENT_RULE;

@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateSettingsService {

    private final TenantIdProvider tenantIdProvider;
    private final OsUpdateSettingsRepository osUpdateSettingsRepository;
    private final OsUpdateSettingsResponseMapper osUpdateSettingsResponseMapper;
    private final OsUpdatePolicyValidator osUpdatePolicyValidator;

    public OsUpdateSettingsResponse getSettings() {
        OsUpdateSettings osUpdateSettings = findOrDefault();
        return osUpdateSettingsResponseMapper.toResponse(osUpdateSettings);
    }

    @Audited(action = OS_UPDATE_SETTINGS_UPDATE,
            details = {
                    @AuditDetail(key = ADD_NEW_DEVICES_AUTOMATICALLY,
                            value = "#osUpdateSettingsInput.addNewDevicesAutomatically"),
                    @AuditDetail(key = INCIDENT_RULE,
                            value = "#osUpdateSettingsInput.incidentDefaults?.toString()")})
    public OsUpdateSettingsResponse updateSettings(OsUpdateSettingsInput osUpdateSettingsInput) {
        OsUpdateIncidentSettings incidentDefaults = osUpdateSettingsInput.getIncidentDefaults();
        if (incidentDefaults != null) {
            osUpdatePolicyValidator.validateIncidentDefaults(incidentDefaults);
        }
        Instant now = Instant.now();
        OsUpdateSettings osUpdateSettings = findOrDefault();
        if (osUpdateSettings.getCreatedAt() == null) {
            osUpdateSettings.setCreatedAt(now);
        }
        Boolean addNewDevicesAutomatically = osUpdateSettingsInput.getAddNewDevicesAutomatically();
        if (addNewDevicesAutomatically != null) {
            osUpdateSettings.setAddNewDevicesAutomatically(addNewDevicesAutomatically);
        }
        if (incidentDefaults != null) {
            osUpdateSettings.setIncidentDefaults(incidentDefaults);
        }
        osUpdateSettings.setUpdatedAt(now);
        OsUpdateSettings savedOsUpdateSettings = osUpdateSettingsRepository.save(osUpdateSettings);
        return osUpdateSettingsResponseMapper.toResponse(savedOsUpdateSettings);
    }

    // A tenant that saved none gets no incident.
    public OsUpdateIncidentSettings findIncidentDefaults() {
        OsUpdateIncidentSettings incidentDefaults = findOrDefault().getIncidentDefaults();
        return incidentDefaults == null ? new OsUpdateIncidentSettings() : incidentDefaults;
    }

    // A tenant that saved no settings has no document: it gets the defaults, stored at its first update.
    private OsUpdateSettings findOrDefault() {
        String tenantId = tenantIdProvider.getTenantId();
        return osUpdateSettingsRepository.findByTenantId(tenantId)
                .orElseGet(() -> toDefaultSettings(tenantId));
    }

    private OsUpdateSettings toDefaultSettings(String tenantId) {
        return OsUpdateSettings.builder()
                .tenantId(tenantId)
                .build();
    }
}
