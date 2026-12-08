package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdateSettingsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;

@DgsComponent
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
@Validated
public class OsUpdateSettingsDataFetcher {

    private final OsUpdateSettingsService osUpdateSettingsService;

    @DgsQuery
    public OsUpdateSettingsResponse osUpdateSettings() {
        return osUpdateSettingsService.getSettings();
    }

    @DgsMutation
    public OsUpdateSettingsResponse updateOsUpdateSettings(@InputArgument @Valid OsUpdateSettingsInput input) {
        return osUpdateSettingsService.updateSettings(input);
    }
}
