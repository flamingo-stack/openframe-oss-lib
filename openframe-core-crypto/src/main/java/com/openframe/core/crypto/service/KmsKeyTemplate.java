package com.openframe.core.crypto.service;

/**
 * The name of a tenant's Cloud KMS key, built by putting the tenant id into a template. A template without a
 * scheme is a Cloud KMS resource name and gets {@code gcp-kms://}.
 */
record KmsKeyTemplate(String template) {

    static final String TENANT_PLACEHOLDER = "{tenantId}";
    private static final String SCHEME_SEPARATOR = "://";
    private static final String GCP_KMS_SCHEME = "gcp-kms://";

    KmsKeyTemplate {
        if (template == null || template.isBlank()) {
            throw new IllegalArgumentException("Cloud KMS key template is required");
        }
        if (!template.contains(TENANT_PLACEHOLDER)) {
            throw new IllegalArgumentException("Cloud KMS key template must contain " + TENANT_PLACEHOLDER);
        }
    }

    String keyUri(String tenantId) {
        String name = template.replace(TENANT_PLACEHOLDER, tenantId);
        return name.contains(SCHEME_SEPARATOR) ? name : GCP_KMS_SCHEME + name;
    }
}
