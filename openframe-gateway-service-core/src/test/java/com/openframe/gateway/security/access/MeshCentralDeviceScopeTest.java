package com.openframe.gateway.security.access;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.reactive.repository.device.ReactiveMachineRepository;
import com.openframe.data.reactive.repository.tool.ReactiveToolConnectionRepository;
import com.openframe.security.access.CustomerScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Node id to device to customer, with and without tenant routing. */
class MeshCentralDeviceScopeTest {

    private static final String NODE = "node//abc123XYZ$@";
    private static final String TENANT = "tenant-1";
    private static final CustomerScope ORG_A = CustomerScope.of(Set.of("org-a"));

    private final ReactiveToolConnectionRepository connections = mock(ReactiveToolConnectionRepository.class);
    private final ReactiveMachineRepository machines = mock(ReactiveMachineRepository.class);
    private final MeshCentralDeviceScope single = new MeshCentralDeviceScope(connections, machines, false);
    private final MeshCentralDeviceScope shared = new MeshCentralDeviceScope(connections, machines, true);

    @Test
    void everyCustomer_isInsideWithoutALookup() {
        assertThat(single.includes(CustomerScope.allCustomers(), null, "not even a node id").block()).isTrue();

        verifyNoInteractions(connections, machines);
    }

    @Test
    void aDeviceOfAnIncludedCustomer_isInside() {
        when(connections.findByToolTypeAndAgentToolId(ToolType.MESHCENTRAL, NODE)).thenReturn(Flux.just(connection("m-1")));
        when(machines.findByMachineId("m-1")).thenReturn(Mono.just(machine("org-a")));

        assertThat(single.includes(ORG_A, null, NODE).block()).isTrue();
    }

    @Test
    void aDeviceOfAnotherCustomer_isOutside() {
        when(connections.findByToolTypeAndAgentToolId(ToolType.MESHCENTRAL, NODE)).thenReturn(Flux.just(connection("m-1")));
        when(machines.findByMachineId("m-1")).thenReturn(Mono.just(machine("org-b")));

        assertThat(single.includes(ORG_A, null, NODE).block()).isFalse();
    }

    @Test
    void aDeviceWithoutACustomer_isOutside() {
        when(connections.findByToolTypeAndAgentToolId(ToolType.MESHCENTRAL, NODE)).thenReturn(Flux.just(connection("m-1")));
        when(machines.findByMachineId("m-1")).thenReturn(Mono.just(machine(null)));

        assertThat(single.includes(ORG_A, null, NODE).block()).isFalse();
    }

    @Test
    void anUnknownNodeOrMachine_isOutside() {
        when(connections.findByToolTypeAndAgentToolId(ToolType.MESHCENTRAL, NODE)).thenReturn(Flux.empty());
        assertThat(single.includes(ORG_A, null, NODE).block()).isFalse();

        when(connections.findByToolTypeAndAgentToolId(ToolType.MESHCENTRAL, NODE)).thenReturn(Flux.just(connection("m-1")));
        when(machines.findByMachineId("m-1")).thenReturn(Mono.empty());
        assertThat(single.includes(ORG_A, null, NODE).block()).isFalse();
    }

    /** One node id on two devices (a stale record): inside only when both are. */
    @Test
    void aNodeOnTwoDevices_isInsideOnlyWhenEveryOneIs() {
        when(connections.findByToolTypeAndAgentToolId(ToolType.MESHCENTRAL, NODE))
                .thenReturn(Flux.just(connection("m-1"), connection("m-2")));
        when(machines.findByMachineId("m-1")).thenReturn(Mono.just(machine("org-a")));
        when(machines.findByMachineId("m-2")).thenReturn(Mono.just(machine("org-b")));

        assertThat(single.includes(ORG_A, null, NODE).block()).isFalse();
    }

    /** A short id MeshCentral would complete with its own domain, and other shapes, are never looked up. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"abc123XYZ", "node/abc123XYZ", "node//", "node/a/b/c", "mesh//abc123XYZ", "Node//abc123XYZ",
            "node//a", " node//abc123XYZ"})
    void aStringThatIsNoFullNodeId_isOutsideWithoutALookup(String nodeId) {
        assertThat(single.includes(ORG_A, null, nodeId).block()).isFalse();

        verifyNoInteractions(connections, machines);
    }

    @Test
    void withTenantRouting_theLookupIsTheTenantsOwn() {
        when(connections.findByTenantIdAndToolTypeAndAgentToolIdInOrderByConnectedAtDesc(TENANT, ToolType.MESHCENTRAL,
                List.of("node/t1/abc123XYZ")))
                .thenReturn(Flux.just(connection("m-1")));
        when(machines.findByTenantIdAndMachineId(TENANT, "m-1")).thenReturn(Mono.just(machine("org-a")));

        assertThat(shared.includes(ORG_A, TENANT, "node/t1/abc123XYZ").block()).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void withTenantRouting_noTenant_isOutsideWithoutALookup(String tenantId) {
        assertThat(shared.includes(ORG_A, tenantId, NODE).block()).isFalse();

        verifyNoInteractions(connections, machines);
    }

    @Test
    void aFailingStore_errors() {
        when(connections.findByToolTypeAndAgentToolId(any(), any())).thenReturn(Flux.error(new IllegalStateException("down")));

        StepVerifier.create(single.includes(ORG_A, null, NODE)).expectError(IllegalStateException.class).verify();
    }

    private static ToolConnection connection(String machineId) {
        ToolConnection connection = new ToolConnection();
        connection.setMachineId(machineId);
        connection.setToolType(ToolType.MESHCENTRAL);
        connection.setAgentToolId(NODE);
        return connection;
    }

    private static Machine machine(String organizationId) {
        Machine machine = new Machine();
        machine.setOrganizationId(organizationId);
        return machine;
    }
}
