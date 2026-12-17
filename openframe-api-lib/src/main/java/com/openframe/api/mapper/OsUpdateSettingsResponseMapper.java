package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsResponse;
import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdateSettingsResponseMapper {

    public OsUpdateSettingsResponse toResponse(OsUpdateSettings osUpdateSettings) {
        return OsUpdateSettingsResponse.builder()
                .addNewDevicesAutomatically(osUpdateSettings.isAddNewDevicesAutomatically())
                .build();
    }
}
