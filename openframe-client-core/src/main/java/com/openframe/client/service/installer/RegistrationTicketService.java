package com.openframe.client.service.installer;

import com.openframe.client.service.validator.RegistrationCredential;
import com.openframe.core.service.SecretKeyGenerator;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.installer.RegistrationTicket;
import com.openframe.data.repository.installer.InstallCodeRepository;
import com.openframe.data.repository.installer.RegistrationTicketRepository;
import com.openframe.data.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
@Slf4j
public class RegistrationTicketService {

    private final RegistrationTicketRepository registrationTicketRepository;
    private final InstallCodeRepository installCodeRepository;
    private final OrganizationService organizationService;

    public RegistrationCredential.Ticket requireUsable(String value, Supplier<? extends RuntimeException> refusal) {
        if (!SecretKeyGenerator.hasKeyShape(value)) {
            throw refusal.get();
        }
        String ticketHash = Sha256.hex(value);
        Instant now = Instant.now();
        return registrationTicketRepository.findByTicketHash(ticketHash)
                .filter(ticket -> isUnusedAndValid(ticket, now))
                .filter(this::hasLiveOrganization)
                .filter(this::hasUnrevokedCode)
                .map(RegistrationTicketService::toCredential)
                .orElseThrow(refusal);
    }

    public boolean use(RegistrationCredential.Ticket ticket) {
        Instant now = Instant.now();
        return registrationTicketRepository.use(ticket.getTicketId(), now);
    }

    public void giveBack(RegistrationCredential.Ticket ticket) {
        try {
            registrationTicketRepository.giveBack(ticket.getTicketId());
        } catch (RuntimeException e) {
            log.error("Registration ticket {} not given back after a failed registration", ticket.getTicketId(), e);
        }
    }

    public void countEnrolment(RegistrationCredential.Ticket ticket) {
        try {
            installCodeRepository.countEnrolment(ticket.getCodeId());
        } catch (RuntimeException e) {
            log.error("Enrolment through registration ticket {} not counted on install code {}",
                    ticket.getTicketId(), ticket.getCodeId(), e);
        }
    }

    private static boolean isUnusedAndValid(RegistrationTicket ticket, Instant now) {
        Instant expiresAt = ticket.getExpiresAt();
        return ticket.getUsedAt() == null && expiresAt != null && expiresAt.isAfter(now);
    }

    private boolean hasLiveOrganization(RegistrationTicket ticket) {
        String organizationId = ticket.getOrganizationId();
        return organizationService.getOrganizationByOrganizationId(organizationId).isPresent();
    }

    private boolean hasUnrevokedCode(RegistrationTicket ticket) {
        String codeId = ticket.getCodeId();
        return installCodeRepository.existsByIdAndRevokedAtIsNull(codeId);
    }

    private static RegistrationCredential.Ticket toCredential(RegistrationTicket ticket) {
        return new RegistrationCredential.Ticket(ticket.getId(), ticket.getCodeId(), ticket.getOrganizationId(),
                ticket.getUserId());
    }
}
