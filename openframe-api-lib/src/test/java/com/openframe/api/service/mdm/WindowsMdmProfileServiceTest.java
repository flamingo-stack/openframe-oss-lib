package com.openframe.api.service.mdm;

import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.device.mdm.MdmProfileSeverity;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsMdmProfile.PendingAssignment;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.mdm.WindowsMdmProfileStore;
import com.openframe.data.repository.device.mdm.WindowsProfileDeviceStatusRepository;
import com.openframe.data.repository.device.mdm.WindowsProfileDeviceStatusRepository.StatusRepairCandidate;
import com.openframe.data.repository.device.model.MachineOrganizationView;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.organization.OrganizationRepository.OrganizationId;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.FleetMdmClient.WindowsProfileHostStatus;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.PENDING;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFYING;
import static org.assertj.core.api.Assertions.assertThat;
import static com.openframe.api.service.ScopedTestCallers.signInScopedTo;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static java.time.Instant.EPOCH;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.REQUEST_TIMEOUT;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_CONTENT;

class WindowsMdmProfileServiceTest {

    private static final String TENANT = "tenant";
    private static final String CUSTOMER = "customer";
    private static final String TECHNICIAN = "technician";
    private static final String PROFILE_NAME = "Windows / Camera.xml";
    private static final String PROFILE_ID = "profile-id";
    private static final String LEASE = "lease";
    private static final long GENERATION = 13L;
    private static final long RECOVERY_GENERATION = GENERATION + 1;
    private static final List<String> EDITED_CUSTOMERS = List.of("added", CUSTOMER);
    private static final String XML = """
            <Replace><Item><Target><LocURI>./Device/Vendor/MSFT/Policy/Config/Camera/AllowCamera</LocURI></Target>
            <Data>0</Data></Item></Replace>
            """;

    private final WindowsMdmProfileStore store = mock(WindowsMdmProfileStore.class);
    private final WindowsProfileTargetResolver targets = mock(WindowsProfileTargetResolver.class);
    private final FleetMdmClientProvider provider = mock(FleetMdmClientProvider.class);
    private final FleetMdmClient fleet = mock(FleetMdmClient.class);
    private final WindowsProfileDeviceStatusRepository deviceStatuses = mock(WindowsProfileDeviceStatusRepository.class);
    private final WindowsMdmProfileService service = serviceWithTargets(targets);

    @Test
    void selectionIsRequiredBeforeFleetOrStorageCalls() {
        var command = new WindowsMdmProfileService.Create(PROFILE_NAME, XML, List.of(), null, TECHNICIAN);

        assertThatThrownBy(() -> service.create(command)).isInstanceOf(BadRequestException.class);

        verifyNoInteractions(store, targets, provider);
    }

    @Test
    void countsOnlyFleetEnrolledDevicesForEachCustomerInOneRequest() {
        // setup
        var customers = List.of(CUSTOMER, "other-customer", "empty-customer");
        when(targets.hostIdsByCustomer(TENANT, customers)).thenReturn(Map.of(
                CUSTOMER, List.of(19L, 23L), "other-customer", List.of(41L)));
        when(provider.client()).thenReturn(fleet);
        when(fleet.listEnrolledWindowsProfileHostIds(List.of(19L, 23L, 41L))).thenReturn(List.of(23L));

        // execution
        Map<String, Integer> counts = service.customerEnrolledDeviceCounts(customers);

        // verifications
        assertThat(counts).containsExactlyInAnyOrderEntriesOf(
                Map.of(CUSTOMER, 1, "other-customer", 0, "empty-customer", 0));
    }

