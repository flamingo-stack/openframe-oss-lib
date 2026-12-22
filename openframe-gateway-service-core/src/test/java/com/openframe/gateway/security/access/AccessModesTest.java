package com.openframe.gateway.security.access;

import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessModeOnCondition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.filter.reactive.ServerWebExchangeContextFilter;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The mode of a request: the tenant's own entry, else the global mode; and when the resolver must exist. */
class AccessModesTest {

    private static final String ENFORCED_TENANT = "tenant-5170-44";

    @ParameterizedTest(name = "namespace={0} -> {1}")
    @CsvSource({"tenant-5170-44, ENFORCE", "tenant-0, OFF", "<none>, OFF", "TENANT-5170-44, OFF"})
    void aTenantWithAnEntry_getsItsMode_everyOtherRequestTheGlobalOne(String namespace, AccessMode mode) {
        AccessModes modes = AccessModes.of(routing(true).withProperty("openframe.access.mode", "off")
                .withProperty("openframe.access.tenant-modes." + ENFORCED_TENANT, "enforce"));

        assertThat(modes.modeFor(exchange(namespace))).isEqualTo(mode);
        assertThat(modes.allOff()).isFalse();
        assertThat(modes.anyIn(AccessMode.ENFORCE)).isTrue();
    }

    @Test
    void withoutTenantRouting_theHeaderIsIgnored_aClientCannotPickItsMode() {
        AccessModes modes = AccessModes.of(routing(false).withProperty("openframe.access.mode", "enforce")
                .withProperty("openframe.access.tenant-modes.tenant-x", "off"));

        assertThat(modes.modeFor(exchange("tenant-x"))).isEqualTo(AccessMode.ENFORCE);
        assertThat(modes.anyIn(AccessMode.OFF)).isFalse();
    }

    @ParameterizedTest(name = "global={0} tenant={1}")
    @CsvSource({"<missing>, <missing>, OFF, OFF", "'', '', OFF, OFF", "shadow, '', SHADOW, OFF",
            "off, Shadow, OFF, SHADOW"})
    void missingOrBlankIsOff(String global, String tenant, AccessMode globalMode, AccessMode tenantMode) {
        MockEnvironment environment = routing(true);
        if (!"<missing>".equals(global)) {
            environment.setProperty("openframe.access.mode", global);
        }
        if (!"<missing>".equals(tenant)) {
            environment.setProperty("openframe.access.tenant-modes.tenant-a", tenant);
        }
        AccessModes modes = AccessModes.of(environment);

        assertThat(modes.global()).isEqualTo(globalMode);
        assertThat(modes.modeFor(exchange("tenant-a"))).isEqualTo(tenantMode);
    }

    @Test
    void current_readsTheExchangeFromTheReactorContext_elseTheGlobalMode() {
        AccessModes modes = AccessModes.of(routing(true)
                .withProperty("openframe.access.tenant-modes." + ENFORCED_TENANT, "enforce"));
        MockServerWebExchange exchange = exchange(ENFORCED_TENANT);

        AccessMode inRequest = new ServerWebExchangeContextFilter()
                .filter(exchange, ex -> modes.current().doOnNext(mode -> ex.getAttributes().put("mode", mode)).then())
                .then(Mono.fromSupplier(() -> (AccessMode) exchange.getAttribute("mode")))
                .block();

        assertThat(inRequest).isEqualTo(AccessMode.ENFORCE);
        assertThat(modes.current().block()).isEqualTo(AccessMode.OFF);
    }

    @ParameterizedTest(name = "global={0} tenant={1} -> on={2}")
    @CsvSource({"off, enforce, true", "off, shadow, true", "off, off, false", "<missing>, '', false",
            "shadow, off, true"})
    void theResolverExistsAsSoonAsOneTenantIsOn(String global, String tenant, boolean on) {
        MockEnvironment environment = new MockEnvironment();
        if (!"<missing>".equals(global)) {
            environment.setProperty("openframe.access.mode", global);
        }
        environment.setProperty("openframe.access.tenant-modes.tenant-a", tenant);
        ConditionContext context = mock(ConditionContext.class);
        when(context.getEnvironment()).thenReturn(environment);

        assertThat(new AccessModeOnCondition().matches(context, null)).isEqualTo(on);
    }

    private static MockEnvironment routing(boolean enabled) {
        return new MockEnvironment().withProperty("openframe.gateway.tenant-routing.enabled", String.valueOf(enabled));
    }

    private static MockServerWebExchange exchange(String namespace) {
        MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.get("/api/graphql");
        if (!"<none>".equals(namespace)) {
            request.header("X-Tenant-Ns", namespace);
        }
        return MockServerWebExchange.from(request);
    }
}
