package com.openframe.api.datafetcher.rmm;

import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdateSettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateSettingsDataFetcherTest {

    @Mock private OsUpdateSettingsService osUpdateSettingsService;

    @InjectMocks private OsUpdateSettingsDataFetcher osUpdateSettingsDataFetcher;

    private OsUpdateSettingsResponse settingsOfTheTenant;

    @BeforeEach
    void setUp() {
        settingsOfTheTenant = OsUpdateSettingsResponse.builder().addNewDevicesAutomatically(false).build();
    }

    @Test
    void osUpdateSettings_noArguments_settingsOfTheService() {
        // setup
        when(osUpdateSettingsService.getSettings()).thenReturn(settingsOfTheTenant);

        // execution
        OsUpdateSettingsResponse returned = osUpdateSettingsDataFetcher.osUpdateSettings();

        // verifications
        assertThat(returned).isSameAs(settingsOfTheTenant);
    }

    @Test
    void updateOsUpdateSettings_input_passedToTheServiceAndItsSettingsReturned() {
        // setup
        OsUpdateSettingsInput input = OsUpdateSettingsInput.builder().addNewDevicesAutomatically(false).build();
        when(osUpdateSettingsService.updateSettings(input)).thenReturn(settingsOfTheTenant);

        // execution
        OsUpdateSettingsResponse returned = osUpdateSettingsDataFetcher.updateOsUpdateSettings(input);

        // verifications
        assertThat(returned).isSameAs(settingsOfTheTenant);
    }
}
