package com.openframe.api.service.rmm.script;

import com.openframe.api.dto.rmm.DispatchResponse;
import com.openframe.api.dto.rmm.schedule.ScriptScheduleResponse;
import com.openframe.api.dto.rmm.script.BatchRunScriptInput;
import com.openframe.api.dto.rmm.script.RunScriptInput;
import com.openframe.api.dto.rmm.script.ScriptEnvVarInput;
import com.openframe.api.dto.rmm.script.ScriptResponse;
import com.openframe.api.mapper.ScriptSecretSealer;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.schedule.ScheduleScriptDeviceService;
import com.openframe.api.service.rmm.schedule.ScheduleScriptService;
import com.openframe.api.service.rmm.script.ScriptDispatchService.ScheduleRun;
import com.openframe.api.service.rmm.script.ScriptDispatchService.ScriptRun;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.data.document.rmm.script.ScriptShell;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.rmm.publisher.ScriptNatsPublisher;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.ScheduleScriptExecutionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static com.openframe.data.document.rmm.script.ExecutionSource.AI_ASSISTANT;
import static com.openframe.data.document.rmm.script.ExecutionSource.MANUAL;
import static com.openframe.data.document.rmm.script.PrivilegeLevel.ADMIN;
import static com.openframe.data.document.rmm.script.ScriptShell.BASH;
import static com.openframe.data.document.rmm.script.ScriptShell.POWERSHELL;
import static com.openframe.data.document.rmm.script.ScriptStatus.ACTIVE;
import static com.openframe.data.document.rmm.script.ScriptStatus.ARCHIVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScriptDispatchServiceAuditTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String OTHER_MACHINE_ID = "machine-2";
    private static final String SCRIPT_ID = "script-1";
    private static final String ARCHIVED_SCRIPT_ID = "script-2";
    private static final String SCHEDULE_ID = "schedule-1";
    private static final String USER_ID = "user-1";
    private static final DispatchResponse DISPATCHED = DispatchResponse.builder().executionId("exec-1").build();

    @Mock
    private ScriptService scriptService;
    @Mock
    private ScriptNatsPublisher scriptNatsPublisher;
    @Mock
    private DeliveryRouter deliveryRouter;
    @Mock
    private DeviceService deviceService;
    @Mock
    private ScriptExecutionService scriptExecutionService;
    @Mock
    private ScheduleScriptService scheduleScriptService;
    @Mock
    private ScheduleScriptDeviceService scheduleScriptDeviceService;
    @Mock
    private ScheduleScriptExecutionRepository scheduleScriptExecutionRepository;
    @Mock
    private TenantIdProvider tenantIdProvider;
    @Mock
    private ScriptTimeoutValidator timeoutValidator;
    @Mock
    private ObjectProvider<ScriptSecretSealer> secretSealer;
    @Mock
    private AuditedMethodRunner auditedMethodRunner;
    @Mock
    private MachineRepository machineRepository;
    @Captor
    private ArgumentCaptor<AuditCall> callCaptor;

    @InjectMocks
    private ScriptDispatchService scriptDispatchService;

    @Test
    void runScript_varsSentBackUntouched_storesNoVarNames() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        audited().runScript(runInput(List.of(envVar("REGION", "eu", false), envVar("TOKEN", null, true)), null),
                USER_ID, MANUAL);

        // verifications
        assertThat(storedDetails(run)).containsEntry("envVarNames", List.of());
    }

    @Test
    void runScript_oneVarChanged_storesOnlyThatVarName() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        audited().runScript(runInput(List.of(envVar("REGION", "us", false), envVar("TOKEN", null, true)), null),
                USER_ID, MANUAL);

        // verifications
        assertThat(storedDetails(run)).containsEntry("envVarNames", List.of("REGION"));
    }

    @Test
    void runScript_storedVarNamedTwice_comparedWithTheLastOne() {
        // setup
        ScriptRun run = new ScriptRun(DISPATCHED, ScriptResponse.builder()
                .id(SCRIPT_ID)
                .envVars(List.of(envVar("REGION", "eu", false), envVar("REGION", "us", false)))
                .build());

        // execution
        audited().runScript(runInput(List.of(envVar("REGION", "us", false)), null), USER_ID, MANUAL);

        // verifications
        assertThat(storedDetails(run)).containsEntry("envVarNames", List.of());
    }

    @Test
    void runScript_argsSameAsDefaults_storesArgsNotOverridden() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        audited().runScript(runInput(null, List.of("-a")), USER_ID, MANUAL);

        // verifications
        assertThat(storedDetails(run)).containsEntry("argsOverridden", null);
    }

    @Test
    void runScript_otherArgs_storesArgsOverridden() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        audited().runScript(runInput(null, List.of("-b")), USER_ID, MANUAL);

        // verifications
        assertThat(storedDetails(run)).containsEntry("argsOverridden", true);
    }

    @ParameterizedTest
    @MethodSource("varsDifferingFromStored")
    void runScript_varDiffersFromStored_storesItsName(ScriptEnvVarInput asked, String expectedName) {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        audited().runScript(runInput(List.of(asked), null), USER_ID, MANUAL);

        // verifications
        assertThat(storedDetails(run)).containsEntry("envVarNames", List.of(expectedName));
    }

    static Stream<Arguments> varsDifferingFromStored() {
        return Stream.of(
                Arguments.of(envVar("REGION", "eu", true), "REGION"),
                Arguments.of(envVar("CITY", "Paris", false), "CITY"));
    }

    @Test
    void runScript_noArgs_storesArgsNotOverridden() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        audited().runScript(runInput(null, null), USER_ID, MANUAL);

        // verifications
        assertThat(storedDetails(run)).containsEntry("argsOverridden", null);
    }

    @Test
    void runScript_emptyArgsAndNoDefaultArgs_storesArgsNotOverridden() {
        // setup
        ScriptRun run = scriptRun(null);

        // execution
        audited().runScript(runInput(null, List.of()), USER_ID, MANUAL);

        // verifications
        assertThat(storedDetails(run)).containsEntry("argsOverridden", null);
    }

    @Test
    void runScript_argsSplitDifferentlyFromDefaults_storesArgsNotOverridden() {
        // setup
        ScriptRun run = scriptRun(List.of("-Name", "value"));

        // execution
        audited().runScript(runInput(null, List.of("-Name value")), USER_ID, MANUAL);

        // verifications
        assertThat(storedDetails(run)).containsEntry("argsOverridden", null);
    }

    @Test
    void runScript_refused_keepsTheAskedRun() {
        // setup
        RunScriptInput input = runInput(List.of(envVar("REGION", "eu", false), envVar("TOKEN", null, true)), null);

        // execution
        audited().runScript(input, USER_ID, MANUAL);

        // verifications
        assertThat(storedDetails(null))
                .containsAllEntriesOf(Map.of("privilegeLevel", ADMIN, "envVarNames", List.of("REGION")))
                .containsEntry("argsOverridden", null)
                .hasSize(3);
    }

    @Test
    void batchRunScript_draftRefused_keepsTheDraftAndItsShell() {
        // setup
        BatchRunScriptInput draft = draftRun(List.of(MACHINE_ID, OTHER_MACHINE_ID), "Write-Output $env:REGION",
                POWERSHELL);

        // execution
        audited().batchRunScript(draft, USER_ID, AI_ASSISTANT);

        // verifications
        assertThat(storedDetails(null))
                .containsEntry("unsavedDraft", true)
                .containsEntry("shell", POWERSHELL)
                .containsEntry("machineIds", List.of(MACHINE_ID, OTHER_MACHINE_ID));
    }

    @Test
    void batchRunScript_draftWithoutShell_storesTheScriptsShell() {
        // setup
        auditRunsTheWork();
        savedScript();

        // execution
        ScriptRun run = audited().batchRunScript(draftRun(List.of(MACHINE_ID), "du -sh /tmp", null), USER_ID,
                AI_ASSISTANT);

        // verifications
        assertThat(storedDetails(run))
                .containsEntry("unsavedDraft", true)
                .containsEntry("shell", BASH)
                .containsEntry("machineIds", null);
    }

    @Test
    void batchRunScript_blankDraftBody_storesNoDraft() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        audited().batchRunScript(draftRun(List.of(MACHINE_ID), "  ", POWERSHELL), USER_ID, AI_ASSISTANT);

        // verifications
        assertThat(storedDetails(run))
                .containsEntry("unsavedDraft", null)
                .containsEntry("shell", null);
    }

    @Test
    void runSchedule_archivedScript_storesOnlyTheScriptsSent() {
        // setup
        auditRunsTheWork();
        scheduleOnTwoDevices();

        // execution
        ScheduleRun run = audited().runSchedule(SCHEDULE_ID, USER_ID);

        // verifications
        assertThat(storedDetails(run)).isEqualTo(Map.of("executionIds", List.of(run.response().getExecutionId()),
                "machineIds", List.of(MACHINE_ID, OTHER_MACHINE_ID), "scriptIds", List.of(SCRIPT_ID)));
    }

    @Test
    void runSchedule_oneDevice_storesTheDeviceAndNoDeviceList() {
        // setup
        ScheduleRun run = new ScheduleRun(DISPATCHED, List.of(MACHINE_ID), List.of(SCRIPT_ID));

        // execution
        audited().runSchedule(SCHEDULE_ID, USER_ID);

        // verifications
        assertThat(capturedCall().deviceIdOf().apply(run)).isEqualTo(MACHINE_ID);
        assertThat(storedDetails(run)).containsEntry("machineIds", null);
    }

    @Test
    void runSchedule_twoDevices_storesNoDevice() {
        // setup
        ScheduleRun run = new ScheduleRun(DISPATCHED, List.of(MACHINE_ID, OTHER_MACHINE_ID), List.of(SCRIPT_ID));

        // execution
        audited().runSchedule(SCHEDULE_ID, USER_ID);

        // verifications
        assertThat(capturedCall().deviceIdOf().apply(run)).isNull();
    }

    private ScriptDispatchService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(scriptDispatchService);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private void auditRunsTheWork() {
        when(auditedMethodRunner.run(any(AuditCall.class), any()))
                .thenAnswer(call -> call.<AuditedWork<?, ?>>getArgument(1).run());
    }

    private AuditCall capturedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }

    private Map<String, Object> storedDetails(Object result) {
        return capturedCall().detailsOf().apply(result);
    }

    private void savedScript() {
        when(scriptService.get(SCRIPT_ID)).thenReturn(ScriptResponse.builder()
                .id(SCRIPT_ID)
                .shell(BASH)
                .scriptBody("echo $REGION")
                .defaultArgs(List.of("-a"))
                .envVars(List.of(envVar("REGION", "eu", false), envVar("TOKEN", "s3cr3t", true)))
                .build());
    }

    private void scheduleOnTwoDevices() {
        when(scheduleScriptService.get(SCHEDULE_ID)).thenReturn(ScriptScheduleResponse.builder()
                .id(SCHEDULE_ID)
                .scriptIds(List.of(SCRIPT_ID, ARCHIVED_SCRIPT_ID))
                .build());
        when(scheduleScriptDeviceService.getMachineIds(SCHEDULE_ID)).thenReturn(List.of(MACHINE_ID, OTHER_MACHINE_ID));
        when(scriptService.getScriptsByIds(List.of(SCRIPT_ID, ARCHIVED_SCRIPT_ID))).thenReturn(List.of(
                ScriptResponse.builder().id(SCRIPT_ID).status(ACTIVE).build(),
                ScriptResponse.builder().id(ARCHIVED_SCRIPT_ID).status(ARCHIVED).build()));
    }

    private static ScriptRun scriptRun(List<String> defaultArgs) {
        return new ScriptRun(DISPATCHED, ScriptResponse.builder()
                .id(SCRIPT_ID)
                .shell(BASH)
                .scriptBody("echo $REGION")
                .defaultArgs(defaultArgs)
                .envVars(List.of(envVar("REGION", "eu", false), envVar("TOKEN", "s3cr3t", true)))
                .build());
    }

    private static RunScriptInput runInput(List<ScriptEnvVarInput> envVars, List<String> args) {
        RunScriptInput input = new RunScriptInput();
        input.setMachineId(MACHINE_ID);
        input.setScriptId(SCRIPT_ID);
        input.setPrivilegeLevel(ADMIN);
        input.setEnvVars(envVars);
        input.setArgs(args);
        return input;
    }

    private static BatchRunScriptInput draftRun(List<String> machineIds, String scriptBody, ScriptShell shell) {
        BatchRunScriptInput input = new BatchRunScriptInput();
        input.setMachineIds(machineIds);
        input.setScriptId(SCRIPT_ID);
        input.setPrivilegeLevel(ADMIN);
        input.setScriptBody(scriptBody);
        input.setShell(shell);
        return input;
    }

    private static ScriptEnvVarInput envVar(String name, String value, boolean secret) {
        return ScriptEnvVarInput.builder().name(name).value(value).secret(secret).build();
    }
}
