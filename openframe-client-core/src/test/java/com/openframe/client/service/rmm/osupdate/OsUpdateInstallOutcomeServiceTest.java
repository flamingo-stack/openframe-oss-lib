package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateInstallOutcomeServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String IDENTIFIER = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final String OS_UPDATE_ID = "os-update-1";
    private static final String TITLE = "2026-11 Cumulative Update for Windows 11 (KB5046617)";
    private static final String OS_UPDATE_POLICY_ID = "policy-1";
    private static final String ERROR_CODE = "0x80070002";
    private static final Instant FAILED_AT = Instant.parse("2026-11-20T08:20:05Z");
    private static final Set<String> IDENTIFIERS = Set.of(IDENTIFIER);

    @Mock private OsUpdateInstallOutcomeHandler osUpdateInstallOutcomeHandler;
    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsUpdateRepository osUpdateRepository;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;

    @Captor private ArgumentCaptor<OsUpdateInstallOutcome> osUpdateInstallOutcomeCaptor;

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final OsUpdateInstallMetrics osUpdateInstallMetrics = new OsUpdateInstallMetrics(meterRegistry);
    private OsUpdateOnDevice failed;

    @BeforeEach
    void setUp() {
        failed = OsUpdateOnDevice.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .organizationId(ORGANIZATION_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier(IDENTIFIER)
                .status(OsUpdateOnDeviceStatus.FAILED)
                .lastInstallFailedAt(FAILED_AT)
                .lastInstallErrorCode(ERROR_CODE)
                .build();
    }

    @Test
    void handle_updateListedAndDeviceNamedByAPolicy_handlerGetsTheUpdateItsTitleAndThePolicy() {
        // setup
        OsUpdateInstallOutcomeService service = serviceWithHandler();
        OsUpdate osUpdate = OsUpdate.builder().id(OS_UPDATE_ID).identifier(IDENTIFIER).displayName(TITLE).build();
        List<OsUpdate> osUpdates = List.of(osUpdate);
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(TENANT_ID, OsPlatform.WINDOWS, IDENTIFIERS))
                .thenReturn(osUpdates);
        DeviceOsState deviceOsState = DeviceOsState.builder().osUpdatePolicyId(OS_UPDATE_POLICY_ID).build();
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.of(deviceOsState));
        OsUpdateInstallOutcome expected = OsUpdateInstallOutcome.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .organizationId(ORGANIZATION_ID)
                .osUpdateId(OS_UPDATE_ID)
                .identifier(IDENTIFIER)
                .title(TITLE)
                .osUpdatePolicyId(OS_UPDATE_POLICY_ID)
                .outcome(OsUpdateInstallOutcome.Outcome.FAILED)
                .errorCode(ERROR_CODE)
                .at(FAILED_AT)
                .build();

        // execution
        service.handle(failed, OsUpdateInstallOutcome.Outcome.FAILED, FAILED_AT);

        // verifications
        verify(osUpdateInstallOutcomeHandler).handle(expected);
    }

    @Test
    void handle_updateNotListedAndDeviceWithoutAState_handlerGetsNoIdTitleOrPolicy() {
        // setup
        OsUpdateInstallOutcomeService service = serviceWithHandler();
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(TENANT_ID, OsPlatform.WINDOWS, IDENTIFIERS))
                .thenReturn(List.of());
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        service.handle(failed, OsUpdateInstallOutcome.Outcome.FAILED, FAILED_AT);

        // verifications
        verify(osUpdateInstallOutcomeHandler).handle(osUpdateInstallOutcomeCaptor.capture());
        assertThat(osUpdateInstallOutcomeCaptor.getValue())
                .extracting(OsUpdateInstallOutcome::getOsUpdateId, OsUpdateInstallOutcome::getTitle,
                        OsUpdateInstallOutcome::getOsUpdatePolicyId, OsUpdateInstallOutcome::getIdentifier)
                .containsExactly(null, null, null, IDENTIFIER);
        assertThat(handedOver("failed", "success")).isEqualTo(1);
    }

    @Test
    void handle_noHandlerBean_nothingReadAndNothingThrown() {
        // setup
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        ObjectProvider<OsUpdateInstallOutcomeHandler> noHandler =
                beanFactory.getBeanProvider(OsUpdateInstallOutcomeHandler.class);
        OsUpdateInstallOutcomeService service =
                new OsUpdateInstallOutcomeService(noHandler, deviceOsStateRepository, osUpdateRepository,
                        osUpdatePolicyRepository, osUpdateInstallMetrics);

        // execution
        assertThatCode(() -> service.handle(failed, OsUpdateInstallOutcome.Outcome.FAILED, FAILED_AT))
                .doesNotThrowAnyException();

        // verifications
        verifyNoInteractions(deviceOsStateRepository, osUpdateRepository);
    }

    @Test
    void handle_handlerThrows_notThrownToTheCaller() {
        // setup
        OsUpdateInstallOutcomeService service = serviceWithHandler();
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(TENANT_ID, OsPlatform.WINDOWS, IDENTIFIERS))
                .thenReturn(List.of());
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.empty());
        IllegalStateException handlerFailure = new IllegalStateException("broker down");
        doThrow(handlerFailure).when(osUpdateInstallOutcomeHandler).handle(any(OsUpdateInstallOutcome.class));

        // execution
        assertThatCode(() -> service.handle(failed, OsUpdateInstallOutcome.Outcome.RECOVERED, FAILED_AT))
                .doesNotThrowAnyException();

        // verifications
        verify(osUpdateInstallOutcomeHandler).handle(any(OsUpdateInstallOutcome.class));
        assertThat(handedOver("recovered", "failure")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void opensIncident_deviceOfAPolicy_whatThePolicyAsks(boolean createIncident) {
        // setup
        OsUpdateInstallOutcomeService service = serviceWithHandler();
        givenThePolicyOfTheDevice(createIncident);

        // execution
        boolean opensIncident = service.opensIncident(failed);

        // verifications
        assertThat(opensIncident).isEqualTo(createIncident);
    }

    @Test
    void opensIncident_deviceOfNoPolicy_false() {
        // setup
        OsUpdateInstallOutcomeService service = serviceWithHandler();
        DeviceOsState deviceOsState = DeviceOsState.builder().build();
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.of(deviceOsState));

        // execution
        boolean opensIncident = service.opensIncident(failed);

        // verifications
        assertThat(opensIncident).isFalse();
        verifyNoInteractions(osUpdatePolicyRepository);
    }

    @Test
    void opensIncident_policyAsksForIncidentsButNoHandlerBean_falseAndNothingRead() {
        // setup
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        ObjectProvider<OsUpdateInstallOutcomeHandler> noHandler =
                beanFactory.getBeanProvider(OsUpdateInstallOutcomeHandler.class);
        OsUpdateInstallOutcomeService service = new OsUpdateInstallOutcomeService(noHandler,
                deviceOsStateRepository, osUpdateRepository, osUpdatePolicyRepository, osUpdateInstallMetrics);

        // execution
        boolean opensIncident = service.opensIncident(failed);

        // verifications
        assertThat(opensIncident).isFalse();
        verifyNoInteractions(deviceOsStateRepository, osUpdatePolicyRepository);
    }

    @Test
    void opensIncident_policyCannotBeRead_falseAndNotThrown() {
        // setup
        OsUpdateInstallOutcomeService service = serviceWithHandler();
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenThrow(new IllegalStateException("mongo down"));

        // execution
        boolean opensIncident = service.opensIncident(failed);

        // verifications
        assertThat(opensIncident).isFalse();
    }

    private void givenThePolicyOfTheDevice(boolean createIncident) {
        DeviceOsState deviceOsState = DeviceOsState.builder().osUpdatePolicyId(OS_UPDATE_POLICY_ID).build();
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.of(deviceOsState));
        OsUpdateIncidentSettings incidentSettings =
                OsUpdateIncidentSettings.builder().createIncident(createIncident).build();
        OsUpdatePolicy osUpdatePolicy =
                OsUpdatePolicy.builder().id(OS_UPDATE_POLICY_ID).incidentSettings(incidentSettings).build();
        when(osUpdatePolicyRepository.findByTenantIdAndId(TENANT_ID, OS_UPDATE_POLICY_ID))
                .thenReturn(Optional.of(osUpdatePolicy));
    }

    private OsUpdateInstallOutcomeService serviceWithHandler() {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("osUpdateInstallOutcomeHandler", osUpdateInstallOutcomeHandler);
        ObjectProvider<OsUpdateInstallOutcomeHandler> handlerProvider =
                beanFactory.getBeanProvider(OsUpdateInstallOutcomeHandler.class);
        return new OsUpdateInstallOutcomeService(handlerProvider, deviceOsStateRepository, osUpdateRepository,
                osUpdatePolicyRepository, osUpdateInstallMetrics);
    }

    private double handedOver(String outcome, String result) {
        return meterRegistry.get("openframe.rmm.os_update.outcome.handed_over")
                .tags("outcome", outcome, "result", result)
                .counter()
                .count();
    }
}
