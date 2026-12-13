package com.openframe.api.service.rmm.script;

import com.openframe.api.dto.rmm.DispatchResponse;
import com.openframe.api.dto.rmm.schedule.ScriptScheduleResponse;
import com.openframe.api.dto.rmm.script.BatchRunScriptInput;
import com.openframe.api.dto.rmm.script.RunScriptInput;
import com.openframe.api.dto.rmm.script.ScriptEnvVarInput;
import com.openframe.api.dto.rmm.script.ScriptResponse;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.mapper.ScriptSecretSealer;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.ApiAudit.ScheduleRun;
import com.openframe.api.service.ApiAudit.ScriptRun;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.schedule.ScheduleScriptDeviceService;
import com.openframe.api.service.rmm.schedule.ScheduleScriptService;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.script.ScriptShell;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.rmm.publisher.ScriptNatsPublisher;
import com.openframe.data.repository.rmm.ScheduleScriptExecutionRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.function.Supplier;

import static com.openframe.data.document.rmm.script.ExecutionSource.AI_ASSISTANT;
import static com.openframe.data.document.rmm.script.ExecutionSource.MANUAL;
import static com.openframe.data.document.rmm.script.PrivilegeLevel.ADMIN;
import static com.openframe.data.document.rmm.script.ScriptShell.BASH;
import static com.openframe.data.document.rmm.script.ScriptShell.POWERSHELL;
import static com.openframe.data.document.rmm.script.ScriptStatus.ACTIVE;
import static com.openframe.data.document.rmm.script.ScriptStatus.ARCHIVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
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
    private ApiAudit apiAudit;

    @InjectMocks
    private ScriptDispatchService scriptDispatchService;

    private Object dispatched;

    @Test
    void runScript_refused_keepsTheAskedRun() {
        when(apiAudit.runScript(any(), any(), any())).thenAnswer(invocation -> {
            dispatched = invocation.<Supplier<ScriptRun>>getArgument(2).get();
            return ((ScriptRun) dispatched).response();
        });
        refusedDevice();
        RunScriptInput input = runInput();

        assertThatThrownBy(() -> scriptDispatchService.runScript(input, USER_ID, MANUAL))
                .isInstanceOf(DeviceNotFoundException.class)
                .hasMessage("Machine not found: machine-1");

        verify(apiAudit).runScript(eq(input), eq(MANUAL), any());
    }

    @Test
    void batchRunScript_draftRefused_keepsTheDraftAndItsShell() {
        batchRunsTheWork();
        doThrow(new DeviceNotFoundException("Machine not found: machine-2"))
                .when(deviceService).verifyDispatchable(List.of(MACHINE_ID, OTHER_MACHINE_ID));
        BatchRunScriptInput draft = draftRun(List.of(MACHINE_ID, OTHER_MACHINE_ID), "Write-Output $env:REGION",
                POWERSHELL);

        assertThatThrownBy(() -> scriptDispatchService.batchRunScript(draft, USER_ID, AI_ASSISTANT))
                .isInstanceOf(DeviceNotFoundException.class)
                .hasMessage("Machine not found: machine-2");

        verify(apiAudit).batchRunScript(eq(draft), eq(AI_ASSISTANT), any());
    }

    @Test
    void batchRunScript_draftWithoutShell_storesTheScriptsShell() {
        batchRunsTheWork();
        savedScript();

        scriptDispatchService.batchRunScript(draftRun(List.of(MACHINE_ID), "du -sh /tmp", null), USER_ID,
                AI_ASSISTANT);

        assertThat(((ScriptRun) dispatched).script().getShell()).isEqualTo(BASH);
    }

    @Test
    void runSchedule_archivedScript_storesOnlyTheScriptsSent() {
        scheduleRunsTheWork();
        scheduleOn(List.of(MACHINE_ID, OTHER_MACHINE_ID));

        DispatchResponse response = scriptDispatchService.runSchedule(SCHEDULE_ID, USER_ID);

        assertThat((ScheduleRun) dispatched)
                .returns(response, ScheduleRun::response)
                .returns(List.of(MACHINE_ID, OTHER_MACHINE_ID), ScheduleRun::machineIds)
                .returns(List.of(SCRIPT_ID), ScheduleRun::scriptIds);
    }

    @Test
    void runSchedule_refused_storesNoDetailsOrDevice() {
        scheduleRunsTheWork();
        when(scheduleScriptService.get(SCHEDULE_ID)).thenReturn(ScriptScheduleResponse.builder()
                .id(SCHEDULE_ID)
                .scriptIds(List.of(SCRIPT_ID))
                .build());
        when(scheduleScriptDeviceService.getMachineIds(SCHEDULE_ID)).thenReturn(List.of());

        assertThatThrownBy(() -> scriptDispatchService.runSchedule(SCHEDULE_ID, USER_ID))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Schedule has no assigned devices: schedule-1");

        assertThat(dispatched).isNull();
    }

    private void batchRunsTheWork() {
        when(apiAudit.batchRunScript(any(), any(), any())).thenAnswer(invocation -> {
            dispatched = invocation.<Supplier<ScriptRun>>getArgument(2).get();
            return ((ScriptRun) dispatched).response();
        });
    }

    private void scheduleRunsTheWork() {
        when(apiAudit.runSchedule(eq(SCHEDULE_ID), any())).thenAnswer(invocation -> {
            dispatched = invocation.<Supplier<ScheduleRun>>getArgument(1).get();
            return ((ScheduleRun) dispatched).response();
        });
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

    private void refusedDevice() {
        doThrow(new DeviceNotFoundException("Machine not found: machine-1"))
                .when(deviceService).verifyDispatchable(MACHINE_ID);
    }

    private void scheduleOn(List<String> machineIds) {
        when(scheduleScriptService.get(SCHEDULE_ID)).thenReturn(ScriptScheduleResponse.builder()
                .id(SCHEDULE_ID)
                .scriptIds(List.of(SCRIPT_ID, ARCHIVED_SCRIPT_ID))
                .build());
        when(scheduleScriptDeviceService.getMachineIds(SCHEDULE_ID)).thenReturn(machineIds);
        when(scriptService.getScriptsByIds(List.of(SCRIPT_ID, ARCHIVED_SCRIPT_ID))).thenReturn(List.of(
                ScriptResponse.builder().id(SCRIPT_ID).status(ACTIVE).build(),
                ScriptResponse.builder().id(ARCHIVED_SCRIPT_ID).status(ARCHIVED).build()));
    }

    private static RunScriptInput runInput() {
        RunScriptInput input = new RunScriptInput();
        input.setMachineId(MACHINE_ID);
        input.setScriptId(SCRIPT_ID);
        input.setPrivilegeLevel(ADMIN);
        input.setEnvVars(List.of(envVar("REGION", "eu", false), envVar("TOKEN", null, true)));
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
