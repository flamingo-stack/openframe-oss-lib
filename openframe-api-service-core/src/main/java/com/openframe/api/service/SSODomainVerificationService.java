package com.openframe.api.service;

import com.openframe.api.dto.SSODomainVerificationResponse;
import com.openframe.api.service.processor.SSOConfigProcessor;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.core.sso.SsoDomainVerificationProperties;
import com.openframe.data.document.sso.SSOConfig;
import com.openframe.data.document.sso.SsoDomainVerification;
import com.openframe.data.repository.sso.SSOConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import static com.openframe.api.dto.SSODomainVerificationStatus.PENDING;
import static com.openframe.api.dto.SSODomainVerificationStatus.VERIFIED;
import static com.openframe.api.exception.SsoDomainErrorCode.DOMAIN_NOT_LISTED;
import static com.openframe.api.exception.SsoDomainErrorCode.DOMAIN_VERIFICATION_DISABLED;
import static com.openframe.api.exception.SsoDomainErrorCode.DOMAIN_VERIFIED_ELSEWHERE;
import static com.openframe.api.exception.SsoDomainErrorCode.NO_VERIFIED_DOMAIN;
import static com.openframe.api.exception.SsoDomainErrorCode.TXT_RECORD_NOT_FOUND;
import static com.openframe.data.document.audit.AuditAction.SSO_DOMAIN_VERIFY;
import static com.openframe.data.document.audit.AuditDetailKey.DOMAIN;

/**
 * Proof of control for the email domains of an SSO configuration. A domain added while verification is on
 * starts as pending, with a random token; it becomes verified once that token is found in a DNS TXT record
 * under the domain. Domains that were listed before, or added while verification was off, have no entry
 * and stay verified.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SSODomainVerificationService {

    private static final Pattern HOSTNAME =
            Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");
    private static final int TOKEN_BYTES = 24;

    private final SsoDomainVerificationProperties properties;
    private final DomainTxtLookup domainTxtLookup;
    private final SSOConfigRepository ssoConfigRepository;
    private final DomainValidationService domainValidationService;
    private final SSOConfigProcessor ssoConfigProcessor;
    private final SecureRandom random = new SecureRandom();

    /**
     * Brings the verification entries in line with the config's allowed domains, before it is saved:
     * entries of removed domains go, and with verification on every domain that was not listed before
     * gets a pending entry. Refuses a config that turns auto-provisioning on with no verified domain.
     *
     * @param previousDomains the allowed domains the config had before this change
     */
    public void track(SSOConfig config, List<String> previousDomains) {
        List<String> domains = orEmpty(config.getAllowedDomains());
        List<String> known = orEmpty(previousDomains);
        List<SsoDomainVerification> entries = domains.stream()
                .map(domain -> entryOf(config, domain, known))
                .flatMap(Optional::stream)
                .toList();
        config.setDomainVerifications(entries.isEmpty() ? null : entries);
        refuseAutoProvisionWithoutVerifiedDomain(config);
    }

    /**
     * Whether a newly added domain has to be verified before it counts.
     */
    public boolean isRequired() {
        return properties.isEnabled();
    }

    private Optional<SsoDomainVerification> entryOf(SSOConfig config, String domain, List<String> knownDomains) {
        return config.verificationOf(domain)
                .or(() -> pendingIfNew(domain, knownDomains));
    }

    private Optional<SsoDomainVerification> pendingIfNew(String domain, List<String> knownDomains) {
        boolean isNew = properties.isEnabled() && !knownDomains.contains(domain);
        return isNew ? Optional.of(pending(domain)) : Optional.empty();
    }

    private void refuseAutoProvisionWithoutVerifiedDomain(SSOConfig config) {
        boolean needsVerifiedDomain = properties.isEnabled() && config.isAutoProvisionUsers();
        if (needsVerifiedDomain && config.effectiveDomains(true).isEmpty()) {
            throw new ConflictException(NO_VERIFIED_DOMAIN,
                    "Verify at least one domain before turning on auto-provisioning");
        }
    }

    /**
     * Where each allowed domain stands, with the TXT record to create for the pending ones. Empty while
     * verification is off.
     */
    public List<SSODomainVerificationResponse> describe(SSOConfig config) {
        if (!properties.isEnabled()) {
            return List.of();
        }
        return orEmpty(config.getAllowedDomains()).stream()
                .map(domain -> describe(config, domain))
                .toList();
    }

    private SSODomainVerificationResponse describe(SSOConfig config, String domain) {
        Optional<SsoDomainVerification> pending = config.verificationOf(domain)
                .filter(verification -> verification.getVerifiedAt() == null);
        if (pending.isEmpty()) {
            return SSODomainVerificationResponse.builder().domain(domain).status(VERIFIED).build();
        }
        return SSODomainVerificationResponse.builder()
                .domain(domain)
                .status(PENDING)
                .txtRecordName(recordName(domain))
                .txtRecordValue(pending.get().getToken())
                .build();
    }

    /**
     * Looks for the domain's token in DNS and, when it is there, marks the domain verified.
     */
    @Audited(action = SSO_DOMAIN_VERIFY, targetId = "#provider", targetName = "#provider",
            details = @AuditDetail(key = DOMAIN, value = "#requestedDomain"))
    public SSODomainVerificationResponse verify(String provider, String requestedDomain) {
        if (!properties.isEnabled()) {
            throw new ConflictException(DOMAIN_VERIFICATION_DISABLED, "Domain verification is not available");
        }
        String domain = requestedDomain.trim().toLowerCase(Locale.ROOT);
        SSOConfig config = ssoConfigRepository.findByProvider(provider)
                .filter(stored -> orEmpty(stored.getAllowedDomains()).contains(domain))
                .orElseThrow(() -> new NotFoundException(DOMAIN_NOT_LISTED,
                        "The domain is not in the allowed domains of this provider"));

        Optional<SsoDomainVerification> pending = config.verificationOf(domain)
                .filter(verification -> verification.getVerifiedAt() == null);
        if (pending.isEmpty()) {
            return describe(config, domain);
        }
        if (!tokenPublished(domain, pending.get().getToken())) {
            throw new ConflictException(TXT_RECORD_NOT_FOUND,
                    "The TXT record was not found. DNS changes can take a while to become visible");
        }
        // Asked only after the record was found: whether a domain is held elsewhere is told to nobody
        // but the one who controls its DNS.
        if (domainValidationService.isHeldElsewhere(List.of(domain))) {
            throw new ConflictException(DOMAIN_VERIFIED_ELSEWHERE,
                    "This domain is already verified by another organization");
        }
        pending.get().setVerifiedAt(Instant.now());
        SSOConfig saved = ssoConfigRepository.save(config);
        log.info("Domain verified for SSO provider '{}'", provider);
        ssoConfigProcessor.postProcessConfigSaved(saved);
        return describe(saved, domain);
    }

    private boolean tokenPublished(String domain, String token) {
        if (!HOSTNAME.matcher(domain).matches()) {
            return false;
        }
        String name = recordName(domain);
        return domainTxtLookup.txtRecords(name).contains(token);
    }

    private String recordName(String domain) {
        return properties.getRecordPrefix() + "." + domain;
    }

    private SsoDomainVerification pending(String domain) {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return new SsoDomainVerification(domain, token, null);
    }

    private static List<String> orEmpty(List<String> values) {
        return values == null ? List.of() : values;
    }
}
