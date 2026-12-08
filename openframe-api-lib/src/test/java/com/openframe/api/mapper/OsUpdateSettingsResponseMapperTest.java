package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsResponse;
import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateSettingsResponseMapperTest {

    private final OsUpdateSettingsResponseMapper osUpdateSettingsResponseMapper = new OsUpdateSettingsResponseMapper();

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void toResponse_settings_theirSwitchOfNewDevices(boolean addNewDevicesAutomatically) {
        // setup
        OsUpdateSettings osUpdateSettings = OsUpdateSettings.builder()
                .addNewDevicesAutomatically(addNewDevicesAutomatically)
                .build();
        OsUpdateSettingsResponse expected = OsUpdateSettingsResponse.builder()
                .addNewDevicesAutomatically(addNewDevicesAutomatically)
                .build();

        // execution
        OsUpdateSettingsResponse response = osUpdateSettingsResponseMapper.toResponse(osUpdateSettings);

        // verifications
        assertThat(response).isEqualTo(expected);
    }
}
