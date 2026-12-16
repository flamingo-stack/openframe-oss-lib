package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.datafetcher.mdm.WindowsDiskEncryptionDataFetcher;
import com.openframe.api.dataloader.OrganizationDataLoader;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.mdm.DiskEncryptionDeviceConnection;
import com.openframe.api.dto.mdm.DiskEncryptionDevicePage;
import com.openframe.api.dto.mdm.DiskEncryptionDevicePage.Entry;
import com.openframe.api.dto.mdm.DiskEncryptionDeviceStatus;
import com.openframe.api.dto.mdm.DiskEncryptionOrganization;
import com.openframe.api.dto.mdm.UpdateWindowsDiskEncryptionInput;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.service.mdm.DiskEncryptionOrganizations;
import com.openframe.api.service.mdm.WindowsDiskEncryptionDevices;
import com.openframe.api.service.mdm.WindowsDiskEncryptionService;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.organization.Organization;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.dataloader.DataLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WindowsDiskEncryptionDataFetcherTest {

    private static final String USER_ID = "user-1";
    private static final String ORGANIZATION_ID = "org-northwind";

    @Mock private WindowsDiskEncryptionService windowsDiskEncryptionService;
    @Mock private DiskEncryptionOrganizations diskEncryptionOrganizations;
    @Mock private WindowsDiskEncryptionDevices windowsDiskEncryptionDevices;
    @Mock private DgsDataFetchingEnvironment dfe;
    @Mock private DataLoader<String, Organization> organizationLoader;
    @Mock private DataLoader<String, Machine> machineLoader;

    @InjectMocks
    private WindowsDiskEncryptionDataFetcher dataFetcher;

    @Test
    void windowsDiskEncryption_returnsTheSettings() {
        // setup
        WindowsDiskEncryption settings = WindowsDiskEncryption.builder().organizationIds(List.of()).build();
        when(windowsDiskEncryptionService.getWindowsDiskEncryption()).thenReturn(settings);

        // execution / verifications
        assertThat(dataFetcher.windowsDiskEncryption()).isSameAs(settings);
    }

    @Test
    void updateWindowsDiskEncryption_passesTheOrganizationsAndUser() {
        // setup
        WindowsDiskEncryption settings = WindowsDiskEncryption.builder().organizationIds(List.of(ORGANIZATION_ID)).build();
        AuthPrincipal technician = AuthPrincipal.builder().id(USER_ID).actorType(ActorType.ADMIN).build();
        when(windowsDiskEncryptionService.updateWindowsDiskEncryption(List.of(ORGANIZATION_ID), USER_ID)).thenReturn(settings);

        // execution
        WindowsDiskEncryption result = dataFetcher.updateWindowsDiskEncryption(
                new UpdateWindowsDiskEncryptionInput(List.of(ORGANIZATION_ID)), technician);

        // verifications
        assertThat(result).isSameAs(settings);
    }

    @Test
    void updateWindowsDiskEncryption_agent_rejected() {
        // setup
        AuthPrincipal agent = AuthPrincipal.builder().id("machine-2").actorType(ActorType.AGENT).build();

        // execution / verifications
        assertThatThrownBy(() -> dataFetcher.updateWindowsDiskEncryption(
                new UpdateWindowsDiskEncryptionInput(List.of(ORGANIZATION_ID)), agent))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(windowsDiskEncryptionService);
    }

    @Test
    void windowsDiskEncryptionDevices_pageBecomesAConnectionWithItsCursors() {
        // setup
        AuthPrincipal technician = AuthPrincipal.builder().id(USER_ID).actorType(ActorType.ADMIN).build();
        DiskEncryptionDeviceStatus failed = DiskEncryptionDeviceStatus.builder().state(DiskEncryptionState.FAILED).build();
        DiskEncryptionDeviceStatus pending = DiskEncryptionDeviceStatus.builder().state(DiskEncryptionState.PENDING).build();
        DiskEncryptionDevicePage page = DiskEncryptionDevicePage.builder()
                .entries(List.of(new Entry(failed, "cursor-1"), new Entry(pending, "cursor-2")))
                .hasNextPage(true)
                .hasPreviousPage(false)
                .filteredCount(7)
                .build();
        List<DiskEncryptionState> states = List.of(DiskEncryptionState.FAILED, DiskEncryptionState.PENDING);
        when(windowsDiskEncryptionDevices.page(List.of(ORGANIZATION_ID), states, 2, null)).thenReturn(page);

        // execution
        DiskEncryptionDeviceConnection result = dataFetcher.windowsDiskEncryptionDevices(
                List.of(ORGANIZATION_ID), states, 2, null, technician);

        // verifications
        assertThat(result.getEdges()).extracting(GenericEdge::getNode).containsExactly(failed, pending);
        assertThat(result.getEdges()).extracting(GenericEdge::getCursor).containsExactly("cursor-1", "cursor-2");
        assertThat(result.getPageInfo().isHasNextPage()).isTrue();
        assertThat(result.getPageInfo().isHasPreviousPage()).isFalse();
        assertThat(result.getPageInfo().getStartCursor()).isEqualTo("cursor-1");
        assertThat(result.getPageInfo().getEndCursor()).isEqualTo("cursor-2");
        assertThat(result.getFilteredCount()).isEqualTo(7);
    }

    @Test
    void windowsDiskEncryptionDevices_emptyPage_noCursors() {
        // setup
        AuthPrincipal technician = AuthPrincipal.builder().id(USER_ID).actorType(ActorType.ADMIN).build();
        DiskEncryptionDevicePage page = DiskEncryptionDevicePage.builder().entries(List.of()).build();
        when(windowsDiskEncryptionDevices.page(null, null, null, null)).thenReturn(page);

        // execution
        DiskEncryptionDeviceConnection result = dataFetcher.windowsDiskEncryptionDevices(null, null, null, null, technician);

        // verifications
        assertThat(result.getEdges()).isEmpty();
        assertThat(result.getPageInfo().getStartCursor()).isNull();
        assertThat(result.getPageInfo().getEndCursor()).isNull();
        assertThat(result.getFilteredCount()).isZero();
    }

    @Test
    void windowsDiskEncryptionDevices_agent_rejected() {
        // setup
        AuthPrincipal agent = AuthPrincipal.builder().id("machine-2").actorType(ActorType.AGENT).build();

        // execution / verifications
        assertThatThrownBy(() -> dataFetcher.windowsDiskEncryptionDevices(null, null, null, null, agent))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(windowsDiskEncryptionDevices);
    }

    @Test
    void organizations_passesTheRequiredOrganizationsToTheService() {
        // setup
        List<String> organizationIds = List.of(ORGANIZATION_ID);
        List<DiskEncryptionOrganization> organizations = List.of(DiskEncryptionOrganization.builder()
                .organizationId(ORGANIZATION_ID).required(true).build());
        when(dfe.getSource()).thenReturn(WindowsDiskEncryption.builder().organizationIds(organizationIds).build());
        when(diskEncryptionOrganizations.list(organizationIds)).thenReturn(organizations);

        // execution
        List<DiskEncryptionOrganization> result = dataFetcher.organizations(dfe);

        // verifications
        assertThat(result).isSameAs(organizations);
    }

    @Test
    void organization_loadsTheOrganizationById() {
        // setup
        Organization organization = new Organization();
        when(dfe.getSource()).thenReturn(DiskEncryptionOrganization.builder().organizationId(ORGANIZATION_ID).build());
        when(dfe.<String, Organization>getDataLoader(OrganizationDataLoader.NAME)).thenReturn(organizationLoader);
        when(organizationLoader.load(ORGANIZATION_ID)).thenReturn(CompletableFuture.completedFuture(organization));

        // execution
        Organization result = dataFetcher.organization(dfe).join();

        // verifications
        assertThat(result).isSameAs(organization);
    }

    @Test
    void machine_loadsThePcByItsMachineId() {
        // setup
        Machine machine = new Machine();
        when(dfe.getSource()).thenReturn(DiskEncryptionDeviceStatus.builder().machineId("pc-1").build());
        when(dfe.<String, Machine>getDataLoader("machineDataLoader")).thenReturn(machineLoader);
        when(machineLoader.load("pc-1")).thenReturn(CompletableFuture.completedFuture(machine));

        // execution
        Machine result = dataFetcher.machine(dfe).join();

        // verifications
        assertThat(result).isSameAs(machine);
    }
}
