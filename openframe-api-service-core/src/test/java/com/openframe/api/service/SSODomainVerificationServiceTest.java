package com.openframe.api.service;

import com.openframe.api.dto.SSODomainVerificationResponse;
import com.openframe.api.service.processor.SSOConfigProcessor;
import com.openframe.core.exception.BaseException;
import com.openframe.core.sso.SsoDomainVerificationProperties;
import com.openframe.data.document.sso.SSOConfig;
import com.openframe.data.document.sso.SsoDomainVerification;
import com.openframe.data.repository.sso.SSOConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.openframe.api.dto.SSODomainVerificationStatus.PENDING;
import static com.openframe.api.dto.SSODomainVerificationStatus.VERIFIED;
import static com.openframe.api.exception.SsoDomainErrorCode.DOMAIN_NOT_LISTED;
import static com.openframe.api.exception.SsoDomainErrorCode.DOMAIN_VERIFICATION_DISABLED;
import static com.openframe.api.exception.SsoDomainErrorCode.DOMAIN_VERIFIED_ELSEWHERE;
import static com.openframe.api.exception.SsoDomainErrorCode.NO_VERIFIED_DOMAIN;
import static com.openframe.api.exception.SsoDomainErrorCode.TXT_RECORD_NOT_FOUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SSODomainVerificationServiceTest {

    private static final String RECORD = "_openframe-verify.acme.com";

    private final SsoDomainVerificationProperties properties = new SsoDomainVerificationProperties();
    private final DomainTxtLookup lookup = mock(DomainTxtLookup.class);
    private final SSOConfigRepository repository = mock(SSOConfigRepository.class);
    private final DomainValidationService domainValidation = mock(DomainValidationService.class);
    private final SSOConfigProcessor processor = mock(SSOConfigProcessor.class);
    private final SSODomainVerificationService service =
            new SSODomainVerificationService(properties, lookup, repository, domainValidation, processor);

    @BeforeEach
    void setUp() {
        properties.setEnabled(true);
        when(repository.save(any(SSOConfig.class))).then(returnsFirstArg());
    }

    private static SSOConfig config(String... domains) {
        SSOConfig config = new SSOConfig();
        config.setProvider("google");
        config.setAllowedDomains(List.of(domains));
        return config;
    }

    private static SSOConfig withPending(SSOConfig config, String domain, String token) {
        List<SsoDomainVerification> entries = new ArrayList<>();
        if (config.getDomainVerifications() != null) {
            entries.addAll(config.getDomainVerifications());
        }
        entries.add(new SsoDomainVerification(domain, token, null));
        config.setDomainVerifications(entries);
        return config;
    }

    private void givenStored(SSOConfig config) {
        when(repository.findByProvider("google")).thenReturn(Optional.of(config));
    }

    private static void assertRefusedWith(Runnable call, Object errorCode) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BaseException.class)
                .extracting(e -> ((BaseException) e).getErrorCode())
                .isEqualTo(errorCode);
    }

    @Test
    @DisplayName("track: with verification on, a domain that was not listed before becomes pending with its own token")
    void track_newDomain_becomesPending() {
        SSOConfig config = config("acme.com", "new.com", "other.com");

        service.track(config, List.of("acme.com"));

        assertThat(config.getDomainVerifications()).extracting(SsoDomainVerification::getDomain)
                .containsExactly("new.com", "other.com");
        assertThat(config.getDomainVerifications()).allSatisfy(entry -> {
            assertThat(entry.getToken()).hasSizeGreaterThanOrEqualTo(32);
            assertThat(entry.getVerifiedAt()).isNull();
        });
        assertThat(config.getDomainVerifications().get(0).getToken())
                .isNotEqualTo(config.getDomainVerifications().get(1).getToken());
        assertThat(config.effectiveDomains(true)).containsExactly("acme.com");
    }

    @Test
    @DisplayName("track: with verification off, a new domain gets no entry and counts as before")
    void track_verificationOff_newDomainCounts() {
        properties.setEnabled(false);
        SSOConfig config = config("acme.com", "new.com");
        config.setAutoProvisionUsers(true);

        service.track(config, List.of());

        assertThat(config.getDomainVerifications()).isNull();
        assertThat(config.effectiveDomains(true)).containsExactly("acme.com", "new.com");
    }

    @Test
    @DisplayName("track: entries of kept domains stay as they are, entries of removed domains go")
    void track_keepsEntriesOfKeptDomainsOnly() {
        SSOConfig config = withPending(withPending(config("kept.com"), "kept.com", "kept-token"), "gone.com", "gone-token");

        service.track(config, List.of("kept.com", "gone.com"));

        assertThat(config.getDomainVerifications()).singleElement()
                .satisfies(entry -> assertThat(entry.getToken()).isEqualTo("kept-token"));
    }

    @Test
    @DisplayName("track: a removed and re-added domain has to be verified again")
    void track_reAddedDomain_isPendingAgain() {
        SSOConfig config = config("acme.com");

        service.track(config, List.of());

        assertThat(config.effectiveDomains(true)).isEmpty();
    }

    @Test
    @DisplayName("track: auto-provisioning with no verified domain is refused")
    void track_autoProvisionWithoutVerifiedDomain_refused() {
        SSOConfig config = config("new.com");
        config.setAutoProvisionUsers(true);

        assertRefusedWith(() -> service.track(config, List.of()), NO_VERIFIED_DOMAIN);
    }

    @Test
    @DisplayName("track: auto-provisioning is accepted when a domain listed before is still there")
    void track_autoProvisionWithDomainListedBefore_accepted() {
        SSOConfig config = config("acme.com", "new.com");
        config.setAutoProvisionUsers(true);

        service.track(config, List.of("acme.com"));

        assertThat(config.effectiveDomains(true)).containsExactly("acme.com");
    }

    @Test
    @DisplayName("describe: empty while verification is off")
    void describe_verificationOff_empty() {
        properties.setEnabled(false);

        assertThat(service.describe(config("acme.com"))).isEmpty();
        assertThat(service.isRequired()).isFalse();
    }

    @Test
    @DisplayName("describe: the TXT record is shown for pending domains only")
    void describe_showsRecordForPendingOnly() {
        SSOConfig config = withPending(config("acme.com", "old.com"), "acme.com", "token-1");

        List<SSODomainVerificationResponse> described = service.describe(config);

        assertThat(described).containsExactly(
                SSODomainVerificationResponse.builder().domain("acme.com").status(PENDING)
                        .txtRecordName(RECORD).txtRecordValue("token-1").build(),
                SSODomainVerificationResponse.builder().domain("old.com").status(VERIFIED).build());
    }

    @Test
    @DisplayName("verify: the token in DNS marks the domain verified, saves and runs the post-save hook")
    void verify_tokenPublished_verifies() {
        SSOConfig config = withPending(config("acme.com"), "acme.com", "token-1");
        givenStored(config);
        when(lookup.txtRecords(RECORD)).thenReturn(List.of("v=spf1 -all", "token-1"));

        SSODomainVerificationResponse response = service.verify("google", " ACME.com ");

        assertThat(response.getStatus()).isEqualTo(VERIFIED);
        assertThat(response.getTxtRecordValue()).isNull();
        assertThat(config.getDomainVerifications().get(0).getVerifiedAt()).isNotNull();
        verify(repository).save(config);
        verify(processor).postProcessConfigSaved(config);
    }

    @Test
    @DisplayName("verify: another value in DNS leaves the domain pending and saves nothing")
    void verify_tokenMissing_refused() {
        givenStored(withPending(config("acme.com"), "acme.com", "token-1"));
        when(lookup.txtRecords(RECORD)).thenReturn(List.of("token-of-someone-else"));

        assertRefusedWith(() -> service.verify("google", "acme.com"), TXT_RECORD_NOT_FOUND);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("verify: a name that is not a hostname is never looked up")
    void verify_notAHostname_notLookedUp() {
        givenStored(withPending(config("acme.com/x"), "acme.com/x", "token-1"));

        assertRefusedWith(() -> service.verify("google", "acme.com/x"), TXT_RECORD_NOT_FOUND);
        verifyNoInteractions(lookup);
    }

    @Test
    @DisplayName("verify: with the record found, a domain another organization holds is refused and nothing is saved")
    void verify_domainHeldElsewhere_refused() {
        givenStored(withPending(config("acme.com"), "acme.com", "token-1"));
        when(lookup.txtRecords(RECORD)).thenReturn(List.of("token-1"));
        when(domainValidation.isHeldElsewhere(List.of("acme.com"))).thenReturn(true);

        assertRefusedWith(() -> service.verify("google", "acme.com"), DOMAIN_VERIFIED_ELSEWHERE);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("verify: without the record, the answer does not depend on whether the domain is held elsewhere")
    void verify_recordMissing_doesNotAskWhetherHeldElsewhere() {
        givenStored(withPending(config("acme.com"), "acme.com", "token-1"));
        when(lookup.txtRecords(RECORD)).thenReturn(List.of());

        assertRefusedWith(() -> service.verify("google", "acme.com"), TXT_RECORD_NOT_FOUND);
        verifyNoInteractions(domainValidation);
    }

    @Test
    @DisplayName("verify: a domain that is not in the config is refused")
    void verify_domainNotListed_refused() {
        givenStored(config("acme.com"));

        assertRefusedWith(() -> service.verify("google", "other.com"), DOMAIN_NOT_LISTED);
    }

    @Test
    @DisplayName("verify: an already verified domain answers verified without asking DNS")
    void verify_alreadyVerified_noLookup() {
        SSOConfig config = config("acme.com");
        config.setDomainVerifications(List.of(new SsoDomainVerification("acme.com", "token-1", Instant.now())));
        givenStored(config);

        assertThat(service.verify("google", "acme.com").getStatus()).isEqualTo(VERIFIED);
        verifyNoInteractions(lookup);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("verify: refused while verification is off")
    void verify_verificationOff_refused() {
        properties.setEnabled(false);

        assertRefusedWith(() -> service.verify("google", "acme.com"), DOMAIN_VERIFICATION_DISABLED);
        verify(repository, never()).findByProvider(anyString());
    }
}