    @Test
    void createsWithOneCustomerLookupAndPreservesOriginalPayload() {
        // setup
        String machineId = "machine-19";
        long hostId = 19L;
        var organizations = mock(OrganizationRepository.class);
        var machines = mock(MachineRepository.class);
        var connections = mock(ToolConnectionRepository.class);
        var createService = serviceWithTargets(new WindowsProfileTargetResolver(organizations, machines, connections));
        var device = mock(MachineOrganizationView.class);
        when(device.getMachineId()).thenReturn(machineId);
        var connection = new ToolConnection();
        connection.setMachineId(machineId);
        connection.setAgentToolId(Long.toString(hostId));
        when(organizations.findOrganizationIdsOnPrimaryByTenantIdAndOrganizationIdIn(TENANT, List.of(CUSTOMER)))
                .thenReturn(List.of(new OrganizationId(CUSTOMER)));
        when(machines.findByTenantIdAndOrganizationIdInAndOsTypeAndStatusIn(
                TENANT, List.of(CUSTOMER), OsType.WINDOWS, DeviceStatus.CONNECTED)).thenReturn(List.of(device));
        when(connections.findByTenantIdAndMachineIdInAndToolTypeAndStatus(
                TENANT, List.of(machineId), ToolType.FLEET_MDM, ConnectionStatus.CONNECTED))
                .thenReturn(List.of(connection));
        when(store.findTenantFailurePolicy(TENANT)).thenReturn(Optional.empty());
        when(provider.client()).thenReturn(fleet);
        when(fleet.createWindowsProfile(anyString(), eq(PROFILE_NAME), eq(XML), anyList())).thenAnswer(call ->
                new FleetMdmClient.WindowsProfile(call.getArgument(0), PROFILE_NAME, null));
        when(store.activate(eq(TENANT), anyString(), anyString())).thenReturn(true);
        var command = new WindowsMdmProfileService.Create(PROFILE_NAME, XML, List.of(CUSTOMER), null, TECHNICIAN);

        // execution
        WindowsMdmProfile result = createService.create(command);

        // verifications
        assertThat(result.getPayload()).isEqualTo(XML);
        assertThat(result.getAutomaticTicketEnabledAt()).isNull();
        assertThat(result.getOrganizationIds()).containsExactly(CUSTOMER);
        verify(organizations).findOrganizationIdsOnPrimaryByTenantIdAndOrganizationIdIn(TENANT, List.of(CUSTOMER));
        verify(fleet).createWindowsProfile(result.getId(), PROFILE_NAME, XML, List.of(hostId));
    }

    @Test
    void rejectsUnknownCustomerBeforeLookingUpDevicesOrCreatingProfile() {
        // setup
        var organizations = mock(OrganizationRepository.class);
        var machines = mock(MachineRepository.class);
        var connections = mock(ToolConnectionRepository.class);
        var createService = serviceWithTargets(new WindowsProfileTargetResolver(organizations, machines, connections));
        when(organizations.findOrganizationIdsOnPrimaryByTenantIdAndOrganizationIdIn(TENANT, EDITED_CUSTOMERS))
                .thenReturn(List.of(new OrganizationId(CUSTOMER)));
        var command = new WindowsMdmProfileService.Create(PROFILE_NAME, XML, EDITED_CUSTOMERS, null, TECHNICIAN);

        // execution and verifications
        assertThatThrownBy(() -> createService.create(command)).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(machines, connections, store, provider);
    }

    @Test
    void fleetRefusalDiscardsTheReservedProfile() {
        when(store.findTenantFailurePolicy(TENANT)).thenReturn(Optional.empty());
        when(targets.requireCustomersAndFindHostIds(TENANT, List.of(CUSTOMER))).thenReturn(List.of());
        when(provider.client()).thenReturn(fleet);
        when(fleet.createWindowsProfile(anyString(), any(), any(), anyList()))
                .thenThrow(new FleetMdmApiException("Unsupported setting", UNPROCESSABLE_CONTENT.value(), "", "Unsupported setting"));
        var command = new WindowsMdmProfileService.Create(PROFILE_NAME, XML, List.of(CUSTOMER), null, TECHNICIAN);

        assertThatThrownBy(() -> service.create(command)).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Unsupported setting");

        verify(store).discard(eq(TENANT), anyString(), anyString());
    }

