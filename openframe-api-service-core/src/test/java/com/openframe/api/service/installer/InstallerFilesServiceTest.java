package com.openframe.api.service.installer;

import com.openframe.audit.Audited;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.repository.installer.InstallCodeRepository;
import com.openframe.data.service.OrganizationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Method;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerFilesServiceTest {

    private static final String ORGANIZATION_ID = "org-1";

    @Mock
    private OrganizationService organizationService;
    @Mock
    private InstallCodeRepository installCodeRepository;

    @Captor
    private ArgumentCaptor<Instant> instantCaptor;

    @InjectMocks
    private InstallerFilesService service;

    @Test
    void revokeAll_knownOrganization_returnsHowManyWereRevoked() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));
        when(installCodeRepository.revokeAll(eq(ORGANIZATION_ID), any(Instant.class))).thenReturn(3L);

        // execution
        long revoked = service.revokeAll(ORGANIZATION_ID);

        // verifications
        assertThat(revoked).isEqualTo(3L);
    }

    @Test
    void revokeAll_knownOrganization_revokedAtTheCurrentTime() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));
        when(installCodeRepository.revokeAll(eq(ORGANIZATION_ID), any(Instant.class))).thenReturn(0L);

        // execution
        service.revokeAll(ORGANIZATION_ID);

        // verifications
        verify(installCodeRepository).revokeAll(eq(ORGANIZATION_ID), instantCaptor.capture());
        assertThat(instantCaptor.getValue()).isCloseTo(Instant.now(), within(5, ChronoUnit.SECONDS));
    }

    @Test
    void revokeAll_organizationUnknownOrDeleted_throwsNotFoundAndRevokesNothing() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution
        NotFoundException ex = assertThrows(NotFoundException.class, () -> service.revokeAll(ORGANIZATION_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Organization not found");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_FOUND);
        verifyNoInteractions(installCodeRepository);
    }

    @Test
    void countActive_knownOrganization_returnsTheCountOfItsCodesNotRevoked() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));
        when(installCodeRepository.countActive(ORGANIZATION_ID)).thenReturn(4L);

        // execution
        long count = service.countActive(ORGANIZATION_ID);

        // verifications
        assertThat(count).isEqualTo(4L);
    }

    @Test
    void countActive_organizationUnknownOrDeleted_throwsNotFound() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution
        NotFoundException ex = assertThrows(NotFoundException.class, () -> service.countActive(ORGANIZATION_ID));

        // verifications
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_FOUND);
        verifyNoInteractions(installCodeRepository);
    }

    @Test
    void revokeAll_audit_recordedOnTheOrganizationEvenWhenNothingWasLeftToRevoke() throws NoSuchMethodException {
        // setup
        Method revokeAll = InstallerFilesService.class.getMethod("revokeAll", String.class);

        // execution
        Audited audited = revokeAll.getAnnotation(Audited.class);

        // verifications
        assertThat(audited)
                .extracting(Audited::action, Audited::targetId, Audited::organizationId, Audited::compare,
                        Audited::storeIfUnchanged)
                .containsExactly(AuditAction.INSTALL_FILE_REVOKE_ALL, "#organizationId", "#organizationId", false, true);
        assertThat(audited.details()).containsExactly("revoked=#result");
    }
}
