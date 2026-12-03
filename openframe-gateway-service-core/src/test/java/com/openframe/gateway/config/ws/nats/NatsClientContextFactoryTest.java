package com.openframe.gateway.config.ws.nats;

import com.openframe.gateway.config.ws.RequestJwtClaimsReader;
import com.openframe.gateway.config.ws.nats.policy.NatsSubjectPolicyFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.util.context.Context;

import java.util.List;
import java.util.Optional;

import static com.openframe.gateway.tenant.TenantRoutingHeaders.TENANT_NS_HEADER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NatsClientContextFactoryTest {

    private static final String MACHINE_ID = "m-1";
    private static final String USER_ID = "u-1";
    private static final String TENANT_ID = "tenant-1";
    private static final String PATH = "/ws/nats";
    private static final List<String> AGENT_ROLES = List.of("AGENT");
    private static final List<String> ADMIN_ROLES = List.of("ADMIN", "USER");
    private static final String BEARER_TOKEN = "eyJhbGciOiJub25lIn0.eyJtYWNoaW5lX2lkIjoibS0xIn0.";
    private static final String TENANT_NS = "tenant-ns-1";

    @Mock private RequestJwtClaimsReader requestJwtClaimsReader;
    @Mock private ServerWebExchange exchange;

    private NatsClientContextFactory factory;

    @BeforeEach
    void setUp() {
        NatsSubjectPolicyFactory policyFactory = new NatsSubjectPolicyFactory(new NatsSubjectFilterProperties(), List.of());
        factory = new NatsClientContextFactory(requestJwtClaimsReader, policyFactory);
    }

    @Test
    void create_agentTokenWithMachineId_deviceContextScopedToTheMachine() {
        // setup
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(AGENT_ROLES);
        when(requestJwtClaimsReader.getMachineId(exchange)).thenReturn(Optional.of(MACHINE_ID));

        // execution
        NatsClientContext context = factory.create(exchange, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context.getIdentity()).isEqualTo(NatsClientIdentity.device(MACHINE_ID));
        assertThat(context.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(context.getPath()).isEqualTo(PATH);
        assertThat(context.getPolicy().allowsSubscribe("machine.m-1.command-execution")).isTrue();
        assertThat(context.getConsumerRegistry()).isNotNull();
        verify(requestJwtClaimsReader, never()).getUserId(exchange);
    }

    @Test
    void create_adminToken_userContextScopedToTheUser() {
        // setup
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(ADMIN_ROLES);
        when(requestJwtClaimsReader.getUserId(exchange)).thenReturn(USER_ID);

        // execution
        NatsClientContext context = factory.create(exchange, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context.getIdentity()).isEqualTo(NatsClientIdentity.user(USER_ID));
        assertThat(context.isDevice()).isFalse();
        assertThat(context.getPolicy().allowsSubscribe("user.u-1.notification")).isTrue();
        verify(requestJwtClaimsReader, never()).getMachineId(exchange);
    }

    @Test
    void create_agentTokenWithoutMachineId_throwsInsteadOfBecomingAUser() {
        // setup
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(AGENT_ROLES);
        when(requestJwtClaimsReader.getMachineId(exchange)).thenReturn(Optional.empty());

        // execution
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> factory.create(exchange, PATH, TENANT_ID, Context.empty()));

        // verifications
        assertThat(exception.getMessage()).contains("machine_id");
        verify(requestJwtClaimsReader, never()).getUserId(exchange);
    }

    @Test
    void create_tokenWithoutDeviceOrAdminRole_throws() {
        // setup
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(List.of("SUPPORT"));

        // execution
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> factory.create(exchange, PATH, TENANT_ID, Context.empty()));

        // verifications
        assertThat(exception.getMessage()).contains("AGENT").contains("ADMIN");
    }

    @Test
    void create_userIdThatIsNotOneSubjectToken_throws() {
        // setup
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(ADMIN_ROLES);
        when(requestJwtClaimsReader.getUserId(exchange)).thenReturn("semen@flamingo.cx");

        // execution
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> factory.create(exchange, PATH, TENANT_ID, Context.empty()));

        // verifications
        assertThat(exception.getMessage()).contains("literal NATS token");
    }

    @Test
    void create_keepsBearerAndTenantNs() {
        // setup
        MockServerWebExchange upgrade = MockServerWebExchange.from(MockServerHttpRequest.get(PATH)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + BEARER_TOKEN)
                .header(TENANT_NS_HEADER, TENANT_NS));
        when(requestJwtClaimsReader.getRoles(upgrade)).thenReturn(AGENT_ROLES);
        when(requestJwtClaimsReader.getMachineId(upgrade)).thenReturn(Optional.of(MACHINE_ID));

        // execution
        NatsClientContext context = factory.create(upgrade, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context)
                .extracting(NatsClientContext::getBearerToken, NatsClientContext::getTenantNamespace)
                .containsExactly(BEARER_TOKEN, TENANT_NS);
    }

    @Test
    void create_noAuthorizationOrNs_nullFields() {
        // setup
        MockServerWebExchange upgrade = MockServerWebExchange.from(MockServerHttpRequest.get(PATH));
        when(requestJwtClaimsReader.getRoles(upgrade)).thenReturn(AGENT_ROLES);
        when(requestJwtClaimsReader.getMachineId(upgrade)).thenReturn(Optional.of(MACHINE_ID));

        // execution
        NatsClientContext context = factory.create(upgrade, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context)
                .extracting(NatsClientContext::getBearerToken, NatsClientContext::getTenantNamespace)
                .containsExactly(null, null);
    }
}
