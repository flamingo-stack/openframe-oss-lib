package com.openframe.gateway.config.ws.nats.session;

import com.openframe.gateway.config.ws.RequestJwtClaimsReader;
import com.openframe.gateway.config.ws.nats.NatsClientContext;
import com.openframe.gateway.config.ws.nats.NatsClientContextFactory;
import com.openframe.gateway.config.ws.nats.NatsClientIdentity;
import com.openframe.gateway.config.ws.nats.NatsSubjectFilterProperties;
import com.openframe.gateway.config.ws.nats.policy.NatsSubjectPolicyFactory;
import com.openframe.gateway.config.ws.nats.protocol.NatsControlLineParser;
import com.openframe.gateway.config.ws.nats.validation.NatsCommandValidationService;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.util.context.Context;

import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

/**
 * A person below Admin (Technician, Read-only, a custom role) reaches NATS with a token whose {@code roles} is empty.
 * With the real claims reader, policy factory and filter, they get the user policy scoped to their own id, observing
 * or enforcing, and never the unidentified relay.
 */
class NatsPersonBelowAdminTest {

    private static final String NATS_PATH = "/ws/nats";
    private static final String TENANT = "tenant-1";
    private static final String TECHNICIAN = "6650c0ffee0000000000aa01";
    private static final String OTHER_USER = "6650c0ffee0000000000aa02";

    @ParameterizedTest(name = "subject filter enforce={0}")
    @ValueSource(booleans = {false, true})
    void aTokenWithoutRolesNamingAPerson_getsTheUserPolicyOfThatPerson(boolean enforce) {
        NatsSubjectFilterProperties properties = new NatsSubjectFilterProperties();
        properties.setEnabled(true);
        properties.setEnforce(enforce);
        NatsClientContextFactory factory = new NatsClientContextFactory(new RequestJwtClaimsReader(),
                new NatsSubjectPolicyFactory(properties, List.of()));
        NatsSubjectFilter filter = new NatsSubjectFilter(properties, factory, new NatsControlLineParser(),
                mock(NatsCommandValidationService.class), mock(GatewayTrafficMetrics.class), List.of());
        MockServerWebExchange exchange = natsExchange(personToken(TECHNICIAN));
        WebSocketSession session = mock(WebSocketSession.class);

        WebSocketSession decorated = filter.decorate(exchange, session, NATS_PATH, TENANT, Context.empty());
        NatsClientContext context = factory.create(exchange, NATS_PATH, TENANT, Context.empty());

        assertThat(filter.isEnabledFor(exchange)).isTrue();
        assertThat(decorated).isInstanceOf(NatsSubjectFilteringWebSocketSessionDecorator.class);
        verify(session, never()).close(any());
        assertThat(context.getIdentity()).isEqualTo(NatsClientIdentity.user(TECHNICIAN));
        assertThat(context.getPolicy().allowsSubscribe("user." + TECHNICIAN + ".notification")).isTrue();
        assertThat(context.getPolicy().allowsPublish("user." + TECHNICIAN + ".installed-agent")).isTrue();
        assertThat(context.getPolicy().allowsSubscribe("_INBOX.abc")).isTrue();
        assertThat(context.getPolicy().allowsSubscribe("user." + OTHER_USER + ".notification")).isFalse();
        assertThat(context.getPolicy().allowsSubscribe("user.*.notification")).isFalse();
        assertThat(context.getPolicy().allowsSubscribe("machine.m-1.command-execution")).isFalse();
        assertThat(context.getPolicy().allowsPublish("machine.m-1.command-execution")).isFalse();
    }

    /** What the auth server issues a Technician: their id and tenant, and no legacy role. */
    private static String personToken(String userId) {
        String unsigned = Jwts.builder()
                .setClaims(Map.of("sub", "technician@example.com", "userId", userId, "tenant_id", TENANT,
                        "roles", List.of()))
                .setExpiration(Date.from(Instant.now().plus(1, ChronoUnit.HOURS)))
                .compact();
        return "Bearer " + unsigned + "signature";
    }

    private static MockServerWebExchange natsExchange(String bearer) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(NATS_PATH).header(HttpHeaders.AUTHORIZATION, bearer).build());
        Route route = Route.async().id("nats_websocket_route").uri(URI.create("ws://nats:8080"))
                .predicate(request -> true).build();
        exchange.getAttributes().put(GATEWAY_ROUTE_ATTR, route);
        return exchange;
    }
}
