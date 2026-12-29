package com.openframe.api.mapper;

import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventFilterInput;
import com.openframe.graphql.relay.InvalidRelayIdException;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GraphQLAuditEventMapperTest {

    private static final RelayIdCodec CODEC = new RelayIdCodec();

    private GraphQLAuditEventMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new GraphQLAuditEventMapperImpl();
        ReflectionTestUtils.setField(mapper, "relayIdCodec", CODEC);
    }

    static Stream<Arguments> idsOfAnotherType() {
        String ticketId = CODEC.encode(NodeType.TICKET, "ticket-1");
        return Stream.of(
                Arguments.of(filter(input -> input.setOrganizationIds(List.of(ticketId))),
                        "Expected a Organization id, got Ticket"),
                Arguments.of(filter(input -> input.setDeviceIds(List.of(ticketId))),
                        "Expected a Machine id, got Ticket"),
                Arguments.of(filter(input -> input.setParentEventId(ticketId)),
                        "Expected a AuditEvent or AuditEventDetails id, got Ticket"));
    }

    private static AuditEventFilterInput filter(Consumer<AuditEventFilterInput> setter) {
        AuditEventFilterInput input = new AuditEventFilterInput();
        setter.accept(input);
        return input;
    }

    @ParameterizedTest
    @MethodSource("idsOfAnotherType")
    void toFilterCriteria_idOfAnotherType_isRefused(AuditEventFilterInput filter, String expectedMessage) {
        assertThatThrownBy(() -> mapper.toFilterCriteria(filter, null))
                .isInstanceOf(InvalidRelayIdException.class)
                .hasMessage(expectedMessage);
    }

    @Test
    void toFilterCriteria_parentEvent_isTheStoredId() {
        // setup
        String parentEventId = CODEC.encode(NodeType.AUDIT_EVENT, "event-1");
        AuditEventFilterInput filter = filter(input -> input.setParentEventId(parentEventId));

        // execution
        AuditEventFilterCriteria criteria = mapper.toFilterCriteria(filter, null);

        // verifications
        assertThat(criteria.getParentEventIds()).containsExactly("event-1");
    }

    @Test
    void toFilterCriteria_rootEvent_isTheStoredId() {
        // setup
        String rootEventId = CODEC.encode(NodeType.AUDIT_EVENT, "event-1");
        AuditEventFilterInput filter = filter(input -> input.setRootEventId(rootEventId));

        // execution
        AuditEventFilterCriteria criteria = mapper.toFilterCriteria(filter, null);

        // verifications
        assertThat(criteria.getRootEventIds()).containsExactly("event-1");
    }

    @Test
    void toFilterCriteria_noParentEvent_doesNotFilterByIt() {
        // setup
        AuditEventFilterInput filter = new AuditEventFilterInput();

        // execution
        AuditEventFilterCriteria criteria = mapper.toFilterCriteria(filter, null);

        // verifications
        assertThat(criteria.getParentEventIds()).isNull();
    }

    @ParameterizedTest
    @EnumSource(names = {"AUDIT_EVENT", "AUDIT_EVENT_DETAILS"})
    void toEventId_idOfEitherForm_isTheStoredId(NodeType form) {
        assertThat(mapper.toEventId(CODEC.encode(form, "event-1"))).isEqualTo("event-1");
    }
}
