package com.openframe.authz.keys.signing;

import static org.springframework.util.StringUtils.hasText;

/** The name of a tenant's Cloud KMS signing key: the template with the tenant id put in. */
public record SigningKeyTemplate(String template) {

    static final String TENANT_PLACEHOLDER = "{tenantId}";

    public SigningKeyTemplate {
        if (!hasText(template)) {
            throw new IllegalArgumentException("security.signing.kms-key-template is required with KMS signing on");
        }
        if (!template.contains(TENANT_PLACEHOLDER)) {
            throw new IllegalArgumentException("security.signing.kms-key-template must contain " + TENANT_PLACEHOLDER);
        }
    }

    /** Fails unless the template names a key per tenant. */
    static void requireValid(String template) {
        new SigningKeyTemplate(template);
    }

    public String keyName(String tenantId) {
        return template.replace(TENANT_PLACEHOLDER, tenantId);
    }
}
