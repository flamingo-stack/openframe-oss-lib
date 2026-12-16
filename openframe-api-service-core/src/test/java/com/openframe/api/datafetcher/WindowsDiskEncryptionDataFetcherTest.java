package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.datafetcher.mdm.WindowsDiskEncryptionDataFetcher;
import com.openframe.api.dataloader.OrganizationDataLoader;
import com.openframe.api.dto.mdm.DiskEncryptionOrganization;
import com.openframe.api.dto.mdm.UpdateWindowsDiskEncryptionInput;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.service.mdm.DiskEncryptionOrganizations;
import com.openframe.api.service.mdm.WindowsDiskEncryptionService;
import com.openframe.core.exception.UnauthorizedException;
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
    @Mock private DgsDataFetchingEnvironment dfe;
    @Mock private DataLoader<String, Organization> organizationLoader;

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
}
