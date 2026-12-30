package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsResponse;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateSettingsResponseMapperTest {

    private final OsUpdateSettingsResponseMapper osUpdateSettingsResponseMapper = new OsUpdateSettingsResponseMapper();

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void toResponse_settingsWithoutIncidentDefaults_theirSwitchOfNewDevicesAndNoIncident(
            boolean addNewDevicesAutomatically) {
        // setup
        OsUpdateSettings osUpdateSettings = OsUpdateSettings.builder()
                .addNewDevicesAutomatically(addNewDevicesAutomatically)
                .build();
        OsUpdateSettingsResponse expected = OsUpdateSettingsResponse.builder()
                .addNewDevicesAutomatically(addNewDevicesAutomatically)
                .incidentDefaults(new OsUpdateIncidentSettings())
                .build();

        // execution
        OsUpdateSettingsResponse response = osUpdateSettingsResponseMapper.toResponse(osUpdateSettings);

        // verifications
        assertThat(response).isEqualTo(expected);
    }

    @Test
    void toResponse_storedIncidentDefaults_theStoredOnes() {
        // setup
        OsUpdateIncidentSettings incidentDefaults = OsUpdateIncidentSettings.builder()
                .createIncident(true)
                .severity(OsUpdateIncidentSeverity.LOW)
                .build();
        OsUpdateSettings osUpdateSettings = OsUpdateSettings.builder().incidentDefaults(incidentDefaults).build();

        // execution
        OsUpdateSettingsResponse response = osUpdateSettingsResponseMapper.toResponse(osUpdateSettings);

        // verifications
        assertThat(response.getIncidentDefaults()).isEqualTo(incidentDefaults);
    }
}
