package com.openframe.data.nats.delivery.route;

import com.openframe.data.document.clientconfiguration.OpenFrameClientConfiguration;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.delivery.ClientUninstallDeliverySeed;
import com.openframe.data.nats.delivery.ClientUpdateDeliverySeed;
import com.openframe.data.nats.delivery.ScriptScheduleDeliverySeed;
import com.openframe.data.nats.rmm.model.ScriptScheduleExecutionMessage;
import com.openframe.data.service.machine.AgentVersionService;
import com.openframe.delivery.dispatch.DeliveryHandOffFailedException;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.spec.DeliveryAudience;
import com.openframe.delivery.spec.DeliverySeed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// the routes as they stand: the legacy one carries the script batch alone, the engine every type with a spec
@ExtendWith(MockitoExtension.class)
class DeliveryRouterTest {

    private static final String MACHINE_ID = "mach-42";
    private static final String NEW_MACHINE_ID = "mach-new";
    private static final String OTHER_NEW_MACHINE_ID = "mach-new-2";
    private static final String OLD_MACHINE_ID = "mach-old";
    private static final String UNKNOWN_MACHINE_ID = "mach-unknown";

    @Mock private ObjectProvider<DeliveryRoute> routes;
    @Mock private AgentVersionService agentVersions;
    @Mock private DeliveryMetrics metrics;
    @Mock private DeliveryRoute legacy;
    @Mock private DeliveryRoute engine;

    private DeliveryRouter router;
    private ScriptScheduleDeliverySeed scriptBatch;
    private ClientUninstallDeliverySeed uninstall;
    private ClientUpdateDeliverySeed everyMachine;

    @BeforeEach
    void setUp() {
        lenient().when(legacy.getGeneration()).thenReturn(0);
        lenient().when(legacy.getTypes()).thenReturn(EnumSet.of(DeliveryType.SCRIPT_SCHEDULE));
        lenient().when(engine.getGeneration()).thenReturn(1);
        lenient().when(engine.getTypes()).thenReturn(EnumSet.of(DeliveryType.SCRIPT_SCHEDULE, DeliveryType.CLIENT_UNINSTALL,
                DeliveryType.CLIENT_UPDATE, DeliveryType.CLIENT_FEATURE_FLAGS));
        when(routes.orderedStream()).thenReturn(Stream.of(legacy, engine));
        router = new DeliveryRouter(routes, agentVersions, metrics);
        ScriptScheduleExecutionMessage batch = ScriptScheduleExecutionMessage.builder().executionId("exec-1").build();
        scriptBatch = ScriptScheduleDeliverySeed.skippingOffline(MACHINE_ID, batch);
        uninstall = new ClientUninstallDeliverySeed(MACHINE_ID);
        everyMachine = ClientUpdateDeliverySeed.forEveryMachine(OpenFrameClientConfiguration.builder().version("1.6.0").build());
    }

    @Test
    void dispatch_engineReachesTheMachine_newestGenerationWins() {
        // setup
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.of("1.6.0"));
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.6.0")).thenReturn(true);

        // execution
        boolean carried = router.dispatch(scriptBatch);

