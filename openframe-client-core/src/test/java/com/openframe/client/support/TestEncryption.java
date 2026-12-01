package com.openframe.client.support;

import com.openframe.core.crypto.kms.FakeKmsClient;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.service.TenantIdProvider;


import static com.openframe.core.crypto.service.SecretPurpose.SCRIPT_ENV_VAR;

// one test keyset for every test that seals or reveals secrets; the pod belongs to TENANT
public final class TestEncryption {

    public static final String TENANT = "tenant-1";
    public static final EncryptionContext SCRIPT_CONTEXT = EncryptionContext.forTenant(TENANT, SCRIPT_ENV_VAR);
    public static final EncryptionService SERVICE = tinkService();

    private TestEncryption() {
    }

    public static EncryptionService tinkService() {
        return EncryptionService.withKms(new FakeKmsClient(), "fake-kms://tenant-{tenantId}", true, null, null);
    }

    public static TenantIdProvider tenant() {
        return tenant(TENANT);
    }

    public static TenantIdProvider tenant(String tenantId) {
        return () -> tenantId;
    }

    // a script secret as this pod stores it
    public static String seal(String plain) {
        return SERVICE.encrypt(plain, SCRIPT_CONTEXT);
    }

    public static String reveal(String ciphertext) {
        return SERVICE.decrypt(ciphertext, SCRIPT_CONTEXT);
    }
}