    @Test
    void reconciliationFinishesScopeUpdateAfterUncertainFleetResponse() {
        WindowsMdmProfile profile = prepareAssignmentUpdate();
        FleetMdmApiException timeout = new FleetMdmApiException("Timed out", REQUEST_TIMEOUT.value(), "", "Timed out");
        doThrow(timeout).when(fleet).replaceWindowsProfileHosts(PROFILE_ID, List.of(19L, 23L), GENERATION);

        assertThatThrownBy(() -> service.update(PROFILE_ID, EDITED_CUSTOMERS, null)).isSameAs(timeout);

        var issued = ArgumentCaptor.forClass(PendingAssignment.class);
        var order = inOrder(store, fleet);
        order.verify(store).stageAssignment(eq(TENANT), eq(PROFILE_ID), eq(LEASE), issued.capture());
        order.verify(fleet).replaceWindowsProfileHosts(PROFILE_ID, List.of(19L, 23L), GENERATION);
        verify(store, never()).commitAssignment(eq(TENANT), eq(PROFILE_ID), eq(LEASE), any());
        verify(store, never()).discardAssignment(TENANT, PROFILE_ID, LEASE);
        assertThat(profile.getOrganizationIds()).containsExactly(CUSTOMER);

        PendingAssignment pending = issued.getValue();
        profile.setPendingAssignment(pending);
        profile.setAssignmentGeneration(RECOVERY_GENERATION);
        when(store.forReconciliation(TENANT)).thenReturn(List.of(profile));
        when(store.commitAssignment(TENANT, PROFILE_ID, LEASE, pending)).thenReturn(Optional.of(WindowsMdmProfile.builder()
                .organizationIds(EDITED_CUSTOMERS).build()));

        service.reconcile();

        order.verify(fleet).replaceWindowsProfileHosts(PROFILE_ID, List.of(19L, 23L), RECOVERY_GENERATION);
        order.verify(store).commitAssignment(TENANT, PROFILE_ID, LEASE, pending);
    }

    @Test
    void reconcile_deletePreviouslyTimedOut_keepsRecoveryPendingDuringAuthFailure() {
        // setup
        var deleting = leasedProfile(List.of(CUSTOMER), WindowsMdmProfile.State.DELETING);
        when(store.forReconciliation(TENANT)).thenReturn(List.of(deleting));
        when(provider.client()).thenReturn(fleet);
        doThrow(new FleetMdmApiException("Unauthenticated", UNAUTHORIZED.value(), "", "Unauthenticated"),
                new FleetMdmApiException("Already deleted", NOT_FOUND.value(), "", "Already deleted"))
                .when(fleet).deleteWindowsProfile(PROFILE_ID);

        // execution
        var rejected = service.reconcile();
        var recovered = service.reconcile();

        // verifications
        verify(store, never()).restore(TENANT, PROFILE_ID, LEASE);
        verify(store).discard(TENANT, PROFILE_ID, LEASE);
        assertThat(rejected).isEqualTo(new WindowsMdmProfileService.ReconciliationResult(1, 0, List.of(PROFILE_ID)));
        assertThat(recovered).isEqualTo(new WindowsMdmProfileService.ReconciliationResult(1, 0, List.of()));
    }

    @Test
    void reconcile_assignmentPreviouslyTimedOut_preservesPendingOnAuthFailure() {
        // setup
        var active = prepareAssignmentUpdate();
        active.setPendingAssignment(new PendingAssignment(EDITED_CUSTOMERS, null, EPOCH));
        when(store.forReconciliation(TENANT)).thenReturn(List.of(active));
        doThrow(new FleetMdmApiException("Unauthenticated", UNAUTHORIZED.value(), "", "Unauthenticated"))
                .when(fleet).replaceWindowsProfileHosts(PROFILE_ID, List.of(19L, 23L), GENERATION);

        // execution
        service.reconcile();

        // verifications
        verify(store, never()).discardAssignment(TENANT, PROFILE_ID, LEASE);
        verify(store, never()).commitAssignment(eq(TENANT), eq(PROFILE_ID), eq(LEASE), any());
    }

