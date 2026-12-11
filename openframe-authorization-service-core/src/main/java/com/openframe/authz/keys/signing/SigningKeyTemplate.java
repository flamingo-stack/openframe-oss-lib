package com.openframe.authz.keys.signing;

/** The name of a tenant's Cloud KMS signing key: the template with the tenant id put in. */
public record SigningKeyTemplate(String template) {

    static final String TENANT_PLACEHOLDER = "{tenantId}";

    public SigningKeyTemplate {
        if (template == null || template.isBlank()) {
            throw new IllegalArgumentException("security.signing.kms-key-template is required with KMS signing on");
        }
        if (!template.contains(TENANT_PLACEHOLDER)) {
            throw new IllegalArgumentException("security.signing.kms-key-template must contain " + TENANT_PLACEHOLDER);
        }
    }

    public String keyName(String tenantId) {
        return template.replace(TENANT_PLACEHOLDER, tenantId);
    }
}
