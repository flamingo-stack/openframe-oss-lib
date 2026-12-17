package com.openframe.client.service.installer;

import com.openframe.audit.AuditRecorder;
import com.openframe.client.dto.installer.InstallerTicketRequest;
import com.openframe.client.dto.installer.InstallerTicketResponse;
import com.openframe.client.exception.InstallCodeNotFoundException;
import com.openframe.client.exception.InstallerOutdatedException;
import com.openframe.core.service.SecretKeyGenerator;
import com.openframe.core.util.Sha256;
import com.openframe.core.util.SoftwareVersions;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.installer.RegistrationTicket;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.installer.InstallCodeRepository;
import com.openframe.data.repository.installer.RegistrationTicketRepository;
import com.openframe.data.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static com.openframe.data.document.audit.AuditAction.REGISTRATION_TICKET_ISSUE;

@Service
@RequiredArgsConstructor
@Slf4j
public class InstallerTicketService {

    private static final Duration TICKET_LIFETIME = Duration.ofMinutes(30);

    private final InstallerTicketRateLimiter installerTicketRateLimiter;
    private final InstallerTicketProperties installerTicketProperties;
    private final InstallCodeRepository installCodeRepository;
    private final RegistrationTicketRepository registrationTicketRepository;
    private final OrganizationService organizationService;
    private final SecretKeyGenerator secretKeyGenerator;
    private final AuditRecorder auditRecorder;

    public InstallerTicketResponse issue(InstallerTicketRequest request, String clientIp) {
        installerTicketRateLimiter.checkIp(clientIp);
        String installerVersion = request.getInstallerVersion();
        requireSupportedVersion(installerVersion);
        String code = request.getCode();
        InstallCode installCode = requireUsableCode(code);
        String codeId = installCode.getId();
        installerTicketRateLimiter.checkCode(codeId);

        String ticket = secretKeyGenerator.generate();
        RegistrationTicket stored = storeTicket(ticket, installCode);
        Instant issuedAt = stored.getCreatedAt();
        installCodeRepository.markUsed(codeId, issuedAt);
        String platform = request.getPlatform();
        recordIssue(installCode, stored, platform);
        log.info("Registration ticket {} issued for install code {}", stored.getId(), codeId);

        return InstallerTicketResponse.builder()
                .ticket(ticket)
                .organizationId(installCode.getOrganizationId())
                .userId(installCode.getCreatedBy())
                .mspName(installCode.getMspName())
                .build();
    }

    private void requireSupportedVersion(String installerVersion) {
        String minInstallerVersion = installerTicketProperties.getMinInstallerVersion();
        if (StringUtils.hasText(minInstallerVersion)
                && SoftwareVersions.compareBySegments(installerVersion, minInstallerVersion) < 0) {
            throw new InstallerOutdatedException();
        }
    }

    private InstallCode requireUsableCode(String code) {
        if (!SecretKeyGenerator.hasKeyShape(code)) {
            throw new InstallCodeNotFoundException();
        }
        String codeHash = Sha256.hex(code);
        return installCodeRepository.findByCodeHash(codeHash)
                .filter(installCode -> installCode.getRevokedAt() == null)
                .filter(this::hasLiveOrganization)
                .orElseThrow(InstallCodeNotFoundException::new);
    }

    private boolean hasLiveOrganization(InstallCode installCode) {
        String organizationId = installCode.getOrganizationId();
        return organizationService.getOrganizationByOrganizationId(organizationId).isPresent();
    }

    private RegistrationTicket storeTicket(String ticket, InstallCode installCode) {
        Instant now = Instant.now();
        String ticketHash = Sha256.hex(ticket);
        RegistrationTicket registrationTicket = new RegistrationTicket();
        registrationTicket.setTicketHash(ticketHash);
        registrationTicket.setCodeId(installCode.getId());
        registrationTicket.setOrganizationId(installCode.getOrganizationId());
        registrationTicket.setUserId(installCode.getCreatedBy());
        registrationTicket.setCreatedAt(now);
        registrationTicket.setExpiresAt(now.plus(TICKET_LIFETIME));
        return registrationTicketRepository.save(registrationTicket);
    }

    private void recordIssue(InstallCode installCode, RegistrationTicket stored, String platform) {
        Map<String, Object> details = Map.of("registrationTicketId", stored.getId(), "platform", platform);
        AuditEntry entry = AuditEntry.builder()
                .action(REGISTRATION_TICKET_ISSUE)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(installCode.getId())
                .organizationId(installCode.getOrganizationId())
                .details(details)
                .build();
        auditRecorder.record(entry, AuditActor.system());
    }
}