    @Test
    void reconcile_assignedDeviceWithMissingInstallRow_readsPendingFromFleet() {
        // setup
        WindowsMdmProfile active = leasedProfile(List.of(CUSTOMER));
        when(store.forReconciliation(TENANT)).thenReturn(List.of(active));
        when(targets.hostIds(TENANT, List.of(CUSTOMER))).thenReturn(List.of(19L, 23L, 40L));
        when(provider.client()).thenReturn(fleet);
        when(deviceStatuses.findByTenantIdAndProfileUuidAndRemovedFalseAndStatusIn(TENANT, PROFILE_ID,
                List.of(VERIFYING, VERIFIED, FAILED)))
                .thenReturn(List.of(repairCandidate(19L), repairCandidate(23L), repairCandidate(40L)));
        when(fleet.getWindowsProfileStatuses(PROFILE_ID)).thenReturn(List.of(
                new WindowsProfileHostStatus(19L, "host-19", "pending", null),
                new WindowsProfileHostStatus(40L, "host-40", "pending", null),
                new WindowsProfileHostStatus(40L, "host-40", "failed", "Rejected")));

        // execution
        WindowsMdmProfileService.ReconciliationResult result = service.reconcile();

        // verifications
        InOrder order = inOrder(fleet, store, deviceStatuses);
        order.verify(fleet).replaceWindowsProfileHosts(PROFILE_ID, List.of(19L, 23L, 40L), GENERATION);
        order.verify(deviceStatuses).findByTenantIdAndProfileUuidAndRemovedFalseAndStatusIn(TENANT, PROFILE_ID,
                List.of(VERIFYING, VERIFIED, FAILED));
        order.verify(fleet).getWindowsProfileStatuses(PROFILE_ID);
        order.verify(deviceStatuses).updateStatusAndClearDetailIfUnchanged("projection-19", TENANT, PROFILE_ID, 8L, PENDING);
        order.verify(store).release(TENANT, PROFILE_ID, LEASE);
        verify(deviceStatuses, never()).updateStatusAndClearDetailIfUnchanged("projection-23", TENANT, PROFILE_ID, 8L, PENDING);
        verify(deviceStatuses, never()).updateStatusAndClearDetailIfUnchanged("projection-40", TENANT, PROFILE_ID, 8L, PENDING);
        assertThat(result).isEqualTo(new WindowsMdmProfileService.ReconciliationResult(1, 0, List.of()));
    }

    @Test
    void reconcile_creationMissingInFleet_retriesTheReservedProfileId() {
        // setup
        var creating = leasedProfile(List.of(CUSTOMER), WindowsMdmProfile.State.CREATING);
        when(store.forReconciliation(TENANT)).thenReturn(List.of(creating));
        when(provider.client()).thenReturn(fleet);
        when(targets.hostIds(TENANT, List.of(CUSTOMER))).thenReturn(List.of(19L));
        when(fleet.getWindowsProfile(PROFILE_ID))
                .thenThrow(new FleetMdmApiException("Not found", NOT_FOUND.value(), "", "Not found"));
        when(fleet.createWindowsProfile(PROFILE_ID, PROFILE_NAME, XML, List.of(19L)))
                .thenReturn(new FleetMdmClient.WindowsProfile(PROFILE_ID, PROFILE_NAME, null));
        when(store.activate(TENANT, PROFILE_ID, LEASE)).thenReturn(true);

        // execution
        service.reconcile();

        // verifications
        verify(fleet).createWindowsProfile(PROFILE_ID, PROFILE_NAME, XML, List.of(19L));
        verify(store).activate(TENANT, PROFILE_ID, LEASE);
        verify(store, never()).discard(TENANT, PROFILE_ID, LEASE);
    }

    @Test
    void reconcile_creationAppearsAfterRead_adoptsTheExactProfileAfterConflict() {
        // setup
        var creating = leasedProfile(List.of(CUSTOMER), WindowsMdmProfile.State.CREATING);
        when(store.forReconciliation(TENANT)).thenReturn(List.of(creating));
        when(provider.client()).thenReturn(fleet);
        when(targets.hostIds(TENANT, List.of(CUSTOMER))).thenReturn(List.of(19L));
        when(fleet.getWindowsProfile(PROFILE_ID))
                .thenThrow(new FleetMdmApiException("Not found", NOT_FOUND.value(), "", "Not found"))
                .thenReturn(new FleetMdmClient.WindowsProfile(PROFILE_ID, PROFILE_NAME, XML));
        when(fleet.createWindowsProfile(PROFILE_ID, PROFILE_NAME, XML, List.of(19L)))
                .thenThrow(new FleetMdmApiException("Exists", CONFLICT.value(), "", "Exists"));
        when(store.activate(TENANT, PROFILE_ID, LEASE)).thenReturn(true);

        // execution
        service.reconcile();

        // verifications
        var order = inOrder(fleet, store);
        order.verify(fleet).getWindowsProfile(PROFILE_ID);
        order.verify(fleet).createWindowsProfile(PROFILE_ID, PROFILE_NAME, XML, List.of(19L));
        order.verify(fleet).getWindowsProfile(PROFILE_ID);
        order.verify(store).activate(TENANT, PROFILE_ID, LEASE);
    }

