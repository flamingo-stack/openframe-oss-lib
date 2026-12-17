package com.openframe.client.service.installer;

import com.openframe.audit.AuditRecorder;
import com.openframe.client.dto.installer.InstallerTicketRequest;
import com.openframe.client.dto.installer.InstallerTicketResponse;
import com.openframe.client.exception.InstallCodeNotFoundException;
import com.openframe.client.exception.InstallerOutdatedException;
import com.openframe.client.exception.InstallerRateLimitedException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.service.SecretKeyGenerator;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.installer.RegistrationTicket;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.installer.InstallCodeRepository;
import com.openframe.data.repository.installer.RegistrationTicketRepository;
import com.openframe.data.service.OrganizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static com.openframe.data.document.audit.AuditAction.REGISTRATION_TICKET_ISSUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerTicketServiceTest {

    private static final String CODE = "Zyxwvutsrqponmlkjihgfedcba987654";
    private static final String TICKET = "Abcdefghijklmnopqrstuvwxyz012345";
    private static final String CODE_ID = "code-1";
    private static final String TICKET_ID = "ticket-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String USER_ID = "admin-1";
    private static final String MSP_NAME = "Acme IT";
    private static final String CLIENT_IP = "203.0.113.7";
    private static final String NOT_FOUND_MESSAGE = "Install code not found";

    @Mock
    private InstallerTicketRateLimiter rateLimiter;
    @Mock
    private InstallCodeRepository installCodeRepository;
    @Mock
    private RegistrationTicketRepository ticketRepository;
    @Mock
    private OrganizationService organizationService;
    @Mock
    private SecretKeyGenerator secretKeyGenerator;
    @Mock
    private AuditRecorder auditRecorder;
    @Spy
    private InstallerTicketProperties properties = new InstallerTicketProperties();

    @Captor
    private ArgumentCaptor<RegistrationTicket> ticketCaptor;
    @Captor
    private ArgumentCaptor<Instant> instantCaptor;
    @Captor
    private ArgumentCaptor<AuditEntry> auditEntryCaptor;

    @InjectMocks
    private InstallerTicketService service;

    private InstallerTicketRequest request;
    private InstallCode installCode;

    @BeforeEach
    void setUp() {
        request = new InstallerTicketRequest(CODE, "0.1.0", "windows");
        installCode = new InstallCode();
        installCode.setId(CODE_ID);
        installCode.setCodeHash(Sha256.hex(CODE));
        installCode.setOrganizationId(ORGANIZATION_ID);
        installCode.setCreatedBy(USER_ID);
        installCode.setMspName(MSP_NAME);
    }

    @Test
    void issue_validCode_repliesWithTheTicketAndTheCodeFields() {
        // setup
        stubValidCode();
        stubTicketStored();

        // execution
        InstallerTicketResponse response = service.issue(request, CLIENT_IP);

        // verifications
        assertThat(response).isEqualTo(new InstallerTicketResponse(TICKET, ORGANIZATION_ID, USER_ID, MSP_NAME));
    }

    @Test
    void issue_validCode_storesOnlyTheTicketHashValidForThirtyMinutes() {
        // setup
        stubValidCode();
        stubTicketStored();

        // execution
        service.issue(request, CLIENT_IP);

        // verifications
        verify(ticketRepository).save(ticketCaptor.capture());
        assertThat(ticketCaptor.getValue())
                .extracting(RegistrationTicket::getTicketHash, RegistrationTicket::getCodeId,
                        RegistrationTicket::getOrganizationId, RegistrationTicket::getUserId, RegistrationTicket::getUsedAt)
                .containsExactly(Sha256.hex(TICKET), CODE_ID, ORGANIZATION_ID, USER_ID, null);
        assertThat(ticketCaptor.getValue().getCreatedAt()).isCloseTo(Instant.now(), within(5, ChronoUnit.SECONDS));
        assertThat(ticketCaptor.getValue().getExpiresAt())
                .isEqualTo(ticketCaptor.getValue().getCreatedAt().plus(30, ChronoUnit.MINUTES));
        assertThat(ticketCaptor.getValue()).asString().doesNotContain(TICKET).doesNotContain(CODE);
    }

    @Test
    void issue_validCode_setsLastUsedAtOfTheCode() {
        // setup
        stubValidCode();
        stubTicketStored();

        // execution
        service.issue(request, CLIENT_IP);

        // verifications
        verify(installCodeRepository).markUsed(eq(CODE_ID), instantCaptor.capture());
        assertThat(instantCaptor.getValue()).isCloseTo(Instant.now(), within(5, ChronoUnit.SECONDS));
    }

    @Test
    void issue_validCode_recordsTheIssueAsSystemWithoutCodeOrTicketValues() {
        // setup
        stubValidCode();
        stubTicketStored();

        // execution
        service.issue(request, CLIENT_IP);

        // verifications
        verify(auditRecorder).record(auditEntryCaptor.capture(), eq(AuditActor.system()));
        assertThat(auditEntryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getTargetId, AuditEntry::getOrganizationId)
                .containsExactly(REGISTRATION_TICKET_ISSUE, AuditOutcome.SUCCESS, CODE_ID, ORGANIZATION_ID);
        assertThat(auditEntryCaptor.getValue().getDetails())
                .containsEntry("registrationTicketId", TICKET_ID)
                .containsEntry("platform", "windows");
        assertThat(auditEntryCaptor.getValue()).asString().doesNotContain(TICKET).doesNotContain(CODE);
    }

    @Test
    void issue_validCode_checksRunInTheSpecifiedOrder() {
        // setup
        stubValidCode();
        stubTicketStored();

        // execution
        service.issue(request, CLIENT_IP);

        // verifications
        InOrder order = inOrder(rateLimiter, installCodeRepository, ticketRepository);
        order.verify(rateLimiter).checkIp(CLIENT_IP);
        order.verify(installCodeRepository).findByCodeHash(Sha256.hex(CODE));
        order.verify(rateLimiter).checkCode(CODE_ID);
        order.verify(ticketRepository).save(any(RegistrationTicket.class));
    }

    @Test
    void issue_addressOverTheLimit_throwsRateLimitedBeforeTheCodeIsLookedUp() {
        // setup
        doThrow(new InstallerRateLimitedException()).when(rateLimiter).checkIp(CLIENT_IP);

        // execution
        InstallerRateLimitedException ex = assertThrows(InstallerRateLimitedException.class,
                () -> service.issue(request, CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Too many requests. Try again later.");
        verifyNoInteractions(installCodeRepository);
        verifyNoInteractions(ticketRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.1.9", "0.1", "0", "0.1.10"})
    void issue_versionBelowTheMinimum_throwsOutdatedBeforeTheCodeIsLookedUp(String installerVersion) {
        // setup
        properties.setMinInstallerVersion("0.2.0");
        InstallerTicketRequest outdated = new InstallerTicketRequest(CODE, installerVersion, "windows");

        // execution
        InstallerOutdatedException ex = assertThrows(InstallerOutdatedException.class,
                () -> service.issue(outdated, CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("This installer is out of date. Download a new one.");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_OUTDATED);
        verifyNoInteractions(installCodeRepository);
        verifyNoInteractions(ticketRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.2.0", "0.2.1", "0.10.0", "1.0"})
    void issue_versionAtOrAboveTheMinimum_ticketIssued(String installerVersion) {
        // setup
        properties.setMinInstallerVersion("0.2.0");
        InstallerTicketRequest current = new InstallerTicketRequest(CODE, installerVersion, "windows");
        stubValidCode();
        stubTicketStored();

        // execution
        InstallerTicketResponse response = service.issue(current, CLIENT_IP);

        // verifications
        assertThat(response.getTicket()).isEqualTo(TICKET);
    }

    @ParameterizedTest
    @CsvSource({"1.0, 1.0.0", "1, 1.0.0", "0.2, 0.2.0", "0.2.0, 0.2.0.0"})
    void issue_versionEqualToTheMinimumWithFewerSegments_ticketIssued(String installerVersion,
                                                                      String minInstallerVersion) {
        // setup
        properties.setMinInstallerVersion(minInstallerVersion);
        InstallerTicketRequest current = new InstallerTicketRequest(CODE, installerVersion, "windows");
        stubValidCode();
        stubTicketStored();

        // execution
        InstallerTicketResponse response = service.issue(current, CLIENT_IP);

        // verifications
        assertThat(response.getTicket()).isEqualTo(TICKET);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void issue_noMinimumConfigured_lowestVersionAccepted(String minInstallerVersion) {
        // setup
        properties.setMinInstallerVersion(minInstallerVersion);
        InstallerTicketRequest oldest = new InstallerTicketRequest(CODE, "0.0.1", "windows");
        stubValidCode();
        stubTicketStored();

        // execution
        InstallerTicketResponse response = service.issue(oldest, CLIENT_IP);

        // verifications
        assertThat(response.getTicket()).isEqualTo(TICKET);
    }

    @Test
    void issue_unknownCode_throwsNotFoundAndIssuesNothing() {
        // setup
        when(installCodeRepository.findByCodeHash(Sha256.hex(CODE))).thenReturn(Optional.empty());

        // execution
        InstallCodeNotFoundException ex = assertThrows(InstallCodeNotFoundException.class,
                () -> service.issue(request, CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND_MESSAGE);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALL_CODE_NOT_FOUND);
        verifyNoInteractions(ticketRepository);
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void issue_revokedCode_throwsTheSameNotFound() {
        // setup
        installCode.setRevokedAt(Instant.now().minus(1, ChronoUnit.HOURS));
        when(installCodeRepository.findByCodeHash(Sha256.hex(CODE))).thenReturn(Optional.of(installCode));

        // execution
        InstallCodeNotFoundException ex = assertThrows(InstallCodeNotFoundException.class,
                () -> service.issue(request, CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND_MESSAGE);
        verifyNoInteractions(ticketRepository);
        verify(rateLimiter, never()).checkCode(CODE_ID);
    }

    @Test
    void issue_revokedCode_refusedBeforeItsOrganizationIsLookedUp() {
        // setup
        installCode.setRevokedAt(Instant.now().minus(1, ChronoUnit.HOURS));
        when(installCodeRepository.findByCodeHash(Sha256.hex(CODE))).thenReturn(Optional.of(installCode));

        // execution
        InstallCodeNotFoundException ex = assertThrows(InstallCodeNotFoundException.class,
                () -> service.issue(request, CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND_MESSAGE);
        verifyNoInteractions(organizationService);
    }

    @Test
    void issue_organizationOfTheCodeIsGone_throwsTheSameNotFound() {
        // setup
        when(installCodeRepository.findByCodeHash(Sha256.hex(CODE))).thenReturn(Optional.of(installCode));
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution
        InstallCodeNotFoundException ex = assertThrows(InstallCodeNotFoundException.class,
                () -> service.issue(request, CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND_MESSAGE);
        verifyNoInteractions(ticketRepository);
        verify(rateLimiter, never()).checkCode(CODE_ID);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Zyxwvutsrqponmlkjihgfedcba98765",
            "Zyxwvutsrqponmlkjihgfedcba9876543",
            "Zyxwvutsrqponmlkjihgfedcba98765-",
            "Zyxwvutsrqponmlkjihgfedcba98765 ",
            "Zyxwvutsrqponmlkjihgfedcba98765é",
            "x"
    })
    void issue_codeOfTheWrongShape_throwsTheSameNotFoundWithoutLookup(String code) {
        // setup
        InstallerTicketRequest malformed = new InstallerTicketRequest(code, "0.1.0", "windows");

        // execution
        InstallCodeNotFoundException ex = assertThrows(InstallCodeNotFoundException.class,
                () -> service.issue(malformed, CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND_MESSAGE);
        verifyNoInteractions(installCodeRepository);
        verifyNoInteractions(ticketRepository);
    }

    @Test
    void issue_codeOverTheLimit_throwsRateLimitedAndIssuesNothing() {
        // setup
        stubValidCode();
        doThrow(new InstallerRateLimitedException()).when(rateLimiter).checkCode(CODE_ID);

        // execution
        InstallerRateLimitedException ex = assertThrows(InstallerRateLimitedException.class,
                () -> service.issue(request, CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Too many requests. Try again later.");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_RATE_LIMITED);
        verifyNoInteractions(ticketRepository);
        verify(installCodeRepository, never()).markUsed(eq(CODE_ID), any(Instant.class));
        verifyNoInteractions(auditRecorder);
    }

    private void stubValidCode() {
        when(installCodeRepository.findByCodeHash(Sha256.hex(CODE))).thenReturn(Optional.of(installCode));
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));
    }

    private void stubTicketStored() {
        when(secretKeyGenerator.generate()).thenReturn(TICKET);
        when(ticketRepository.save(any(RegistrationTicket.class))).thenAnswer(invocation -> withId(invocation.getArgument(0)));
    }

    private static RegistrationTicket withId(RegistrationTicket ticket) {
        ticket.setId(TICKET_ID);
        return ticket;
    }
}
