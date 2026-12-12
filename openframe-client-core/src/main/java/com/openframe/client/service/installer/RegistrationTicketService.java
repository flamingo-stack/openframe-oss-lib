package com.openframe.client.service.installer;

import com.openframe.client.service.validator.RegistrationCredential;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.installer.RegistrationTicket;
import com.openframe.data.repository.installer.InstallCodeRepository;
import com.openframe.data.repository.installer.RegistrationTicketRepository;
import com.openframe.data.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class RegistrationTicketService {

    private static final Pattern TICKET_SHAPE = Pattern.compile("[A-Za-z0-9]{32}");

    private final RegistrationTicketRepository registrationTicketRepository;
    private final InstallCodeRepository installCodeRepository;
    private final OrganizationService organizationService;

    public Optional<RegistrationCredential.Ticket> findUsable(String value) {
        if (!hasTicketShape(value)) {
            return Optional.empty();
        }
        String ticketHash = Sha256.hex(value);
        Instant now = Instant.now();
        return registrationTicketRepository.findByTicketHash(ticketHash)
                .filter(ticket -> isUnusedAndValid(ticket, now))
                .filter(this::hasLiveOrganization)
                .map(RegistrationTicketService::toCredential);
    }

    public boolean use(RegistrationCredential.Ticket ticket) {
        Instant now = Instant.now();
        return registrationTicketRepository.use(ticket.ticketId(), now);
    }

    public void giveBack(RegistrationCredential.Ticket ticket) {
        try {
            registrationTicketRepository.giveBack(ticket.ticketId());
        } catch (RuntimeException e) {
            log.error("Registration ticket {} not given back after a failed registration", ticket.ticketId(), e);
        }
    }

    public void countEnrolment(RegistrationCredential.Ticket ticket) {
        try {
            installCodeRepository.countEnrolment(ticket.codeId());
        } catch (RuntimeException e) {
            log.error("Enrolment through registration ticket {} not counted on install code {}",
                    ticket.ticketId(), ticket.codeId(), e);
        }
    }

    private static boolean hasTicketShape(String value) {
        return value != null && TICKET_SHAPE.matcher(value).matches();
    }

    private static boolean isUnusedAndValid(RegistrationTicket ticket, Instant now) {
        Instant expiresAt = ticket.getExpiresAt();
        return ticket.getUsedAt() == null && expiresAt != null && expiresAt.isAfter(now);
    }

    private boolean hasLiveOrganization(RegistrationTicket ticket) {
        String organizationId = ticket.getOrganizationId();
        return organizationService.getOrganizationByOrganizationId(organizationId).isPresent();
    }

    private static RegistrationCredential.Ticket toCredential(RegistrationTicket ticket) {
        return new RegistrationCredential.Ticket(ticket.getId(), ticket.getCodeId(), ticket.getOrganizationId(),
                ticket.getUserId());
    }
}
