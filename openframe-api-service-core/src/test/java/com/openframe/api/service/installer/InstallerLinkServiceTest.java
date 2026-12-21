package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerFileUnavailableException;
import com.openframe.api.exception.InstallerLinkEmailLimitedException;
import com.openframe.api.exception.InstallerLinkEmailUnavailableException;
import com.openframe.api.exception.InstallerNotAvailableException;
import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.core.service.SecretKeyGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerLinkServiceTest {

    private static final String ORGANIZATION_ID = "org-1";
    private static final String USER_ID = "admin-1";
    private static final String MSP_NAME = "Acme IT";
    private static final String TENANT_DOMAIN = "acme.openframe.ai";
    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String LINK = "https://acme.openframe.ai/install/?token=Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String EMAIL = "client@example.com";

    @Mock
    private InstallerOrganizations installerOrganizations;
    @Mock
    private InstallerMspName installerMspName;
    @Mock
    private TenantDomainService tenantDomainService;
    @Mock
    private SecretKeyGenerator secretKeyGenerator;
    @Mock
    private InstallerLinkRateLimiter installerLinkRateLimiter;
    @Mock
    private InstallerLinkMailer installerLinkMailer;
    @Mock
    private InstallCodeService installCodeService;

    @Captor
    private ArgumentCaptor<NewInstallerLink> newLinkCaptor;

    @InjectMocks
    private InstallerLinkService service;

    @Test
    void create_noEmail_returnsTheLinkOnTheTenantHostNotEmailed() {
        // setup
        stubChecksPassed();

        // execution
        InstallerLink link = service.create(ORGANIZATION_ID, null, USER_ID);

        // verifications
        assertThat(link)
                .extracting(InstallerLink::getLink, InstallerLink::isEmailed)
                .containsExactly(LINK, false);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void create_noEmail_storesTheCodeWithoutSendingAnything(String email) {
        // setup
        stubChecksPassed();

        // execution
        service.create(ORGANIZATION_ID, email, USER_ID);

        // verifications
        verify(installCodeService).issueForLink(newLinkCaptor.capture());
        assertThat(newLinkCaptor.getValue())
                .extracting(NewInstallerLink::getOrganizationId, NewInstallerLink::getUserId, NewInstallerLink::getMspName,
                        NewInstallerLink::getToken, NewInstallerLink::getRecipient, NewInstallerLink::isEmailed)
                .containsExactly(ORGANIZATION_ID, USER_ID, MSP_NAME, TOKEN, null, false);
        verifyNoInteractions(installerLinkRateLimiter, installerLinkMailer);
    }

    @Test
    void create_email_returnsTheLinkEmailed() {
        // setup
        stubChecksPassed();

        // execution
        InstallerLink link = service.create(ORGANIZATION_ID, EMAIL, USER_ID);

        // verifications
        assertThat(link)
                .extracting(InstallerLink::getLink, InstallerLink::isEmailed)
                .containsExactly(LINK, true);
    }

    @Test
    void create_email_templateCheckedThenLimitCheckedThenSentThenStored() {
        // setup
        stubChecksPassed();

        // execution
        service.create(ORGANIZATION_ID, EMAIL, USER_ID);

        // verifications
        InOrder order = inOrder(installerLinkMailer, installerLinkRateLimiter, installCodeService);
        order.verify(installerLinkMailer).requireConfigured();
        order.verify(installerLinkRateLimiter).checkEmail();
        order.verify(installerLinkMailer).send(EMAIL, LINK, MSP_NAME);
        order.verify(installCodeService).issueForLink(newLinkCaptor.capture());
        assertThat(newLinkCaptor.getValue())
                .extracting(NewInstallerLink::getOrganizationId, NewInstallerLink::getUserId, NewInstallerLink::getMspName,
                        NewInstallerLink::getToken, NewInstallerLink::getRecipient, NewInstallerLink::isEmailed)
                .containsExactly(ORGANIZATION_ID, USER_ID, MSP_NAME, TOKEN, EMAIL, true);
    }

    @Test
    void create_emailTemplateNotConfigured_throwsUnavailableWithoutCountingTheEmail() {
        // setup
        stubChecksPassed();
        doThrow(new InstallerLinkEmailUnavailableException()).when(installerLinkMailer).requireConfigured();

        // execution
        InstallerLinkEmailUnavailableException ex = assertThrows(InstallerLinkEmailUnavailableException.class,
                () -> service.create(ORGANIZATION_ID, EMAIL, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("The email could not be sent. Copy the link instead.");
        verify(installerLinkMailer, never()).send(EMAIL, LINK, MSP_NAME);
        verifyNoInteractions(installerLinkRateLimiter, installCodeService);
    }

    @Test
    void create_dailyEmailLimitReached_throwsLimitedAndStoresNothing() {
        // setup
        stubChecksPassed();
        doThrow(new InstallerLinkEmailLimitedException()).when(installerLinkRateLimiter).checkEmail();

        // execution
        InstallerLinkEmailLimitedException ex = assertThrows(InstallerLinkEmailLimitedException.class,
                () -> service.create(ORGANIZATION_ID, EMAIL, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Too many installer emails today. Copy the link instead.");
        verify(installerLinkMailer, never()).send(EMAIL, LINK, MSP_NAME);
        verifyNoInteractions(installCodeService);
    }

    @Test
    void create_emailNotSent_throwsUnavailableAndStoresNothing() {
        // setup
        stubChecksPassed();
        doThrow(new InstallerLinkEmailUnavailableException()).when(installerLinkMailer).send(EMAIL, LINK, MSP_NAME);

        // execution
        InstallerLinkEmailUnavailableException ex = assertThrows(InstallerLinkEmailUnavailableException.class,
                () -> service.create(ORGANIZATION_ID, EMAIL, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("The email could not be sent. Copy the link instead.");
        verifyNoInteractions(installCodeService);
    }

    @Test
    void create_organizationUnknownOrDeleted_throwsNotFoundAndCreatesNothing() {
        // setup
        doThrow(new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found"))
                .when(installerOrganizations).requireExisting(ORGANIZATION_ID);

        // execution
        NotFoundException ex = assertThrows(NotFoundException.class,
                () -> service.create(ORGANIZATION_ID, EMAIL, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Organization not found");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_FOUND);
        verifyNoInteractions(installerMspName, secretKeyGenerator, installerLinkMailer, installCodeService);
    }

    @Test
    void create_companyNameNotAllowed_throwsNotAvailableAndCreatesNothing() {
        // setup
        when(installerMspName.requireAllowed()).thenThrow(new InstallerNotAvailableException());

        // execution
        InstallerNotAvailableException ex = assertThrows(InstallerNotAvailableException.class,
                () -> service.create(ORGANIZATION_ID, EMAIL, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Installer files are not available for this account. Contact support.");
        verifyNoInteractions(secretKeyGenerator, installerLinkMailer, installCodeService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "acme.openframe.ai:443", "acme.openframe.ai/x", ".openframe.ai", "acme openframe.ai",
            "evil.example@acme.openframe.ai"})
    void create_tenantDomainNotAHostName_throwsUnavailableAndCreatesNothing(String tenantDomain) {
        // setup
        when(installerMspName.requireAllowed()).thenReturn(MSP_NAME);
        when(tenantDomainService.getTenantDomain()).thenReturn(tenantDomain);

        // execution
        InstallerFileUnavailableException ex = assertThrows(InstallerFileUnavailableException.class,
                () -> service.create(ORGANIZATION_ID, EMAIL, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("The installer file is not available right now. Try again later.");
        verifyNoInteractions(installerLinkMailer, installCodeService);
    }

    private void stubChecksPassed() {
        when(installerMspName.requireAllowed()).thenReturn(MSP_NAME);
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(secretKeyGenerator.generate()).thenReturn(TOKEN);
    }
}
