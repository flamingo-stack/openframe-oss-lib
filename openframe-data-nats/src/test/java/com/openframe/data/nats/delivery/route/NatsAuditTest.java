package com.openframe.data.nats.delivery.route;

import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.clientconfiguration.ClientFeatureFlag;
import com.openframe.data.document.clientconfiguration.OpenFrameClientConfiguration;
import com.openframe.data.document.toolagent.IntegratedToolAgent;
import com.openframe.data.model.audit.AuditEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static com.openframe.data.document.audit.AuditAction.DEVICE_CLIENT_UPDATE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_FEATURE_FLAGS_SET;
import static com.openframe.data.document.audit.AuditTargetType.DEVICE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NatsAuditTest {

    private static final String MACHINE_ID = "mach-42";
    private static final Map<String, Object> DETAILS = Map.of("version", "1.5.40");
    private static final OpenFrameClientConfiguration CONFIGURATION =
            OpenFrameClientConfiguration.builder().version("1.5.40").build();
    private static final BooleanSupplier DISPATCH = () -> true;

    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private AuditRecorder auditRecorder;
    @InjectMocks private NatsAudit natsAudit;

    @Test
    void updateClient_dispatched_recordsNoRefusal() {
        when(auditedMethodRunner.runWhenChanged(DEVICE_CLIENT_UPDATE, DEVICE, MACHINE_ID, DETAILS, DISPATCH))
                .thenReturn(true);

        boolean sent = natsAudit.updateClient(MACHINE_ID, CONFIGURATION, DISPATCH);

        assertThat(sent).isTrue();
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void updateClient_notDispatchedToTheMachine_recordsThatItsAgentCannotReceiveIt() {
        when(auditedMethodRunner.runWhenChanged(DEVICE_CLIENT_UPDATE, DEVICE, MACHINE_ID, DETAILS, DISPATCH))
                .thenReturn(false);

        boolean sent = natsAudit.updateClient(MACHINE_ID, CONFIGURATION, DISPATCH);

        assertThat(sent).isFalse();
        assertThat(recordedEntry())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetType, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(DEVICE_CLIENT_UPDATE, AuditOutcome.REFUSED,
                        "the device's agent cannot receive this command", DEVICE, MACHINE_ID, DETAILS);
    }

    @Test
    void updateClient_notDispatchedToEveryMachine_recordsAFailureForNoDevice() {
        when(auditedMethodRunner.runWhenChanged(DEVICE_CLIENT_UPDATE, DEVICE, null, DETAILS, DISPATCH))
                .thenReturn(false);

        natsAudit.updateClient(null, CONFIGURATION, DISPATCH);

        assertThat(recordedEntry())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason, AuditEntry::getTargetId)
                .containsExactly(AuditOutcome.FAILURE,
                        "this command is not available for all devices at once, so it was sent to no device", null);
    }

    @ParameterizedTest
    @CsvSource({"false, DEVICE_TOOL_AGENT_INSTALL", "true, DEVICE_TOOL_AGENT_REINSTALL"})
    void installToolAgent_reinstallFlag_sentUnderItsAction(boolean reinstall, AuditAction action) {
        // setup
        IntegratedToolAgent toolAgent = new IntegratedToolAgent();
        toolAgent.setKey("fleetmdm-agent");
        Map<String, Object> details = Map.of("toolAgentIds", List.of("fleetmdm-agent"));
        when(auditedMethodRunner.runWhenChanged(action, DEVICE, MACHINE_ID, details, DISPATCH)).thenReturn(true);

        // execution
        boolean sent = natsAudit.installToolAgent(MACHINE_ID, toolAgent, reinstall, DISPATCH);

        // verifications
        assertThat(sent).isTrue();
    }

    @Test
    void setFeatureFlags_flagsInAnyOrder_storedSortedSoTheSameFlagsCountAsUnchanged() {
        // setup
        Map<String, ClientFeatureFlag> flags = new LinkedHashMap<>();
        flags.put("zeta", ClientFeatureFlag.builder().enabled(false).build());
        flags.put("alpha", ClientFeatureFlag.builder().enabled(true).build());
        Map<String, Object> details = Map.of("flags", List.of("alpha:true", "zeta:false"));
        when(auditedMethodRunner.runWhenChanged(DEVICE_FEATURE_FLAGS_SET, DEVICE, MACHINE_ID, details, DISPATCH))
                .thenReturn(true);

        // execution
        boolean sent = natsAudit.setFeatureFlags(MACHINE_ID, flags, DISPATCH);

        // verifications
        assertThat(sent).isTrue();
    }

    private AuditEntry recordedEntry() {
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).record(entry.capture());
        return entry.getValue();
    }
}
