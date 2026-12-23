package com.openframe.client.service;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.auth.AgentAudit.SentRuns;
import com.openframe.client.support.TestEncryption;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.client.service.rmm.ScheduleFireDispatcher;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.document.rmm.schedule.DeviceFirstOnlineDispatch;
import com.openframe.data.document.rmm.schedule.DeviceOnlineDispatchStatus;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.schedule.ScheduleOfflineBehavior;
import com.openframe.data.document.rmm.schedule.ScheduleScriptExecution;
import com.openframe.data.document.rmm.schedule.ScheduledScriptCustomParams;
import com.openframe.data.document.rmm.script.Script;
import com.openframe.data.document.rmm.script.ScriptEnvVar;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.ScheduleScriptTrigger;
import com.openframe.data.document.rmm.script.ScriptShell;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.nats.rmm.model.ScriptScheduleExecutionItem;
import com.openframe.data.nats.rmm.model.ScriptScheduleExecutionMessage;
import com.openframe.data.nats.delivery.ScriptScheduleDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.DeviceOnlineDispatchRepository;
import com.openframe.data.repository.rmm.ScheduleScriptExecutionRepository;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.repository.rmm.ScriptRepository;
import com.openframe.data.service.rmm.ScheduleDeviceTargetResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.AdditionalAnswers.answerVoid;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Locks the batch wire shape of one schedule fire: one executionId (shared across scripts +
 * machines), a header row, per-(script, machine) leaves persisted RUNNING before publish, and
 * ONE batched NATS message per machine. Plus the "nothing to dispatch" no-ops.
 */
@ExtendWith(MockitoExtension.class)
class ScheduleFireDispatcherTest {

    private static final String TENANT = "tenant-1";
    private static final String SCHEDULE_ID = "sched-1";
    private static final String OWNER = "user-1";

    @Mock private ScheduleDeviceTargetResolver targetResolver;
    @Mock private ScriptRepository scriptRepository;
    @Mock private ScriptExecutionRepository scriptExecutionRepository;
    @Mock private ScheduleScriptExecutionRepository scheduleScriptExecutionRepository;
    @Mock private DeliveryRouter deliveryRouter;
    @Mock private MachineRepository machineRepository;
    @Mock private DeviceOnlineDispatchRepository dispatchRepository;
    @Mock private com.openframe.client.service.rmm.ScriptDeliveryRetryStore retryStore;
    @Mock private AgentAudit agentAudit;

    private ScheduleFireDispatcher dispatcher;
    private SentRuns sentRuns;

    @BeforeEach
    void setUp() {
        dispatcher = new ScheduleFireDispatcher(targetResolver, scriptRepository,
                scriptExecutionRepository, scheduleScriptExecutionRepository, deliveryRouter,
                machineRepository, dispatchRepository, retryStore, agentAudit);
        lenient().doAnswer(answerVoid((Object _, Object _, Supplier<SentRuns> work) -> sentRuns = work.get()))
                .when(agentAudit).runScriptSchedule(any(), any(), any());
    }

