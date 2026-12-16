package com.openframe.data.document.sso;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.List;
import java.util.Optional;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "sso_configs")
public class SSOConfig implements TenantScoped {

    /**
     * Pseudo-provider id for the built-in OpenFrame (password) login. Not an OIDC provider: a
     * config with this id carries no client credentials and only its {@code enabled} flag matters —
     * no document means enabled. Kept in this collection so the standard per-provider toggle API
     * covers it; every consumer that builds OAuth clients must skip it.
     * <p>
     * The id is {@code openframe-sso} for backward compatibility: deployed frontends match this
     * exact string in the {@code /tenant/discover} provider list to decide whether to render the
     * password form.
     * <p>
     * TODO: switch this to "openframe" once the new mobile app version (which accepts the
     * "openframe" id) is released and old versions are out of circulation — and drop the
     * "openframe" alias handling in the api-side SSOConfigService at the same time.
     */
    public static final String OPENFRAME_PROVIDER = "openframe-sso";

    @Id
    private String id;
    @Indexed private String tenantId;

    private String provider;
    private String clientId;
    private String clientSecret;
    private boolean enabled;
    /**
     * If true, users authenticated via this SSO provider may be auto-provisioned in the system.
     * If false, only pre-existing users are allowed to sign in via this provider.
     */
    private boolean autoProvisionUsers;
    /**
     * Microsoft Entra tenant ID for Office 365 OIDC (optional for common endpoints).
     */
    private String msTenantId;
    /**
     * Apple Developer Team ID — issuer of the client-secret JWT. For Apple configs the
     * {@code clientSecret} field holds the .p8 private key (PEM) the JWT is signed with.
     */
    private String teamId;
    /**
     * Apple Key ID of the "Sign in with Apple" .p8 key — the JWT's {@code kid} header.
     */
    private String keyId;

    /**
     * Whitelisted email domains for auto-provisioning. If empty/null, any domain is allowed.
     */
    private List<String> allowedDomains;

    /**
     * Proof-of-control state of the allowed domains. A listed domain with no entry here was added before
     * domain verification existed, or while it was switched off, and counts as verified.
     */
    private List<SsoDomainVerification> domainVerifications;

    /**
     * The verification entry of a domain, if it has one.
     */
    public Optional<SsoDomainVerification> verificationOf(String domain) {
        if (domainVerifications == null || domain == null) {
            return Optional.empty();
        }
        return domainVerifications.stream()
                .filter(verification -> domain.equalsIgnoreCase(verification.getDomain()))
                .findFirst();
    }

    /**
     * The allowed domains that count for sign-in routing and auto-provisioning: all of them while
     * verification is not required, otherwise the ones that are not pending.
     */
    public List<String> effectiveDomains(boolean verificationRequired) {
        if (allowedDomains == null) {
            return List.of();
        }
        if (!verificationRequired) {
            return allowedDomains;
        }
        return allowedDomains.stream()
                .filter(domain -> !isPending(domain))
                .toList();
    }

    private boolean isPending(String domain) {
        return verificationOf(domain)
                .map(verification -> verification.getVerifiedAt() == null)
                .orElse(false);
    }
}
