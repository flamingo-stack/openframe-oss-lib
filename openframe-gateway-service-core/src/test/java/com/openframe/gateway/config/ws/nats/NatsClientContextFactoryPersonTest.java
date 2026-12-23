package com.openframe.gateway.config.ws.nats;

import com.openframe.gateway.config.ws.RequestJwtClaimsReader;
import com.openframe.gateway.config.ws.nats.policy.NatsSubjectPolicyFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.util.context.Context;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NatsClientContextFactoryPersonTest {

    private static final String MACHINE_ID = "m-1";
    private static final String USER_ID = "u-1";
    private static final String TENANT_ID = "tenant-1";
    private static final String PATH = "/ws/nats";
    private static final String PERSON_ID = "profile-1";
    private static final String PERSON_SESSION_ID = "session-1";
    private static final List<String> AGENT_ROLES = List.of("AGENT");
    private static final List<String> ADMIN_ROLES = List.of("ADMIN");

    @Mock
    private RequestJwtClaimsReader requestJwtClaimsReader;

    private NatsClientContextFactory factory;

    @BeforeEach
    void setUp() {
        NatsSubjectPolicyFactory policyFactory = new NatsSubjectPolicyFactory(new NatsSubjectFilterProperties(), List.of());
        factory = new NatsClientContextFactory(requestJwtClaimsReader, policyFactory);
    }

    @Test
    void create_deviceWithAPersonMarkedOnTheExchange_personAndSessionPinnedOnTheContext() {
        // setup
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(PATH));
        NatsClientPerson person = new NatsClientPerson(PERSON_ID, PERSON_SESSION_ID);
        exchange.getAttributes().put(NatsClientPerson.EXCHANGE_ATTRIBUTE, person);
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(AGENT_ROLES);
        when(requestJwtClaimsReader.getMachineId(exchange)).thenReturn(Optional.of(MACHINE_ID));

        // execution
        NatsClientContext context = factory.create(exchange, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context)
                .extracting(NatsClientContext::getPersonId, NatsClientContext::getPersonSessionId)
                .containsExactly(PERSON_ID, PERSON_SESSION_ID);
    }

    @Test
    void create_deviceWithNoPersonMarkedOnTheExchange_nobodyPinned() {
        // setup
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(PATH));
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(AGENT_ROLES);
        when(requestJwtClaimsReader.getMachineId(exchange)).thenReturn(Optional.of(MACHINE_ID));

        // execution
        NatsClientContext context = factory.create(exchange, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context)
                .extracting(NatsClientContext::getPersonId, NatsClientContext::getPersonSessionId)
                .containsExactly(null, null);
    }

    @Test
    void create_clientSendsPersonHeadersAndNothingIsMarkedOnTheExchange_nobodyPinned() {
        // setup
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(PATH)
                .header("X-Person-Id", "victim-profile")
                .header("X-Person-Session-Id", "victim-session"));
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(AGENT_ROLES);
        when(requestJwtClaimsReader.getMachineId(exchange)).thenReturn(Optional.of(MACHINE_ID));

        // execution
        NatsClientContext context = factory.create(exchange, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context)
                .extracting(NatsClientContext::getPersonId, NatsClientContext::getPersonSessionId)
                .containsExactly(null, null);
    }

    @Test
    void create_clientSendsOtherPersonHeadersThanThePersonMarkedOnTheExchange_markedPersonPinned() {
        // setup
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(PATH)
                .header("X-Person-Id", "victim-profile")
                .header("X-Person-Session-Id", "victim-session"));
        NatsClientPerson person = new NatsClientPerson(PERSON_ID, PERSON_SESSION_ID);
        exchange.getAttributes().put(NatsClientPerson.EXCHANGE_ATTRIBUTE, person);
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(AGENT_ROLES);
        when(requestJwtClaimsReader.getMachineId(exchange)).thenReturn(Optional.of(MACHINE_ID));

        // execution
        NatsClientContext context = factory.create(exchange, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context)
                .extracting(NatsClientContext::getPersonId, NatsClientContext::getPersonSessionId)
                .containsExactly(PERSON_ID, PERSON_SESSION_ID);
    }

    @ParameterizedTest
    @CsvSource(value = {
            "profile-1,",
            "profile-1,''",
            "profile-1,' '",
            ",session-1",
            "'',session-1",
            "' ',session-1",
            ","
    })
    void create_markedPersonLacksTheProfileOrTheSession_nobodyPinned(String personId, String personSessionId) {
        // setup
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(PATH));
        NatsClientPerson incompletePerson = new NatsClientPerson(personId, personSessionId);
        exchange.getAttributes().put(NatsClientPerson.EXCHANGE_ATTRIBUTE, incompletePerson);
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(AGENT_ROLES);
        when(requestJwtClaimsReader.getMachineId(exchange)).thenReturn(Optional.of(MACHINE_ID));

        // execution
        NatsClientContext context = factory.create(exchange, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context)
                .extracting(NatsClientContext::getPersonId, NatsClientContext::getPersonSessionId)
                .containsExactly(null, null);
    }

    @Test
    void create_attributeHoldsSomethingElseThanAPerson_nobodyPinnedAndTheContextStillBuilt() {
        // setup
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(PATH));
        exchange.getAttributes().put(NatsClientPerson.EXCHANGE_ATTRIBUTE, PERSON_ID);
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(AGENT_ROLES);
        when(requestJwtClaimsReader.getMachineId(exchange)).thenReturn(Optional.of(MACHINE_ID));

        // execution
        NatsClientContext context = factory.create(exchange, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context)
                .extracting(NatsClientContext::getClientId, NatsClientContext::getPersonId, NatsClientContext::getPersonSessionId)
                .containsExactly(MACHINE_ID, null, null);
    }

    @Test
    void create_staffUserWithAPersonMarkedOnTheExchange_nobodyPinnedBecauseOnlyADeviceCarriesAPerson() {
        // setup
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(PATH));
        NatsClientPerson person = new NatsClientPerson(PERSON_ID, PERSON_SESSION_ID);
        exchange.getAttributes().put(NatsClientPerson.EXCHANGE_ATTRIBUTE, person);
        when(requestJwtClaimsReader.getRoles(exchange)).thenReturn(ADMIN_ROLES);
        when(requestJwtClaimsReader.getUserId(exchange)).thenReturn(USER_ID);

        // execution
        NatsClientContext context = factory.create(exchange, PATH, TENANT_ID, Context.empty());

        // verifications
        assertThat(context)
                .extracting(NatsClientContext::getClientId, NatsClientContext::getPersonId, NatsClientContext::getPersonSessionId)
                .containsExactly(USER_ID, null, null);
    }
}
