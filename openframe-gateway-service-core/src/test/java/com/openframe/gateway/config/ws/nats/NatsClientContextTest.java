package com.openframe.gateway.config.ws.nats;

import org.junit.jupiter.api.Test;
import reactor.util.context.Context;

import static org.assertj.core.api.Assertions.assertThat;

class NatsClientContextTest {

    private static final String MACHINE_ID = "m-1";
    private static final String TENANT_ID = "tenant-1";
    private static final String TENANT_NS = "tenant-ns-1";
    private static final String PATH = "/ws/nats";
    private static final String BEARER_TOKEN = "eyJhbGciOiJub25lIn0.eyJtYWNoaW5lX2lkIjoibS0xIn0.";

    @Test
    void toString_doesNotContainBearer() {
        // setup
        NatsClientContext context = NatsClientContext.builder()
                .identity(NatsClientIdentity.device(MACHINE_ID))
                .tenantId(TENANT_ID)
                .path(PATH)
                .reactorContext(Context.empty())
                .bearerToken(BEARER_TOKEN)
                .tenantNamespace(TENANT_NS)
                .build();

        // execution
        String rendered = context.toString();

        // verifications
        assertThat(rendered)
                .contains(MACHINE_ID)
                .doesNotContain(BEARER_TOKEN)
                .doesNotContain(TENANT_NS);
    }
}
