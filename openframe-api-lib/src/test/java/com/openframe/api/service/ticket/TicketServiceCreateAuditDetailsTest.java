package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.Audited;
import com.openframe.audit.DetailExpression;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// Evaluates the real @Audited details of createTicket, so a link missing from the audit entry shows here.
class TicketServiceCreateAuditDetailsTest {

    private static final String INSIGHT_ID = "76a7482b-6daa-3354-8671-d41d70d51abb";
    private static final String INSIGHT_GROUP_ID = "6b15f0a683bddf2060dcdbe6";

    private final AuditExpressions expressions = new AuditExpressions(new RelayIdCodec());

    private Method createTicket;
    private List<DetailExpression> details;
    private AuthPrincipal admin;

    @BeforeEach
    void setUp() throws NoSuchMethodException {
        createTicket = TicketService.class.getMethod("createTicket", AuthPrincipal.class, CreateTicketInput.class);
        Audited audited = createTicket.getAnnotation(Audited.class);
        details = DetailExpression.allOf(audited);
        admin = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();
    }

    @Test
    void createTicket_refusedWhileFiledFromAnInsightGroup_auditsTheAskedGroup() {
        // setup
        CreateTicketInput input = CreateTicketInput.builder().title("Firewall off").insightGroupId(INSIGHT_GROUP_ID).build();

        // execution
        Map<String, Object> recorded = detailsOf(input, null);

        // verifications
        assertThat(recorded).containsEntry("insightGroupIds", List.of(INSIGHT_GROUP_ID));
    }

    @Test
    void createTicket_refusedWhileFiledFromAnInsight_auditsTheAskedInsightOnly() {
        // setup
        CreateTicketInput input = CreateTicketInput.builder().title("Disk almost full").insightId(INSIGHT_ID).build();

        // execution
        Map<String, Object> recorded = detailsOf(input, null);

        // verifications
        assertThat(recorded).containsEntry("insightIds", List.of(INSIGHT_ID));
        assertThat((List<?>) recorded.get("insightGroupIds")).containsOnlyNulls();
    }

    @Test
    void createTicket_refusedWithARequester_auditsTheAskedPerson() {
        // setup
        CreateTicketInput input = CreateTicketInput.builder().title("Printer").requesterId("profile-1").build();

        // execution
        Map<String, Object> recorded = detailsOf(input, null);

        // verifications
        assertThat(recorded).containsEntry("requesterId", "profile-1");
    }

    @Test
    void createTicket_createdFromAnInsightGroup_leavesTheGroupToItsLinkEvent() {
        // setup
        CreateTicketInput input = CreateTicketInput.builder().title("Firewall off").insightGroupId(INSIGHT_GROUP_ID).build();
        Ticket created = Ticket.builder().id("ticket-1").build();

        // execution
        Map<String, Object> recorded = detailsOf(input, created);

        // verifications
        assertThat(recorded).doesNotContainKey("insightGroupIds");
    }

    private Map<String, Object> detailsOf(CreateTicketInput input, Ticket created) {
        Object[] arguments = {admin, input};
        return expressions.details(details, createTicket, arguments, created);
    }
}