    @Test
    void reconcile_reservedFleetProfileHasDifferentSettings_leavesItPending() {
        // setup
        var creating = leasedProfile(List.of(CUSTOMER), WindowsMdmProfile.State.CREATING);
        when(store.forReconciliation(TENANT)).thenReturn(List.of(creating));
        when(provider.client()).thenReturn(fleet);
        when(fleet.getWindowsProfile(PROFILE_ID))
                .thenReturn(new FleetMdmClient.WindowsProfile(PROFILE_ID, PROFILE_NAME, "<Replace/>"));

        // execution
        var result = service.reconcile();

        // verifications
        assertThat(result.failedProfileIds()).containsExactly(PROFILE_ID);
        verify(fleet, never()).replaceWindowsProfileHosts(eq(PROFILE_ID), anyList(), eq(GENERATION));
        verify(store, never()).activate(TENANT, PROFILE_ID, LEASE);
    }

    @Test
    void scopeUpdateReturnsTheCommittedRuleWhenBulkDefaultsSupersedeTheRequest() {
        prepareAssignmentUpdate();
        var requested = new MdmProfileIncidentRule(true, MdmProfileSeverity.HIGH, true, "triage", null);
        var saved = WindowsMdmProfile.builder().id(PROFILE_ID).tenantId(TENANT).organizationIds(EDITED_CUSTOMERS)
                .incidentRule(MdmProfileIncidentRule.DEFAULT).build();
        when(store.commitAssignment(eq(TENANT), eq(PROFILE_ID), eq(LEASE), any())).thenReturn(Optional.of(saved));

        WindowsMdmProfile updated = service.update(PROFILE_ID, EDITED_CUSTOMERS, requested);

        assertThat(updated.getOrganizationIds()).containsExactlyElementsOf(EDITED_CUSTOMERS);
        assertThat(updated.getIncidentRule()).isEqualTo(MdmProfileIncidentRule.DEFAULT);
    }

    @Test
    void definitiveFleetRefusalDiscardsPendingAssignmentWithoutChangingSavedScope() {
        WindowsMdmProfile profile = prepareAssignmentUpdate();
        doThrow(new FleetMdmApiException("Invalid hosts", UNPROCESSABLE_CONTENT.value(), "", "Invalid hosts"))
                .when(fleet).replaceWindowsProfileHosts(PROFILE_ID, List.of(19L, 23L), GENERATION);

        assertThatThrownBy(() -> service.update(PROFILE_ID, EDITED_CUSTOMERS, null))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("Invalid hosts");

        verify(store).discardAssignment(TENANT, PROFILE_ID, LEASE);
        verify(store, never()).commitAssignment(eq(TENANT), eq(PROFILE_ID), eq(LEASE), any());
        assertThat(profile.getOrganizationIds()).containsExactly(CUSTOMER);
    }

    @Test
    void updateApprovedAssignment_customerAddedWhileWaiting_rejectsBeforeChangingAnyAssignment() {
        // setup
        leasedProfile(List.of(CUSTOMER, "added-by-colleague"));

        // execution
        var failure = assertThatThrownBy(() -> service.updateApprovedAssignment(PROFILE_ID, EDITED_CUSTOMERS,
                List.of(CUSTOMER)));

        // verifications
        failure.isInstanceOf(ConflictException.class).hasMessageContaining("Request a new approval");
        verify(store).release(TENANT, PROFILE_ID, LEASE);
        verify(store, never()).stageAssignment(eq(TENANT), eq(PROFILE_ID), eq(LEASE), any());
        verifyNoInteractions(provider, fleet);
    }

    @Test
    void deleteApprovedProfile_customerAddedWhileWaiting_rejectsBeforeRemovingTheProfile() {
        // setup
        leasedProfile(List.of(CUSTOMER, "added-by-colleague"));

        // execution
        var failure = assertThatThrownBy(() -> service.deleteApprovedProfile(PROFILE_ID, List.of(CUSTOMER)));

        // verifications
        failure.isInstanceOf(ConflictException.class).hasMessageContaining("Request a new approval");
        verify(store).release(TENANT, PROFILE_ID, LEASE);
        verify(store, never()).startDelete(TENANT, PROFILE_ID, LEASE);
        verifyNoInteractions(provider, fleet);
    }

