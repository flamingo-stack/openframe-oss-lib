package com.openframe.client.service.rmm.watchdog;

import com.google.crypto.tink.KeysetHandle;
import com.google.crypto.tink.aead.AeadConfig;
import com.google.crypto.tink.aead.PredefinedAeadParameters;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.document.rmm.script.ScriptEnvVar;
import com.openframe.data.nats.rmm.model.ScriptScheduleExecutionItem;
import com.openframe.data.nats.rmm.model.ScriptScheduleExecutionMessage;
import com.openframe.data.nats.rmm.publisher.ScriptScheduleNatsPublisher;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static com.openframe.core.crypto.service.SecretPurpose.SCRIPT_ENV_VAR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduleDeliveryRepublisherTest {

    private static final String TENANT_ID = "acme";
    private static final String MACHINE_ID = "machine-1";

    private final ObjectMapper objectMapper = new JsonMapper();
    private final ScriptScheduleNatsPublisher publisher = mock(ScriptScheduleNatsPublisher.class);
    private final EncryptionService encryption = tinkEncryption();
    private final TenantIdProvider tenantIdProvider = mock(TenantIdProvider.class);
    private final ScheduleDeliveryRepublisher republisher =
            new ScheduleDeliveryRepublisher(objectMapper, publisher, encryption, tenantIdProvider);

    private static EncryptionService tinkEncryption() {
        try {
            AeadConfig.register();
            return EncryptionService.withKeyset(KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM), true, null, null);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void republishSendsTheSecretToTheAgentInPlaintext() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        EncryptionContext context = EncryptionContext.forTenant(TENANT_ID, SCRIPT_ENV_VAR);
        ScriptEnvVar sealed = ScriptEnvVar.builder().name("TOKEN").value("s3cret").secret(true).build()
                .sealed(value -> encryption.encrypt(value, context));
        ScriptScheduleExecutionMessage stored = ScriptScheduleExecutionMessage.builder()
                .executionId("exec-1")
                .scripts(List.of(ScriptScheduleExecutionItem.builder().scriptId("script-1").envVars(List.of(sealed)).build()))
                .build();

        republisher.republish(MACHINE_ID, objectMapper.writeValueAsString(stored));

        ArgumentCaptor<ScriptScheduleExecutionMessage> sent = ArgumentCaptor.forClass(ScriptScheduleExecutionMessage.class);
        verify(publisher).publish(eq(MACHINE_ID), sent.capture());
        ScriptEnvVar envVar = sent.getValue().getScripts().getFirst().getEnvVars().getFirst();
        assertThat(envVar.getValue()).isEqualTo("s3cret");
        assertThat(envVar.isEncrypted()).isFalse();
    }
}