        // verifications
        assertThat(carried).isTrue();
        verify(engine).send(scriptBatch);
        verify(legacy, never()).send(any());
    }

    @Test
    void dispatch_scriptBatchForAnAgentBelowTheEngine_legacyCarriesIt() {
        // setup
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.of("1.5.0"));
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(false);
        when(legacy.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(true);

        // execution
        boolean carried = router.dispatch(scriptBatch);

        // verifications
        assertThat(carried).isTrue();
        verify(legacy).send(scriptBatch);
        verify(engine, never()).send(any());
    }

    @Test
    void dispatch_versionUnknown_routesAskedWithAnEmptyVersion() {
        // setup
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.empty());
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "")).thenReturn(false);
        when(legacy.canReach(DeliveryType.SCRIPT_SCHEDULE, "")).thenReturn(true);

        // execution
        boolean carried = router.dispatch(scriptBatch);

        // verifications
        assertThat(carried).isTrue();
        verify(legacy).send(scriptBatch);
    }

    @Test
    void dispatch_engineOnlyTypeForAnAgentTheEngineDoesNotAdmit_nothingSentAndReportedSo() {
        // setup
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.of("1.5.0"));
        when(engine.canReach(DeliveryType.CLIENT_UNINSTALL, "1.5.0")).thenReturn(false);

        // execution
        boolean carried = router.dispatch(uninstall);

        // verifications
        assertThat(carried).isFalse();
        verify(engine, never()).send(any());
        verify(legacy, never()).canReach(any(), any());
        verify(legacy, never()).send(any());
        verify(metrics).recordUnreachable(DeliveryType.CLIENT_UNINSTALL, DeliveryAudience.MACHINE);
    }

    @Test
    void dispatch_noRouteReachesTheMachine_nothingSentAndReportedSo() {
        // setup
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.of("1.5.0"));
        when(engine.canReach(any(), anyString())).thenReturn(false);
        when(legacy.canReach(any(), anyString())).thenReturn(false);

        // execution
        boolean carried = router.dispatch(scriptBatch);

        // verifications
        assertThat(carried).isFalse();
        verify(engine, never()).send(any());
        verify(legacy, never()).send(any());
        verify(metrics).recordUnreachable(DeliveryType.SCRIPT_SCHEDULE, DeliveryAudience.MACHINE);
    }

    @Test
    void dispatch_everyMachine_theEngineAloneCarriesIt() {
        // setup
        when(engine.canReachEveryMachine(DeliveryType.CLIENT_UPDATE)).thenReturn(true);

        // execution
        boolean carried = router.dispatch(everyMachine);

        // verifications
        assertThat(carried).isTrue();
        verify(engine).sendToEveryMachine(everyMachine);
        verify(legacy, never()).canReachEveryMachine(any());
        verify(legacy, never()).sendToEveryMachine(any());
        verify(agentVersions, never()).find(any());
    }

    @Test
    void dispatch_everyMachineEngineClosed_nothingSentAndReportedSo() {
        // setup
        when(engine.canReachEveryMachine(DeliveryType.CLIENT_UPDATE)).thenReturn(false);

        // execution
        boolean carried = router.dispatch(everyMachine);

        // verifications
        assertThat(carried).isFalse();
        verify(engine, never()).sendToEveryMachine(any());
        verify(legacy, never()).sendToEveryMachine(any());
        verify(metrics).recordUnreachable(DeliveryType.CLIENT_UPDATE, DeliveryAudience.EVERY_MACHINE);
    }

    @Test
    void dispatchAll_seedsOfTwoRoutes_versionsReadOnceAndEachRouteTakesItsSeedsInOneHandOffInOrder() {
        // setup
        ScriptScheduleDeliverySeed forNew = scriptBatchFor(NEW_MACHINE_ID);
        ScriptScheduleDeliverySeed forOld = scriptBatchFor(OLD_MACHINE_ID);
        ScriptScheduleDeliverySeed forOtherNew = scriptBatchFor(OTHER_NEW_MACHINE_ID);
        ScriptScheduleDeliverySeed forUnknown = scriptBatchFor(UNKNOWN_MACHINE_ID);
        Set<String> machineIds = Set.of(NEW_MACHINE_ID, OLD_MACHINE_ID, OTHER_NEW_MACHINE_ID, UNKNOWN_MACHINE_ID);
        when(agentVersions.findAll(machineIds)).thenReturn(
                Map.of(NEW_MACHINE_ID, "1.6.0", OLD_MACHINE_ID, "1.5.0", OTHER_NEW_MACHINE_ID, "1.6.0"));
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.6.0")).thenReturn(true);
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(false);
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "")).thenReturn(false);
        when(legacy.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(true);
        when(legacy.canReach(DeliveryType.SCRIPT_SCHEDULE, "")).thenReturn(true);

        // execution
        List<DeliverySeed> unreachable = router.dispatchAll(List.of(forNew, forOld, forOtherNew, forUnknown));

        // verifications
        assertThat(unreachable).isEmpty();
        verify(agentVersions).findAll(machineIds);
        verify(agentVersions, never()).find(any());
        verify(engine).sendAll(List.of(forNew, forOtherNew));
        verify(legacy).sendAll(List.of(forOld, forUnknown));
        verify(engine, never()).send(any());
        verify(legacy, never()).send(any());
        verify(metrics, never()).recordUnreachable(any(), any());
    }

    @Test
    void dispatchAll_seedsNoRouteReaches_returnedAndCountedAndTheOthersSent() {
        // setup
        ClientUninstallDeliverySeed forNew = new ClientUninstallDeliverySeed(NEW_MACHINE_ID);
        ClientUninstallDeliverySeed forOld = new ClientUninstallDeliverySeed(OLD_MACHINE_ID);
        ClientUninstallDeliverySeed forUnknown = new ClientUninstallDeliverySeed(UNKNOWN_MACHINE_ID);
        Set<String> machineIds = Set.of(NEW_MACHINE_ID, OLD_MACHINE_ID, UNKNOWN_MACHINE_ID);
        when(agentVersions.findAll(machineIds)).thenReturn(Map.of(NEW_MACHINE_ID, "1.6.0", OLD_MACHINE_ID, "1.5.0"));
        when(engine.canReach(DeliveryType.CLIENT_UNINSTALL, "1.6.0")).thenReturn(true);
        when(engine.canReach(DeliveryType.CLIENT_UNINSTALL, "1.5.0")).thenReturn(false);
        when(engine.canReach(DeliveryType.CLIENT_UNINSTALL, "")).thenReturn(false);

        // execution
        List<DeliverySeed> unreachable = router.dispatchAll(List.of(forOld, forNew, forUnknown));

        // verifications
        assertThat(unreachable).containsExactly(forOld, forUnknown);
        verify(engine).sendAll(List.of(forNew));
        verify(legacy, never()).sendAll(anyCollection());
        verify(metrics, times(2)).recordUnreachable(DeliveryType.CLIENT_UNINSTALL, DeliveryAudience.MACHINE);
    }

    @Test
    void dispatchAll_noSeedARouteReaches_allReturnedAndNothingSent() {
        // setup
        ClientUninstallDeliverySeed forOld = new ClientUninstallDeliverySeed(OLD_MACHINE_ID);
        Set<String> machineIds = Set.of(OLD_MACHINE_ID);
        when(agentVersions.findAll(machineIds)).thenReturn(Map.of(OLD_MACHINE_ID, "1.5.0"));
        when(engine.canReach(DeliveryType.CLIENT_UNINSTALL, "1.5.0")).thenReturn(false);

        // execution
        List<DeliverySeed> unreachable = router.dispatchAll(List.of(forOld));

        // verifications
        assertThat(unreachable).containsExactly(forOld);
        verify(engine, never()).sendAll(anyCollection());
        verify(legacy, never()).sendAll(anyCollection());
        verify(metrics).recordUnreachable(DeliveryType.CLIENT_UNINSTALL, DeliveryAudience.MACHINE);
    }

    @Test
    void dispatchAll_aSeedForEveryMachine_refusedBeforeAnythingIsReadOrSent() {
        // execution + verifications
        assertThatThrownBy(() -> router.dispatchAll(List.of(uninstall, everyMachine)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CLIENT_UPDATE");
        verifyNoInteractions(agentVersions, metrics);
        verify(engine, never()).sendAll(anyCollection());
        verify(engine, never()).sendToEveryMachine(any());
    }

    @Test
    void dispatchAll_handOffOfOneRouteFails_theOtherRouteStillSendsAndTheFailedAndUnreachableMachinesNamed() {
        // setup
        ScriptScheduleDeliverySeed forNew = scriptBatchFor(NEW_MACHINE_ID);
        ScriptScheduleDeliverySeed forOtherNew = scriptBatchFor(OTHER_NEW_MACHINE_ID);
        ScriptScheduleDeliverySeed forOld = scriptBatchFor(OLD_MACHINE_ID);
        ClientUninstallDeliverySeed forUnknown = new ClientUninstallDeliverySeed(UNKNOWN_MACHINE_ID);
        Set<String> machineIds = Set.of(NEW_MACHINE_ID, OTHER_NEW_MACHINE_ID, OLD_MACHINE_ID, UNKNOWN_MACHINE_ID);
        IllegalStateException kafkaDown = new IllegalStateException("kafka down");
        DeliveryHandOffFailedException engineFailed =
                new DeliveryHandOffFailedException(List.of(OTHER_NEW_MACHINE_ID), kafkaDown);
        when(agentVersions.findAll(machineIds)).thenReturn(
                Map.of(NEW_MACHINE_ID, "1.6.0", OTHER_NEW_MACHINE_ID, "1.6.0", OLD_MACHINE_ID, "1.5.0"));
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.6.0")).thenReturn(true);
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(false);
        when(engine.canReach(DeliveryType.CLIENT_UNINSTALL, "")).thenReturn(false);
        when(legacy.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(true);
        doThrow(engineFailed).when(engine).sendAll(anyCollection());

        // execution + verifications
        assertThatThrownBy(() -> router.dispatchAll(List.of(forNew, forOtherNew, forOld, forUnknown)))
                .isInstanceOfSatisfying(DeliveryHandOffFailedException.class, handOffFailed ->
                        assertThat(handOffFailed.getMachineIds())
                                .containsExactly(OTHER_NEW_MACHINE_ID, UNKNOWN_MACHINE_ID))
                .hasCause(engineFailed);
        verify(engine).sendAll(List.of(forNew, forOtherNew));
        verify(legacy).sendAll(List.of(forOld));
        verify(metrics).recordUnreachable(DeliveryType.CLIENT_UNINSTALL, DeliveryAudience.MACHINE);
    }

    @Test
    void dispatchAll_handOffsOfBothRoutesFail_theMachinesOfBothNamedAndTheFirstFailureIsTheCause() {
        // setup
        ScriptScheduleDeliverySeed forNew = scriptBatchFor(NEW_MACHINE_ID);
        ScriptScheduleDeliverySeed forOld = scriptBatchFor(OLD_MACHINE_ID);
        Set<String> machineIds = Set.of(NEW_MACHINE_ID, OLD_MACHINE_ID);
        DeliveryHandOffFailedException engineFailed =
                new DeliveryHandOffFailedException(List.of(NEW_MACHINE_ID), new IllegalStateException("kafka down"));
        DeliveryHandOffFailedException legacyFailed =
                new DeliveryHandOffFailedException(List.of(OLD_MACHINE_ID), new IllegalStateException("nats down"));
        when(agentVersions.findAll(machineIds)).thenReturn(Map.of(NEW_MACHINE_ID, "1.6.0", OLD_MACHINE_ID, "1.5.0"));
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.6.0")).thenReturn(true);
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(false);
        when(legacy.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(true);
        doThrow(engineFailed).when(engine).sendAll(anyCollection());
        doThrow(legacyFailed).when(legacy).sendAll(anyCollection());

        // execution + verifications
        assertThatThrownBy(() -> router.dispatchAll(List.of(forNew, forOld)))
                .isInstanceOfSatisfying(DeliveryHandOffFailedException.class, handOffFailed ->
                        assertThat(handOffFailed.getMachineIds()).containsExactly(NEW_MACHINE_ID, OLD_MACHINE_ID))
                .hasCause(engineFailed);
    }

    @Test
    void dispatchAll_aRouteFailsAnotherWay_passedOnAsIsAndTheRoutesAfterItNotAsked() {
        // setup
        ScriptScheduleDeliverySeed forNew = scriptBatchFor(NEW_MACHINE_ID);
        ScriptScheduleDeliverySeed forOld = scriptBatchFor(OLD_MACHINE_ID);
        Set<String> machineIds = Set.of(NEW_MACHINE_ID, OLD_MACHINE_ID);
        IllegalStateException noSink = new IllegalStateException("no sink");
        when(agentVersions.findAll(machineIds)).thenReturn(Map.of(NEW_MACHINE_ID, "1.6.0", OLD_MACHINE_ID, "1.5.0"));
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.6.0")).thenReturn(true);
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(false);
        when(legacy.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(true);
        doThrow(noSink).when(engine).sendAll(anyCollection());

        // execution + verifications
        assertThatThrownBy(() -> router.dispatchAll(List.of(forNew, forOld))).isSameAs(noSink);
        verify(legacy, never()).sendAll(anyCollection());
    }

    @Test
    void dispatchAll_noSeed_nothingReadOrSent() {
        // execution
        List<DeliverySeed> unreachable = router.dispatchAll(List.of());

        // verifications
        assertThat(unreachable).isEmpty();
        verifyNoInteractions(agentVersions, metrics);
        verify(engine, never()).sendAll(anyCollection());
        verify(legacy, never()).sendAll(anyCollection());
    }

    @Test
    void boot_twoRoutesOfOneGenerationOnOneType_refused() {
        // setup
        DeliveryRoute twin = mock(DeliveryRoute.class);
        when(twin.getGeneration()).thenReturn(1);
        when(twin.getTypes()).thenReturn(EnumSet.of(DeliveryType.CLIENT_UNINSTALL));
        when(routes.orderedStream()).thenReturn(Stream.of(legacy, engine, twin));

        // execution + verifications
        assertThatThrownBy(() -> new DeliveryRouter(routes, agentVersions, metrics))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("generation 1")
                .hasMessageContaining("CLIENT_UNINSTALL");
    }

    @Test
    void dispatch_typeWithoutAnyRoute_nothingSent() {
        // setup
        when(routes.orderedStream()).thenReturn(Stream.empty());
        DeliveryRouter emptyRouter = new DeliveryRouter(routes, agentVersions, metrics);
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.of("1.6.0"));

        // execution
        boolean carried = emptyRouter.dispatch(uninstall);

        // verifications
        assertThat(carried).isFalse();
    }

    @Test
    void holdsForOfflineMachine_theReachingRouteAnswers() {
        // setup
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.of("1.6.0"));
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.6.0")).thenReturn(true);
        when(engine.holdsForOfflineMachine(DeliveryType.SCRIPT_SCHEDULE)).thenReturn(true);

        // execution
        boolean held = router.holdsForOfflineMachine(DeliveryType.SCRIPT_SCHEDULE, MACHINE_ID);

        // verifications
        assertThat(held).isTrue();
        verify(legacy, never()).holdsForOfflineMachine(any());
    }

    @Test
    void holdsForOfflineMachine_scriptBatchBelowTheEngine_legacyAnswers() {
        // setup
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.of("1.5.0"));
        when(engine.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(false);
        when(legacy.canReach(DeliveryType.SCRIPT_SCHEDULE, "1.5.0")).thenReturn(true);
        when(legacy.holdsForOfflineMachine(DeliveryType.SCRIPT_SCHEDULE)).thenReturn(false);

        // execution
        boolean held = router.holdsForOfflineMachine(DeliveryType.SCRIPT_SCHEDULE, MACHINE_ID);

        // verifications
        assertThat(held).isFalse();
        verify(engine, never()).holdsForOfflineMachine(any());
    }

    @Test
    void holdsForOfflineMachine_noRouteReachesTheMachine_false() {
        // setup
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        boolean held = router.holdsForOfflineMachine(DeliveryType.CLIENT_UNINSTALL, MACHINE_ID);

        // verifications
        assertThat(held).isFalse();
    }

    @Test
    void reachable_theMachinesWhoseVersionARouteAdmits_oneVersionLookupForAll() {
        // setup
        List<String> asked = List.of("new", "old", "unknown");
        when(agentVersions.findAll(asked)).thenReturn(Map.of("new", "1.6.0", "old", "1.5.0"));
        when(engine.canReach(DeliveryType.CLIENT_FEATURE_FLAGS, "1.6.0")).thenReturn(true);
        when(engine.canReach(DeliveryType.CLIENT_FEATURE_FLAGS, "1.5.0")).thenReturn(false);
        when(engine.canReach(DeliveryType.CLIENT_FEATURE_FLAGS, "")).thenReturn(false);

        // execution
        Set<String> reachable = router.reachable(DeliveryType.CLIENT_FEATURE_FLAGS, asked);

        // verifications
        assertThat(reachable).containsExactly("new");
        verify(agentVersions, never()).find(any());
        verify(metrics, never()).recordUnreachable(any(), any());   // a probe, not a dispatch
    }

    @Test
    void reaches_theRouteAnswersForThatMachinesVersion() {
        // setup
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.of("1.6.0"));
        when(engine.canReach(DeliveryType.CLIENT_FEATURE_FLAGS, "1.6.0")).thenReturn(true);

        // execution
        boolean reaches = router.reaches(DeliveryType.CLIENT_FEATURE_FLAGS, MACHINE_ID);

        // verifications
        assertThat(reaches).isTrue();
        verify(metrics, never()).recordUnreachable(any(), any());
    }

    @Test
    void reaches_versionUnknown_askedWithAnEmptyVersion() {
        // setup
        when(agentVersions.find(MACHINE_ID)).thenReturn(Optional.empty());
        when(engine.canReach(DeliveryType.CLIENT_FEATURE_FLAGS, "")).thenReturn(false);

        // execution
        boolean reaches = router.reaches(DeliveryType.CLIENT_FEATURE_FLAGS, MACHINE_ID);

        // verifications
        assertThat(reaches).isFalse();
    }

    private static ScriptScheduleDeliverySeed scriptBatchFor(String machineId) {
        ScriptScheduleExecutionMessage batch = ScriptScheduleExecutionMessage.builder().executionId("exec-1").build();
        return ScriptScheduleDeliverySeed.skippingOffline(machineId, batch);
    }
}
