package com.openframe.client.service.installer;

import com.openframe.client.service.validator.RegistrationCredential;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.installer.RegistrationTicket;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.repository.installer.InstallCodeRepository;
import com.openframe.data.repository.installer.RegistrationTicketRepository;
import com.openframe.data.service.OrganizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegistrationTicketServiceTest {

    private static final String TICKET = "Abcdefghijklmnopqrstuvwxyz012345";
    private static final String TICKET_ID = "ticket-1";
    private static final String CODE_ID = "code-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String USER_ID = "user-1";

    @Mock
    private RegistrationTicketRepository ticketRepository;
    @Mock
    private InstallCodeRepository installCodeRepository;
    @Mock
    private OrganizationService organizationService;

    @Captor
    private ArgumentCaptor<Instant> instantCaptor;

    @InjectMocks
    private RegistrationTicketService service;

    private RegistrationTicket stored;
    private RegistrationCredential.Ticket credential;

    @BeforeEach
    void setUp() {
        stored = new RegistrationTicket();
        stored.setId(TICKET_ID);
        stored.setCodeId(CODE_ID);
        stored.setOrganizationId(ORGANIZATION_ID);
        stored.setUserId(USER_ID);
        stored.setExpiresAt(Instant.now().plus(10, ChronoUnit.MINUTES));
        credential = new RegistrationCredential.Ticket(TICKET_ID, CODE_ID, ORGANIZATION_ID, USER_ID);
    }

    @Test
    void findUsable_knownUnusedUnexpiredTicket_returnsItsCredential() {
        // setup
        when(ticketRepository.findByTicketHash(Sha256.hex(TICKET))).thenReturn(Optional.of(stored));
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));

        // execution
        Optional<RegistrationCredential.Ticket> usable = service.findUsable(TICKET);

        // verifications
        assertThat(usable).contains(credential);
    }

    @Test
    void findUsable_unknownTicket_returnsEmpty() {
        // setup
        when(ticketRepository.findByTicketHash(Sha256.hex(TICKET))).thenReturn(Optional.empty());

        // execution
        Optional<RegistrationCredential.Ticket> usable = service.findUsable(TICKET);

        // verifications
        assertThat(usable).isEmpty();
    }

    @Test
    void findUsable_usedTicket_returnsEmpty() {
        // setup
        stored.setUsedAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(ticketRepository.findByTicketHash(Sha256.hex(TICKET))).thenReturn(Optional.of(stored));

        // execution
        Optional<RegistrationCredential.Ticket> usable = service.findUsable(TICKET);

        // verifications
        assertThat(usable).isEmpty();
    }

    @Test
    void findUsable_expiredTicket_returnsEmpty() {
        // setup
        stored.setExpiresAt(Instant.now().minus(1, ChronoUnit.SECONDS));
        when(ticketRepository.findByTicketHash(Sha256.hex(TICKET))).thenReturn(Optional.of(stored));

        // execution
        Optional<RegistrationCredential.Ticket> usable = service.findUsable(TICKET);

        // verifications
        assertThat(usable).isEmpty();
    }

    @Test
    void findUsable_usedTicket_refusedBeforeItsOrganizationIsLookedUp() {
        // setup
        stored.setUsedAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(ticketRepository.findByTicketHash(Sha256.hex(TICKET))).thenReturn(Optional.of(stored));

        // execution
        Optional<RegistrationCredential.Ticket> usable = service.findUsable(TICKET);

        // verifications
        assertThat(usable).isEmpty();
        verifyNoInteractions(organizationService);
    }

    @Test
    void findUsable_expiredTicket_refusedBeforeItsOrganizationIsLookedUp() {
        // setup
        stored.setExpiresAt(Instant.now().minus(1, ChronoUnit.SECONDS));
        when(ticketRepository.findByTicketHash(Sha256.hex(TICKET))).thenReturn(Optional.of(stored));

        // execution
        Optional<RegistrationCredential.Ticket> usable = service.findUsable(TICKET);

        // verifications
        assertThat(usable).isEmpty();
        verifyNoInteractions(organizationService);
    }

    @Test
    void findUsable_organizationOfTheTicketIsGone_returnsEmpty() {
        // setup
        when(ticketRepository.findByTicketHash(Sha256.hex(TICKET))).thenReturn(Optional.of(stored));
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution
        Optional<RegistrationCredential.Ticket> usable = service.findUsable(TICKET);

        // verifications
        assertThat(usable).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            " ",
            "Abcdefghijklmnopqrstuvwxyz01234",
            "Abcdefghijklmnopqrstuvwxyz0123456",
            "Abcdefghijklmnopqrstuvwxyz01234-",
            "Abcdefghijklmnopqrstuvwxyz01234 "
    })
    void findUsable_valueNotShapedLikeATicket_returnsEmptyWithoutLookup(String value) {
        // setup

        // execution
        Optional<RegistrationCredential.Ticket> usable = service.findUsable(value);

        // verifications
        assertThat(usable).isEmpty();
        verifyNoInteractions(ticketRepository);
    }

    @Test
    void use_ticketStillUnused_returnsTrue() {
        // setup
        when(ticketRepository.use(eq(TICKET_ID), any(Instant.class))).thenReturn(true);

        // execution
        boolean used = service.use(credential);

        // verifications
        assertThat(used).isTrue();
    }

    @Test
    void use_ticketAlreadyTaken_returnsFalse() {
        // setup
        when(ticketRepository.use(eq(TICKET_ID), any(Instant.class))).thenReturn(false);

        // execution
        boolean used = service.use(credential);

        // verifications
        assertThat(used).isFalse();
    }

    @Test
    void use_ticket_usesItUpAtTheCurrentTime() {
        // setup
        when(ticketRepository.use(eq(TICKET_ID), any(Instant.class))).thenReturn(true);

        // execution
        service.use(credential);

        // verifications
        verify(ticketRepository).use(eq(TICKET_ID), instantCaptor.capture());
        assertThat(instantCaptor.getValue()).isCloseTo(Instant.now(), within(5, ChronoUnit.SECONDS));
    }

    @Test
    void giveBack_usedTicket_clearedInTheRepository() {
        // setup

        // execution
        service.giveBack(credential);

        // verifications
        verify(ticketRepository).giveBack(TICKET_ID);
    }

    @Test
    void giveBack_repositoryFails_swallowedWithoutThrowing() {
        // setup
        doThrow(new IllegalStateException("mongo is down")).when(ticketRepository).giveBack(TICKET_ID);

        // execution
        // verifications
        assertThatCode(() -> service.giveBack(credential)).doesNotThrowAnyException();
    }

    @Test
    void countEnrolment_ticket_countedOnItsInstallCode() {
        // setup

        // execution
        service.countEnrolment(credential);

        // verifications
        verify(installCodeRepository).countEnrolment(CODE_ID);
    }

    @Test
    void countEnrolment_repositoryFails_swallowedWithoutThrowing() {
        // setup
        doThrow(new IllegalStateException("mongo is down")).when(installCodeRepository).countEnrolment(CODE_ID);

        // execution
        // verifications
        assertThatCode(() -> service.countEnrolment(credential)).doesNotThrowAnyException();
    }
}
