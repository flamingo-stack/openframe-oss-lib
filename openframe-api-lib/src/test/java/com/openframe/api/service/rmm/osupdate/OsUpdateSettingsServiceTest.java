package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsResponse;
import com.openframe.api.mapper.OsUpdateSettingsResponseMapper;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSettingsRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static com.openframe.api.service.ScopedTestCallers.signInScopedTo;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateSettingsServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String SETTINGS_ID = "6aff19c07ce86a3f0386ff82";
    private static final Long VERSION = 3L;
    private static final Instant CREATED_AT = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant UPDATED_AT = Instant.parse("2026-10-02T08:30:00Z");
    private static final OsUpdateIncidentSettings NO_INCIDENT = new OsUpdateIncidentSettings();

    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private OsUpdateSettingsRepository osUpdateSettingsRepository;
    @Spy private OsUpdateSettingsResponseMapper osUpdateSettingsResponseMapper = new OsUpdateSettingsResponseMapper();
    @Mock private OsUpdatePolicyValidator osUpdatePolicyValidator;

    @Captor private ArgumentCaptor<OsUpdateSettings> osUpdateSettingsCaptor;

    @InjectMocks private OsUpdateSettingsService osUpdateSettingsService;

    private OsUpdateSettingsInput switchOff;
    private OsUpdateSettingsResponse switchedOn;
    private OsUpdateSettingsResponse switchedOff;
    private OsUpdateIncidentSettings highIncident;

    @BeforeEach
    void setUp() {
        switchOff = OsUpdateSettingsInput.builder().addNewDevicesAutomatically(false).build();
        switchedOn = OsUpdateSettingsResponse.builder().addNewDevicesAutomatically(true)
                .incidentDefaults(NO_INCIDENT).build();
        switchedOff = OsUpdateSettingsResponse.builder().addNewDevicesAutomatically(false)
                .incidentDefaults(NO_INCIDENT).build();
        highIncident = OsUpdateIncidentSettings.builder()
                .createIncident(true)
                .severity(OsUpdateIncidentSeverity.HIGH)
                .build();
    }

    @Test
    void getSettings_tenantWithoutSettings_defaultsWithoutSavingThem() {
        // setup
        stubNoStoredSettings();

        // execution
        OsUpdateSettingsResponse response = osUpdateSettingsService.getSettings();

        // verifications
        assertThat(response).isEqualTo(switchedOn);
        verify(osUpdateSettingsRepository).findByTenantId(TENANT_ID);
        verifyNoMoreInteractions(osUpdateSettingsRepository);
    }

    @Test
    void getSettings_storedSettingsSwitchedOff_switchedOff() {
        // setup
        OsUpdateSettings storedSettings = storedSettings(false);
        stubStoredSettings(storedSettings);

        // execution
        OsUpdateSettingsResponse response = osUpdateSettingsService.getSettings();

        // verifications
        assertThat(response).isEqualTo(switchedOff);
    }

    @Test
    void updateSettings_tenantWithoutSettings_newSettingsOfTheTenantSavedWithTheFlagAndBothDates() {
        // setup
        stubNoStoredSettings();
        when(osUpdateSettingsRepository.save(any(OsUpdateSettings.class))).thenAnswer(returnsFirstArg());

        // execution
        OsUpdateSettingsResponse response = osUpdateSettingsService.updateSettings(switchOff);

        // verifications
        verify(osUpdateSettingsRepository).save(osUpdateSettingsCaptor.capture());
        OsUpdateSettings savedSettings = osUpdateSettingsCaptor.getValue();
        Instant now = Instant.now();
        assertThat(savedSettings)
                .returns(null, OsUpdateSettings::getId)
                .returns(null, OsUpdateSettings::getVersion)
                .returns(TENANT_ID, OsUpdateSettings::getTenantId)
                .returns(false, OsUpdateSettings::isAddNewDevicesAutomatically);
        assertThat(savedSettings.getCreatedAt()).isCloseTo(now, within(1, ChronoUnit.MINUTES));
        assertThat(savedSettings.getUpdatedAt()).isEqualTo(savedSettings.getCreatedAt());
        assertThat(response).isEqualTo(switchedOff);
    }

    @Test
    void updateSettings_storedSettings_flagAndUpdatedAtChangedIdVersionAndCreatedAtKept() {
        // setup
        OsUpdateSettings storedSettings = storedSettings(true);
        stubStoredSettings(storedSettings);
        when(osUpdateSettingsRepository.save(any(OsUpdateSettings.class))).thenAnswer(returnsFirstArg());

        // execution
        OsUpdateSettingsResponse response = osUpdateSettingsService.updateSettings(switchOff);

        // verifications
        verify(osUpdateSettingsRepository).save(osUpdateSettingsCaptor.capture());
        OsUpdateSettings savedSettings = osUpdateSettingsCaptor.getValue();
        Instant now = Instant.now();
        assertThat(savedSettings)
                .returns(SETTINGS_ID, OsUpdateSettings::getId)
                .returns(VERSION, OsUpdateSettings::getVersion)
                .returns(TENANT_ID, OsUpdateSettings::getTenantId)
                .returns(CREATED_AT, OsUpdateSettings::getCreatedAt)
                .returns(false, OsUpdateSettings::isAddNewDevicesAutomatically);
        assertThat(savedSettings.getUpdatedAt()).isCloseTo(now, within(1, ChronoUnit.MINUTES));
        assertThat(response).isEqualTo(switchedOff);
    }

    @Test
    void updateSettings_repositoryReturnsAnotherDocument_responseOfTheReturnedOne() {
        // setup
        OsUpdateSettings returnedSettings = storedSettings(true);
        stubNoStoredSettings();
        when(osUpdateSettingsRepository.save(any(OsUpdateSettings.class))).thenReturn(returnedSettings);

        // execution
        OsUpdateSettingsResponse response = osUpdateSettingsService.updateSettings(switchOff);

        // verifications
        assertThat(response).isEqualTo(switchedOn);
    }

    @Test
    void updateSettings_incidentDefaults_validatedLikeAPolicysAndSaved() {
        // setup
        stubStoredSettings(storedSettings(true));
        when(osUpdateSettingsRepository.save(any(OsUpdateSettings.class))).thenAnswer(returnsFirstArg());
        OsUpdateSettingsInput input = OsUpdateSettingsInput.builder()
                .addNewDevicesAutomatically(true)
                .incidentDefaults(highIncident)
                .build();

        // execution
        OsUpdateSettingsResponse response = osUpdateSettingsService.updateSettings(input);

        // verifications
        verify(osUpdatePolicyValidator).validateIncidentDefaults(highIncident);
        verify(osUpdateSettingsRepository).save(osUpdateSettingsCaptor.capture());
        assertThat(osUpdateSettingsCaptor.getValue().getIncidentDefaults()).isEqualTo(highIncident);
        assertThat(response.getIncidentDefaults()).isEqualTo(highIncident);
    }

    @Test
    void updateSettings_noIncidentDefaultsInTheInput_storedOnesKeptAndNotValidated() {
        // setup
        OsUpdateSettings storedSettings = storedSettings(true);
        storedSettings.setIncidentDefaults(highIncident);
        stubStoredSettings(storedSettings);
        when(osUpdateSettingsRepository.save(any(OsUpdateSettings.class))).thenAnswer(returnsFirstArg());

        // execution
        osUpdateSettingsService.updateSettings(switchOff);

        // verifications
        verify(osUpdateSettingsRepository).save(osUpdateSettingsCaptor.capture());
        assertThat(osUpdateSettingsCaptor.getValue())
                .returns(false, OsUpdateSettings::isAddNewDevicesAutomatically)
                .returns(highIncident, OsUpdateSettings::getIncidentDefaults);
        verifyNoInteractions(osUpdatePolicyValidator);
    }

    @Test
    void updateSettings_noSwitchInTheInput_storedSwitchKept() {
        // setup
        stubStoredSettings(storedSettings(false));
        when(osUpdateSettingsRepository.save(any(OsUpdateSettings.class))).thenAnswer(returnsFirstArg());
        OsUpdateSettingsInput incidentDefaultsOnly = OsUpdateSettingsInput.builder()
                .incidentDefaults(highIncident)
                .build();

        // execution
        osUpdateSettingsService.updateSettings(incidentDefaultsOnly);

        // verifications
        verify(osUpdateSettingsRepository).save(osUpdateSettingsCaptor.capture());
        assertThat(osUpdateSettingsCaptor.getValue())
                .returns(false, OsUpdateSettings::isAddNewDevicesAutomatically)
                .returns(highIncident, OsUpdateSettings::getIncidentDefaults);
    }

    @Test
    void updateSettings_incidentDefaultsRefused_nothingSaved() {
        // setup
        OsUpdateIncidentSettings ticketWithoutIncident = OsUpdateIncidentSettings.builder().createTicket(true).build();
        OsUpdateSettingsInput input = OsUpdateSettingsInput.builder()
                .addNewDevicesAutomatically(true)
                .incidentDefaults(ticketWithoutIncident)
                .build();
        ValidationException refused = new ValidationException("refused", List.of());
        doThrow(refused).when(osUpdatePolicyValidator).validateIncidentDefaults(ticketWithoutIncident);

        // execution
        Throwable thrown = catchThrowable(() -> osUpdateSettingsService.updateSettings(input));

        // verifications
        assertThat(thrown).isSameAs(refused);
        verifyNoInteractions(osUpdateSettingsRepository);
    }

    @Test
    void findIncidentDefaults_tenantWithoutSettings_noIncident() {
        // setup
        stubNoStoredSettings();

        // execution
        OsUpdateIncidentSettings incidentDefaults = osUpdateSettingsService.findIncidentDefaults();

        // verifications
        assertThat(incidentDefaults).isEqualTo(NO_INCIDENT);
    }

    @Test
    void findIncidentDefaults_storedDefaults_theStoredOnes() {
        // setup
        OsUpdateSettings storedSettings = storedSettings(true);
        storedSettings.setIncidentDefaults(highIncident);
        stubStoredSettings(storedSettings);

        // execution
        OsUpdateIncidentSettings incidentDefaults = osUpdateSettingsService.findIncidentDefaults();

        // verifications
        assertThat(incidentDefaults).isEqualTo(highIncident);
    }

    @Test
    void osUpdateSettings_builtOrConstructedWithoutTheFlag_newDevicesAddedAutomatically() {
        // setup

        // execution
        OsUpdateSettings builtSettings = OsUpdateSettings.builder().build();
        OsUpdateSettings constructedSettings = new OsUpdateSettings();

        // verifications
        assertThat(builtSettings.isAddNewDevicesAutomatically()).isTrue();
        assertThat(constructedSettings.isAddNewDevicesAutomatically()).isTrue();
    }

    private void stubNoStoredSettings() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
    }

    private void stubStoredSettings(OsUpdateSettings storedSettings) {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(storedSettings));
    }

    private static OsUpdateSettings storedSettings(boolean addNewDevicesAutomatically) {
        return OsUpdateSettings.builder()
                .id(SETTINGS_ID)
                .version(VERSION)
                .tenantId(TENANT_ID)
                .addNewDevicesAutomatically(addNewDevicesAutomatically)
                .createdAt(CREATED_AT)
                .updatedAt(UPDATED_AT)
                .build();
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void updateSettings_personLimitedToSomeCustomers_refusedBeforeAnythingIsReadOrSaved() {
        // setup
        signInScopedTo("org-a");
        OsUpdateSettingsInput input = new OsUpdateSettingsInput();
        input.setAddNewDevicesAutomatically(false);

        // execution
        Throwable refusal = catchThrowable(() -> osUpdateSettingsService.updateSettings(input));

        // verifications
        assertThat(refusal).isExactlyInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(osUpdateSettingsRepository, osUpdatePolicyValidator);
    }
}