    @Test
    void updateApprovedAssignment_sameCustomersInAnotherOrder_appliesApprovedChange() {
        // setup
        prepareAssignmentUpdate().setOrganizationIds(List.of(CUSTOMER, "kept"));
        var saved = WindowsMdmProfile.builder().id(PROFILE_ID).organizationIds(EDITED_CUSTOMERS).build();
        when(store.commitAssignment(eq(TENANT), eq(PROFILE_ID), eq(LEASE), any())).thenReturn(Optional.of(saved));

        // execution
        WindowsMdmProfile updated = service.updateApprovedAssignment(PROFILE_ID, EDITED_CUSTOMERS,
                List.of("kept", CUSTOMER));

        // verifications
        assertThat(updated.getOrganizationIds()).containsExactlyElementsOf(EDITED_CUSTOMERS);
        verify(fleet).replaceWindowsProfileHosts(PROFILE_ID, List.of(19L, 23L), GENERATION);
    }

    @Test
    void deleteApprovedProfile_sameCustomers_removesTheProfile() {
        // setup
        leasedProfile(List.of(CUSTOMER));
        when(store.startDelete(TENANT, PROFILE_ID, LEASE)).thenReturn(true);
        when(provider.client()).thenReturn(fleet);

        // execution
        String deletedProfile = service.deleteApprovedProfile(PROFILE_ID, List.of(CUSTOMER));

        // verifications
        assertThat(deletedProfile).isEqualTo(PROFILE_ID);
        var order = inOrder(store, fleet);
        order.verify(store).startDelete(TENANT, PROFILE_ID, LEASE);
        order.verify(fleet).deleteWindowsProfile(PROFILE_ID);
        order.verify(store).discard(TENANT, PROFILE_ID, LEASE);
    }

    @Test
    void deleteApprovedProfile_preExistingApprovalWithoutScope_requiresNewApproval() {
        // execution
        var failure = assertThatThrownBy(() -> service.deleteApprovedProfile(PROFILE_ID, null));

        // verifications
        failure.isInstanceOf(ConflictException.class).hasMessageContaining("Request a new approval");
        verifyNoInteractions(store, provider, fleet);
    }

    private WindowsMdmProfileService serviceWithTargets(WindowsProfileTargetResolver resolver) {
        return new WindowsMdmProfileService(store, resolver, provider, () -> TENANT,
                new WindowsProfilePayloadValidator(), mock(WindowsProfileTicketRuleValidator.class),
                new WindowsMdmProfileReservationMapperImpl(), deviceStatuses);
    }

    private StatusRepairCandidate repairCandidate(long hostId) {
        return new StatusRepairCandidate("projection-" + hostId, hostId, 8L);
    }

    private WindowsMdmProfile prepareAssignmentUpdate() {
        var profile = leasedProfile(List.of(CUSTOMER));
        when(store.stageAssignment(eq(TENANT), eq(PROFILE_ID), eq(LEASE), any())).thenReturn(true);
        when(targets.hostIds(TENANT, EDITED_CUSTOMERS)).thenReturn(List.of(19L, 23L));
        when(provider.client()).thenReturn(fleet);
        return profile;
    }

    private WindowsMdmProfile leasedProfile(List<String> customers) {
        return leasedProfile(customers, WindowsMdmProfile.State.ACTIVE);
    }

    private WindowsMdmProfile leasedProfile(List<String> customers, WindowsMdmProfile.State state) {
        var profile = WindowsMdmProfile.builder().id(PROFILE_ID).tenantId(TENANT).leaseOwner(LEASE)
                .state(state).assignmentGeneration(GENERATION).name(PROFILE_NAME).payload(XML).organizationIds(customers).build();
        when(store.acquire(eq(TENANT), eq(PROFILE_ID), eq(state), anyString(), any(), any()))
                .thenReturn(Optional.of(profile));
        return profile;
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void updateDefaults_personLimitedToSomeCustomers_refusedAndNothingStored() {
        signInScopedTo(CUSTOMER);
        var requested = new MdmProfileIncidentRule(true, MdmProfileSeverity.HIGH, true, "triage", null);

        assertThatThrownBy(() -> service.updateDefaults(requested, true))
                .isExactlyInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(store);
    }

    @Test
    void updateDefaults_callerWithEveryCustomer_storedAsBefore() {
        var requested = new MdmProfileIncidentRule(false, MdmProfileSeverity.HIGH, false, null, null);

        assertThat(service.updateDefaults(requested, false)).isEqualTo(requested);
        verify(store).saveTenantFailurePolicy(TENANT, requested);
    }
}