    @Test
    @DisplayName("dispatch: a stored secret stays encrypted in the seed and in the redelivery copy, only the wire form is plain")
    void dispatch_keepsSecretsSealed() {
        Instant now = Instant.now();
        ScheduleScript schedule = schedule(List.of("script-a"));
        Script script = script("script-a", ScriptShell.BASH);
        script.setEnvVars(List.of(ScriptEnvVar.builder().name("TOKEN").value("s3cr3t").secret(true).build()
                .sealed(TestEncryption::seal)));
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m1"));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m1", DeviceStatus.ONLINE)));
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any())).thenReturn(List.of(script));

        dispatcher.dispatch(schedule, now);

        ArgumentCaptor<ScriptScheduleDeliverySeed> seed = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter).dispatch(seed.capture());
        ScriptEnvVar sent = seed.getValue().getMessage().getScripts().get(0).getEnvVars().get(0);
        assertThat(sent.isEncrypted()).isTrue();
        assertThat(sent.getValue()).isNotEqualTo("s3cr3t");

        ArgumentCaptor<Object> stored = ArgumentCaptor.forClass(Object.class);
        verify(retryStore).store(anyString(), eq("m1"), any(), stored.capture());
        ScriptEnvVar kept = ((ScriptScheduleExecutionMessage) stored.getValue()).getScripts().get(0).getEnvVars().get(0);
        assertThat(kept.isEncrypted()).isTrue();
        assertThat(kept.getValue()).isNotEqualTo("s3cr3t");
    }

    @Test
    @DisplayName("dispatch: header persisted RUNNING, leaves per (script, machine), ONE batched message per machine")
    void dispatch_fansOutOneBatchPerMachine() {
        Instant now = Instant.now();
        ScheduleScript schedule = schedule(List.of("script-a", "script-b"));
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m1", "m2"));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m1", DeviceStatus.ONLINE), machine("m2", DeviceStatus.ONLINE)));
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any()))
                .thenReturn(List.of(script("script-a", ScriptShell.BASH), script("script-b", ScriptShell.POWERSHELL)));
        when(machineRepository.findCurrentOrganizationIds(TENANT, List.of("m1", "m2")))
                .thenReturn(Map.of("m1", "org-b", "m2", "org-a"));
        when(agentAudit.parentEventId()).thenReturn("event-parent");
        when(agentAudit.rootEventId()).thenReturn("event-root");

        dispatcher.dispatch(schedule, now);

        // 1. Header row — RUNNING, snapshotting the run.
        ArgumentCaptor<ScheduleScriptExecution> headerCaptor = ArgumentCaptor.forClass(ScheduleScriptExecution.class);
        verify(scheduleScriptExecutionRepository).save(headerCaptor.capture());
        ScheduleScriptExecution header = headerCaptor.getValue();
        assertThat(header.getTenantId()).isEqualTo(TENANT);
        assertThat(header.getScheduleId()).isEqualTo(SCHEDULE_ID);
        assertThat(header.getInitiatedBy()).isEqualTo(OWNER);
        assertThat(header.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(header.getTotalMachineCount()).isEqualTo(2);   // 2 machines targeted → denominator of "X of Y" progress UI
        assertThat(header.getDispatchedAt()).isNotNull();
        assertThat(header.getOrganizationIds()).containsExactly("org-a", "org-b");   // the customers of the fire's devices
        String runExecutionId = header.getExecutionId();
        assertThat(runExecutionId).isNotBlank();

        // 2. Leaves: 2 scripts x 2 machines = 4 rows in one saveAll, all RUNNING, shared executionId + scheduleId.
        ArgumentCaptor<List<ScriptExecution>> rowsCaptor = ArgumentCaptor.forClass(List.class);
        verify(scriptExecutionRepository).saveAll(rowsCaptor.capture());
        List<ScriptExecution> allRows = rowsCaptor.getValue();
        assertThat(allRows).hasSize(4);
        assertThat(allRows).allSatisfy(r -> {
            assertThat(r.getTenantId()).isEqualTo(TENANT);
            assertThat(r.getStatus()).isEqualTo(ExecutionStatus.QUEUED);
            assertThat(r.getInitiatedBy()).isEqualTo(OWNER);
            assertThat(r.getDispatchedAt()).isNotNull();
            assertThat(r.getScheduleId()).isEqualTo(SCHEDULE_ID);
            assertThat(r.getExecutionId()).isEqualTo(runExecutionId);
            assertThat(r.getParentEventId()).isEqualTo("event-parent");
            assertThat(r.getRootEventId()).isEqualTo("event-root");
        });
        assertThat(allRows).extracting(ScriptExecution::getScriptId).containsExactlyInAnyOrder(
                "script-a", "script-a", "script-b", "script-b");
        assertThat(allRows).extracting(ScriptExecution::getMachineId, ScriptExecution::getOrganizationId)
                .containsExactlyInAnyOrder(tuple("m1", "org-b"), tuple("m1", "org-b"), tuple("m2", "org-a"),
                        tuple("m2", "org-a"));

        // 3. Wire: ONE batched message per machine (2 machines → 2 publishes), each with BOTH scripts.
        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter, times(2)).dispatch(seedCaptor.capture());
        List<ScriptScheduleExecutionMessage> batches = seedCaptor.getAllValues().stream().map(ScriptScheduleDeliverySeed::getMessage).toList();
        assertThat(batches).allSatisfy(m -> assertThat(m.getMachineId()).isNull());   // one body for the whole fire
        assertThat(batches).allSatisfy(m -> {
            assertThat(m.getScheduleId()).isEqualTo(SCHEDULE_ID);
            assertThat(m.getExecutionId()).isEqualTo(runExecutionId);
            assertThat(m.getInitiatedBy()).isEqualTo(OWNER);
            assertThat(m.getScripts()).extracting(ScriptScheduleExecutionItem::getScriptId)
                    .containsExactly("script-a", "script-b");
        });
        assertThat(seedCaptor.getAllValues()).extracting(ScriptScheduleDeliverySeed::getMachineId)
                .containsExactlyInAnyOrder("m1", "m2");
        verify(retryStore, times(2)).store(eq(runExecutionId), anyString(), any(), any());
        assertThat(sentRuns).isEqualTo(new SentRuns(List.of("m1", "m2"), List.of(runExecutionId),
                List.of("script-a", "script-b")));
    }

    @Test
    @DisplayName("dispatch: no scripts or no assigned devices → nothing persisted or published")
    void dispatch_noScriptsOrDevices_isNoOp() {
        when(targetResolver.resolveTargetMachineIds(any())).thenReturn(List.of());   // no devices

        dispatcher.dispatch(schedule(List.of("script-a")), Instant.now());

        verifyNoInteractions(scriptRepository, scriptExecutionRepository,
                scheduleScriptExecutionRepository, deliveryRouter);
    }

    @Test
    @DisplayName("dispatch: all referenced scripts missing/inactive → resolved but nothing dispatched")
    void dispatch_noRunnableScripts_isNoOp() {
        when(targetResolver.resolveTargetMachineIds(any())).thenReturn(List.of("m1"));
        lenient().when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m1", DeviceStatus.ONLINE)));
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any())).thenReturn(List.of());   // none resolve

        dispatcher.dispatch(schedule(List.of("gone")), Instant.now());

        verify(scheduleScriptExecutionRepository, never()).save(any());
        verify(scriptExecutionRepository, never()).saveAll(any());
        verify(deliveryRouter, never()).dispatch(any());   // the router is asked which route holds a machine, nothing is sent
        assertThat(sentRuns).isEqualTo(SentRuns.none());
    }

    @Test
    @DisplayName("dispatch: a combined '-Name value' defaultArg is tokenized into separate argv tokens on the wire")
    void dispatch_tokenizesCombinedArgs() {
        when(targetResolver.resolveTargetMachineIds(any())).thenReturn(List.of("m1"));
        lenient().when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m1", DeviceStatus.ONLINE)));
        Script withArgs = Script.builder()
                .id("script-a").tenantId(TENANT).name("script-a").shell(ScriptShell.POWERSHELL)
                .privilegeLevel(PrivilegeLevel.USER).scriptBody("param($Bucket)")
                .defaultArgs(List.of("-Bucket BGCSouthVancouverIsland"))
                .defaultTimeoutSeconds(120).status(ScriptStatus.ACTIVE).build();
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any())).thenReturn(List.of(withArgs));

        dispatcher.dispatch(schedule(List.of("script-a")), Instant.now());

        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        ScriptScheduleExecutionMessage batch = seedCaptor.getValue().getMessage();
        assertThat(batch.getScripts().get(0).getArgs())
                .containsExactly("-Bucket", "BGCSouthVancouverIsland");   // name no longer leaks into the value
    }

    @Test
    @DisplayName("dispatch(schedule, machineIds, now): fires to exactly the given machines, bypassing the assignment lookup (DEVICE_ONLINE path)")
    void dispatch_toSpecificMachines_bypassesAssignmentLookup() {
        ScheduleScript schedule = schedule(List.of("script-a"));
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any()))
                .thenReturn(List.of(script("script-a", ScriptShell.POWERSHELL)));

        dispatcher.dispatch(schedule, List.of("m9"), Instant.now());

        verifyNoInteractions(targetResolver);   // caller supplied the machine; no reverse lookup
        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        ScriptScheduleExecutionMessage batch = seedCaptor.getValue().getMessage();
        assertThat(seedCaptor.getValue().getMachineId()).isEqualTo("m9");
    }

    @Test
    @DisplayName("dispatch: per-script custom params override args + env for that script only; others keep their defaults")
    void dispatch_customParamsOverrideArgsAndEnv() {
        when(targetResolver.resolveTargetMachineIds(any())).thenReturn(List.of("m1"));
        lenient().when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m1", DeviceStatus.ONLINE)));
        Script scriptA = Script.builder()
                .id("script-a").tenantId(TENANT).name("script-a").shell(ScriptShell.BASH)
                .privilegeLevel(PrivilegeLevel.USER).scriptBody("echo a")
                .defaultArgs(List.of("--default"))
                .envVars(List.of(ScriptEnvVar.builder().name("BASE").value("base-val").secret(false).build()))
                .defaultTimeoutSeconds(120).status(ScriptStatus.ACTIVE).build();
        Script scriptB = script("script-b", ScriptShell.POWERSHELL);   // no custom params → defaults
        scriptB.setDefaultArgs(List.of("--b-default"));
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any())).thenReturn(List.of(scriptA, scriptB));

        ScheduleScript schedule = schedule(List.of("script-a", "script-b"));
        schedule.setScriptCustomParams(List.of(ScheduledScriptCustomParams.builder()
                .scriptId("script-a")
                .args(List.of("--custom", "42"))
                .envVars(List.of(ScriptEnvVar.builder().name("OVERRIDE").value("custom-val").secret(false).build()))
                .build()));

        dispatcher.dispatch(schedule, Instant.now());

        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        ScriptScheduleExecutionMessage batch = seedCaptor.getValue().getMessage();
        List<ScriptScheduleExecutionItem> items = batch.getScripts();

        ScriptScheduleExecutionItem a = items.stream().filter(i -> i.getScriptId().equals("script-a")).findFirst().orElseThrow();
        assertThat(a.getArgs()).containsExactly("--custom", "42");                 // override args win
        assertThat(a.getEnvVars()).extracting(ScriptEnvVar::getName).containsExactly("OVERRIDE");  // full replace, not merge
        assertThat(a.getEnvVars()).extracting(ScriptEnvVar::getName).doesNotContain("BASE");

        ScriptScheduleExecutionItem b = items.stream().filter(i -> i.getScriptId().equals("script-b")).findFirst().orElseThrow();
        assertThat(b.getArgs()).containsExactly("--b-default");                    // no custom params → stored default
    }

    @Test
    @DisplayName("dispatch: a custom-params entry with null args/env inherits the script's defaults for that dimension")
    void dispatch_customParamsNullFieldsInheritDefaults() {
        when(targetResolver.resolveTargetMachineIds(any())).thenReturn(List.of("m1"));
        lenient().when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m1", DeviceStatus.ONLINE)));
        Script scriptA = Script.builder()
                .id("script-a").tenantId(TENANT).name("script-a").shell(ScriptShell.BASH)
                .privilegeLevel(PrivilegeLevel.USER).scriptBody("echo a")
                .defaultArgs(List.of("--default"))
                .envVars(List.of(ScriptEnvVar.builder().name("BASE").value("base-val").secret(false).build()))
                .defaultTimeoutSeconds(120).status(ScriptStatus.ACTIVE).build();
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any())).thenReturn(List.of(scriptA));

        ScheduleScript schedule = schedule(List.of("script-a"));
        schedule.setScriptCustomParams(List.of(ScheduledScriptCustomParams.builder()
                .scriptId("script-a")
                .args(List.of("--custom"))   // args overridden; envVars null → inherit
                .envVars(null)
                .build()));

        dispatcher.dispatch(schedule, Instant.now());

        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        ScriptScheduleExecutionMessage batch = seedCaptor.getValue().getMessage();
        ScriptScheduleExecutionItem a = batch.getScripts().get(0);
        assertThat(a.getArgs()).containsExactly("--custom");
        assertThat(a.getEnvVars()).extracting(ScriptEnvVar::getName).containsExactly("BASE");   // inherited default env
    }

    @Test
    @DisplayName("route before the engine, SKIP: an OFFLINE target is skipped — no leaf persisted, nothing published, no reconnect sentinel; only the online device runs")
    void dispatch_skip_offlineTargetNotDispatched() {
        Instant now = Instant.now();
        ScheduleScript schedule = schedule(List.of("script-a"));
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m-online", "m-offline"));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-online", DeviceStatus.ONLINE), machine("m-offline", DeviceStatus.OFFLINE)));
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any()))
                .thenReturn(List.of(script("script-a", ScriptShell.BASH)));

        dispatcher.dispatch(schedule, now);

        // Header counts only the online machine — the offline one is not part of this fire.
        ArgumentCaptor<ScheduleScriptExecution> headerCaptor = ArgumentCaptor.forClass(ScheduleScriptExecution.class);
        verify(scheduleScriptExecutionRepository).save(headerCaptor.capture());
        assertThat(headerCaptor.getValue().getTotalMachineCount()).isEqualTo(1);

        // Exactly one leaf, for the online machine — nothing persisted for the offline one.
        ArgumentCaptor<List<ScriptExecution>> rowsCaptor = ArgumentCaptor.forClass(List.class);
        verify(scriptExecutionRepository).saveAll(rowsCaptor.capture());
        assertThat(rowsCaptor.getValue()).extracting(ScriptExecution::getMachineId).containsExactly("m-online");

        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        InOrder sentThenStored = inOrder(deliveryRouter, agentAudit);
        sentThenStored.verify(deliveryRouter).dispatch(seedCaptor.capture());
        sentThenStored.verify(agentAudit).recordScheduleMissed(schedule, List.of("m-offline"));
        assertThat(seedCaptor.getValue().getMachineId()).isEqualTo("m-online");
        verifyNoInteractions(dispatchRepository);   // SKIP does not arm reconnect sentinels
    }

    @Test
    @DisplayName("online is decided by telemetryStatus: status ONLINE with telemetry OFFLINE is skipped like any offline target")
    void dispatch_statusOnlineTelemetryOffline_notDispatched() {
        // setup
        Instant now = Instant.now();
        ScheduleScript schedule = schedule(List.of("script-a"));
        Machine staleStatus = machine("m-stale", DeviceStatus.ONLINE);
        staleStatus.setTelemetryStatus(TelemetryStatus.OFFLINE);
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m-stale"));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any())).thenReturn(List.of(staleStatus));

        // execution
        dispatcher.dispatch(schedule, now);

        // verifications
        verify(deliveryRouter, never()).dispatch(any());
        verify(scheduleScriptExecutionRepository, never()).save(any());
        verifyNoInteractions(dispatchRepository);
    }

    @Test
    @DisplayName("a target with no telemetryStatus yet (pre-heartbeat document) is not online: skipped, nothing dispatched")
    void dispatch_nullTelemetryStatus_notDispatched() {
        // setup
        Instant now = Instant.now();
        ScheduleScript schedule = schedule(List.of("script-a"));
        Machine noTelemetry = machine("m-new", DeviceStatus.ONLINE);
        noTelemetry.setTelemetryStatus(null);
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m-new"));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any())).thenReturn(List.of(noTelemetry));

        // execution
        dispatcher.dispatch(schedule, now);

        // verifications
        verify(deliveryRouter, never()).dispatch(any());
        verify(scheduleScriptExecutionRepository, never()).save(any());
        verifyNoInteractions(dispatchRepository);
    }

    @Test
    @DisplayName("route before the engine, RETRY_ON_RECONNECT: OFFLINE target is held here (sentinel armed NEW + expiresAt), ONLINE target is dispatched")
    void dispatch_retryOnReconnect_armsOfflineDispatchesOnline() {
        Instant now = Instant.now();
        ScheduleScript schedule = retrySchedule(List.of("script-a"), 7200L);
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m-online", "m-offline"));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-online", DeviceStatus.ONLINE), machine("m-offline", DeviceStatus.OFFLINE)));
        when(dispatchRepository.findByTenantIdAndMachineIdAndScheduleId(TENANT, "m-offline", SCHEDULE_ID))
                .thenReturn(Optional.empty());
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any()))
                .thenReturn(List.of(script("script-a", ScriptShell.BASH)));

        dispatcher.dispatch(schedule, now);

        ArgumentCaptor<DeviceFirstOnlineDispatch> sentinelCaptor = ArgumentCaptor.forClass(DeviceFirstOnlineDispatch.class);
        verify(dispatchRepository).save(sentinelCaptor.capture());
        DeviceFirstOnlineDispatch sentinel = sentinelCaptor.getValue();
        assertThat(sentinel.getMachineId()).isEqualTo("m-offline");
        assertThat(sentinel.getScheduleId()).isEqualTo(SCHEDULE_ID);
        assertThat(sentinel.getStatus()).isEqualTo(DeviceOnlineDispatchStatus.NEW);
        assertThat(sentinel.getExpiresAt()).isEqualTo(now.plusSeconds(7200));

        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        ScriptScheduleExecutionMessage batch = seedCaptor.getValue().getMessage();
        assertThat(seedCaptor.getValue().getMachineId()).isEqualTo("m-online");
        ArgumentCaptor<ScheduleScriptExecution> headerCaptor = ArgumentCaptor.forClass(ScheduleScriptExecution.class);
        verify(scheduleScriptExecutionRepository).save(headerCaptor.capture());
        assertThat(headerCaptor.getValue().getTotalMachineCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("route before the engine, RETRY_ON_RECONNECT: ALL targets OFFLINE → all armed here, nothing published, no header")
    void dispatch_retryOnReconnect_allOffline_armsAllNoDispatch() {
        Instant now = Instant.now();
        ScheduleScript schedule = retrySchedule(List.of("script-a"), 3600L);
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m1", "m2"));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m1", DeviceStatus.OFFLINE), machine("m2", DeviceStatus.OFFLINE)));
        when(dispatchRepository.findByTenantIdAndMachineIdAndScheduleId(eq(TENANT), anyString(), eq(SCHEDULE_ID)))
                .thenReturn(Optional.empty());

        dispatcher.dispatch(schedule, now);

        verify(dispatchRepository, times(2)).save(any(DeviceFirstOnlineDispatch.class));
        verify(scheduleScriptExecutionRepository, never()).save(any());   // no online target → no fire
        verify(deliveryRouter, never()).dispatch(any());   // the router is asked which route holds a machine, nothing is sent
        verify(agentAudit).recordScheduleMissed(schedule, List.of());
    }

    @Test
    @DisplayName("route before the engine, RETRY_ON_RECONNECT: a target without a Machine record is armed here, not dispatched")
    void dispatch_retryOnReconnect_notOnlineIsArmedNotDispatched() {
        Instant now = Instant.now();
        ScheduleScript schedule = retrySchedule(List.of("script-a"), 3600L);
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m-unknown"));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any())).thenReturn(List.of());
        when(dispatchRepository.findByTenantIdAndMachineIdAndScheduleId(TENANT, "m-unknown", SCHEDULE_ID))
                .thenReturn(Optional.empty());

        dispatcher.dispatch(schedule, now);

        // Only ONLINE devices run; a not-found (non-ONLINE) target is armed for reconnect, NOT dispatched.
        ArgumentCaptor<DeviceFirstOnlineDispatch> sentinelCaptor = ArgumentCaptor.forClass(DeviceFirstOnlineDispatch.class);
        verify(dispatchRepository).save(sentinelCaptor.capture());
        assertThat(sentinelCaptor.getValue().getMachineId()).isEqualTo("m-unknown");
        verify(deliveryRouter, never()).dispatch(any());
    }

    @Test
    @DisplayName("armReconnectRetry(single): writes NEW with the caller's firstSeenAt/expiresAt verbatim (occurrence-relative window)")
    void armReconnectRetry_singleMachine_usesCallerChosenWindow() {
        ScheduleScript schedule = retrySchedule(List.of("script-a"), 3600L);
        Instant firstSeenAt = Instant.parse("2026-09-15T06:05:00Z");
        Instant expiresAt = Instant.parse("2026-09-15T06:30:00Z");   // fireAt(06:00Z) + window, NOT firstSeenAt + window
        when(dispatchRepository.findByTenantIdAndMachineIdAndScheduleId(TENANT, "m-off", SCHEDULE_ID))
                .thenReturn(Optional.empty());

        dispatcher.armReconnectRetry(schedule, "m-off", firstSeenAt, expiresAt);

        ArgumentCaptor<DeviceFirstOnlineDispatch> captor = ArgumentCaptor.forClass(DeviceFirstOnlineDispatch.class);
        verify(dispatchRepository).save(captor.capture());
        DeviceFirstOnlineDispatch sentinel = captor.getValue();
        assertThat(sentinel.getMachineId()).isEqualTo("m-off");
        assertThat(sentinel.getScheduleId()).isEqualTo(SCHEDULE_ID);
        assertThat(sentinel.getStatus()).isEqualTo(DeviceOnlineDispatchStatus.NEW);
        assertThat(sentinel.getFirstSeenAt()).isEqualTo(firstSeenAt);
        assertThat(sentinel.getExpiresAt()).isEqualTo(expiresAt);
        assertThat(sentinel.getDispatchedAt()).isNull();
    }

    @Test
    @DisplayName("route that holds the batch, SKIP: every target is dispatched at once with the skip rule, nothing armed, nobody asked who is online")
    void dispatch_heldRoute_skip_everyTargetDispatchedWithTheSkipRule() {
        Instant now = Instant.now();
        ScheduleScript schedule = schedule(List.of("script-a"));
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m-online", "m-offline"));
        when(deliveryRouter.holdsForOfflineMachine(eq(DeliveryType.SCRIPT_SCHEDULE), anyString())).thenReturn(true);
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any()))
                .thenReturn(List.of(script("script-a", ScriptShell.BASH)));

        dispatcher.dispatch(schedule, now);

        ArgumentCaptor<ScheduleScriptExecution> headerCaptor = ArgumentCaptor.forClass(ScheduleScriptExecution.class);
        verify(scheduleScriptExecutionRepository).save(headerCaptor.capture());
        assertThat(headerCaptor.getValue().getTotalMachineCount()).isEqualTo(2);
        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter, times(2)).dispatch(seedCaptor.capture());
        assertThat(seedCaptor.getAllValues()).extracting(ScriptScheduleDeliverySeed::getMachineId).containsExactly("m-online", "m-offline");
        assertThat(seedCaptor.getAllValues()).allSatisfy(seed -> {
            assertThat(seed.getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.SKIP);
            assertThat(seed.getReconnectWindowSeconds()).isNull();
        });
        verify(machineRepository, never()).findByTenantIdAndMachineIdIn(any(), any());
        verifyNoInteractions(dispatchRepository);
    }

    @Test
    @DisplayName("route that holds the batch, RETRY_ON_RECONNECT: every target is dispatched with the schedule's window, nothing armed here")
    void dispatch_heldRoute_retryOnReconnect_everyTargetDispatchedWithTheWindow() {
        Instant now = Instant.now();
        ScheduleScript schedule = retrySchedule(List.of("script-a"), 7200L);
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m-online", "m-offline"));
        when(deliveryRouter.holdsForOfflineMachine(eq(DeliveryType.SCRIPT_SCHEDULE), anyString())).thenReturn(true);
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any()))
                .thenReturn(List.of(script("script-a", ScriptShell.BASH)));

        dispatcher.dispatch(schedule, now);

        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter, times(2)).dispatch(seedCaptor.capture());
        assertThat(seedCaptor.getAllValues()).allSatisfy(seed -> {
            assertThat(seed.getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.RETRY_ON_RECONNECT);
            assertThat(seed.getReconnectWindowSeconds()).isEqualTo(7200L);
        });
        verify(machineRepository, never()).findByTenantIdAndMachineIdIn(any(), any());
        verifyNoInteractions(dispatchRepository);
    }

    @Test
    @DisplayName("mixed routes, RETRY_ON_RECONNECT: the machine the engine holds is dispatched with the window, the offline one on the old route is armed here")
    void dispatch_mixedRoutes_heldDispatchedAndTheOtherArmedHere() {
        Instant now = Instant.now();
        ScheduleScript schedule = retrySchedule(List.of("script-a"), 3600L);
        when(targetResolver.resolveTargetMachineIds(schedule)).thenReturn(List.of("m-new", "m-old"));
        when(deliveryRouter.holdsForOfflineMachine(eq(DeliveryType.SCRIPT_SCHEDULE), anyString()))
                .thenAnswer(invocation -> "m-new".equals(invocation.getArgument(1)));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-old", DeviceStatus.OFFLINE)));
        when(dispatchRepository.findByTenantIdAndMachineIdAndScheduleId(TENANT, "m-old", SCHEDULE_ID))
                .thenReturn(Optional.empty());
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any()))
                .thenReturn(List.of(script("script-a", ScriptShell.BASH)));

        dispatcher.dispatch(schedule, now);

        ArgumentCaptor<DeviceFirstOnlineDispatch> sentinelCaptor = ArgumentCaptor.forClass(DeviceFirstOnlineDispatch.class);
        verify(dispatchRepository).save(sentinelCaptor.capture());
        assertThat(sentinelCaptor.getValue().getMachineId()).isEqualTo("m-old");
        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        assertThat(seedCaptor.getValue().getMachineId()).isEqualTo("m-new");
        assertThat(seedCaptor.getValue().getReconnectWindowSeconds()).isEqualTo(3600L);
        ArgumentCaptor<ScheduleScriptExecution> headerCaptor = ArgumentCaptor.forClass(ScheduleScriptExecution.class);
        verify(scheduleScriptExecutionRepository).save(headerCaptor.capture());
        assertThat(headerCaptor.getValue().getTotalMachineCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("dispatchHeldUntil: one machine, the window is what is left until the deadline")
    void dispatchHeldUntil_windowIsTheTimeLeftUntilTheDeadline() {
        Instant now = Instant.parse("2026-09-15T06:05:00Z");
        ScheduleScript schedule = retrySchedule(List.of("script-a"), 3600L);
        when(scriptRepository.findByTenantIdAndIdIn(eq(TENANT), any()))
                .thenReturn(List.of(script("script-a", ScriptShell.BASH)));

        dispatcher.dispatchHeldUntil(schedule, "m-off", now, Instant.parse("2026-09-15T06:30:00Z"));

        ArgumentCaptor<ScriptScheduleDeliverySeed> seedCaptor = ArgumentCaptor.forClass(ScriptScheduleDeliverySeed.class);
        verify(deliveryRouter).dispatch(seedCaptor.capture());
        assertThat(seedCaptor.getValue().getMachineId()).isEqualTo("m-off");
        assertThat(seedCaptor.getValue().getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.RETRY_ON_RECONNECT);
        assertThat(seedCaptor.getValue().getReconnectWindowSeconds()).isEqualTo(1500L);
        verifyNoInteractions(dispatchRepository);
    }

    private static ScheduleScript schedule(List<String> scriptIds) {
        return ScheduleScript.builder()
                .id(SCHEDULE_ID)
                .tenantId(TENANT)
                .name("sched")
                .status(ScriptStatus.ACTIVE)
                .createdBy(OWNER)
                .scriptIds(scriptIds)
                .build();
    }

    private static ScheduleScript retrySchedule(List<String> scriptIds, long windowSeconds) {
        return ScheduleScript.builder()
                .id(SCHEDULE_ID)
                .tenantId(TENANT)
                .name("sched")
                .status(ScriptStatus.ACTIVE)
                .createdBy(OWNER)
                .scriptIds(scriptIds)
                .trigger(ScheduleScriptTrigger.DATE_TIME)
                .offlineBehavior(ScheduleOfflineBehavior.RETRY_ON_RECONNECT)
                .reconnectWindowSeconds(windowSeconds)
                .build();
    }


    private static Script script(String id, ScriptShell shell) {
        return Script.builder()
                .id(id)
                .tenantId(TENANT)
                .name(id)
                .shell(shell)
                .privilegeLevel(PrivilegeLevel.USER)
                .scriptBody("echo " + id)
                .defaultTimeoutSeconds(120)
                .status(ScriptStatus.ACTIVE)
                .build();
    }

    private static Machine machine(String machineId, DeviceStatus status) {
        Machine m = new Machine();
        m.setTenantId(TENANT);
        m.setMachineId(machineId);
        m.setStatus(status);
        m.setTelemetryStatus(status == DeviceStatus.ONLINE ? TelemetryStatus.ONLINE : TelemetryStatus.OFFLINE);
        return m;
    }
}
