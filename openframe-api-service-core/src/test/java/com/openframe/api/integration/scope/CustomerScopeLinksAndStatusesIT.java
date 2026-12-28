package com.openframe.api.integration.scope;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.ticket.DeleteTicketStatusInput;
import com.openframe.api.exception.ticket.TicketStatusInUseException;
import com.openframe.api.integration.BaseMongoIntegrationTest;
import com.openframe.api.integration.support.CustomerScopeIntegrationTestApplication;
import com.openframe.api.security.AccessAuthentications;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.ticket.TicketStatusService;
import com.openframe.data.document.assignment.AssignmentItemType;
import com.openframe.data.document.assignment.AssignmentTargetType;
import com.openframe.data.document.assignment.ItemAssignment;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.repository.ticket.TicketStatusDefinitionRepository;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Date;
import java.util.List;
import java.util.Map;

import static com.openframe.api.integration.support.CustomerScopeIntegrationTestApplication.TENANT_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Customer A and customer B in one tenant, and a person limited to A under {@code openframe.access.mode=enforce}:
 * an article's links to B are neither listed, counted nor removed by that person, and deleting a ticket status
 * counts and moves B's tickets too without telling how many B has. A person with every customer is unchanged.
 */
@SpringBootTest(
        classes = CustomerScopeIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "openframe.tenant-isolation.enabled=true")
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class CustomerScopeLinksAndStatusesIT extends BaseMongoIntegrationTest {

    private static final String ORG_A = "org-a";
    private static final String ORG_B = "org-b";
    private static final String ARTICLE = "article-1";
    private static final AssignmentItemType ARTICLE_TYPE = AssignmentItemType.KNOWLEDGE_ARTICLE;
    private static final AuthPrincipal ADMIN = AuthPrincipal.builder().id("u-admin").actorType(ActorType.ADMIN).build();

    @Autowired
    private AssignmentService assignmentService;

    @Autowired
    private TicketStatusService ticketStatusService;

    @Autowired
    private TicketStatusDefinitionRepository statusRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void seed() {
        SecurityContextHolder.clearContext();
        for (String collection : List.of("organizations", "machines", "tickets", "item_assignments", "ticket_statuses")) {
            mongoTemplate.remove(new Query(), collection);
        }
        organization(ORG_A, "Customer A");
        organization(ORG_B, "Customer B");
        machine("device-a", ORG_A);
        machine("device-b", ORG_B);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Given an article linked to A and B, when the person limited to A lists, counts and saves its customers, then B is neither listed nor counted and its link is kept")
    void articleLinkedToAAndB_limitedPersonSeesAndReplacesOnlyA() {
        linkToCustomers(ORG_A, ORG_B);
        linkToDevices("device-a", "device-b");

        limitedToA();

        CountedGenericQueryResult<ItemAssignment> customers = list(AssignmentTargetType.ORGANIZATION);
        assertThat(customers.getItems()).extracting(ItemAssignment::getTargetId).containsExactly(ORG_A);
        assertThat(customers.getFilteredCount()).isEqualTo(1);
        assertThat(list(AssignmentTargetType.DEVICE).getItems()).extracting(ItemAssignment::getTargetId)
                .containsExactly("device-a");
        assertThat(assignmentService.countAssignmentsByTargetType(ARTICLE))
                .isEqualTo(Map.of(AssignmentTargetType.ORGANIZATION, 1L, AssignmentTargetType.DEVICE, 1L));

        // The form sends what the person sees, without A now: only A goes, B stays.
        assignmentService.replaceAssignments(ARTICLE, ARTICLE_TYPE, AssignmentTargetType.ORGANIZATION, List.of());
        assignmentService.unassignAllByType(ARTICLE, AssignmentTargetType.DEVICE);

        SecurityContextHolder.clearContext();
        assertThat(storedTargets(AssignmentTargetType.ORGANIZATION)).containsExactly(ORG_B);
        assertThat(storedTargets(AssignmentTargetType.DEVICE)).containsExactly("device-b");
    }

    @Test
    @DisplayName("Given an article linked to A and B, when a person with every customer lists, counts and saves only A, then both are listed and counted and B is removed, as today")
    void articleLinkedToAAndB_personWithEveryCustomerIsUnchanged() {
        linkToCustomers(ORG_A, ORG_B);

        everyCustomer();

        CountedGenericQueryResult<ItemAssignment> customers = list(AssignmentTargetType.ORGANIZATION);
        assertThat(customers.getItems()).extracting(ItemAssignment::getTargetId).containsExactlyInAnyOrder(ORG_A, ORG_B);
        assertThat(customers.getFilteredCount()).isEqualTo(2);
        assertThat(assignmentService.countAssignmentsByTargetType(ARTICLE))
                .isEqualTo(Map.of(AssignmentTargetType.ORGANIZATION, 2L));

        assignmentService.replaceAssignments(ARTICLE, ARTICLE_TYPE, AssignmentTargetType.ORGANIZATION, List.of(ORG_A));

        assertThat(storedTargets(AssignmentTargetType.ORGANIZATION)).containsExactly(ORG_A);
    }

    @Test
    @DisplayName("Given a status used only by B's tickets, when the person limited to A deletes it without a replacement, then it is in use with no count; with one, B's tickets move too")
    void statusUsedOnlyByB_limitedPersonMustReplaceAndMovesEveryTicket() {
        String custom = status("Waiting on vendor", TicketStatusKind.CUSTOM);
        String open = status("Open", TicketStatusKind.TECH_REQUIRED);
        ticket("t-b1", ORG_B, custom);
        ticket("t-b2", ORG_B, custom);

        limitedToA();

        assertThatThrownBy(() -> ticketStatusService.delete(ADMIN, delete(custom, null)))
                .isInstanceOf(TicketStatusInUseException.class)
                .satisfies(refusal -> assertThat(((TicketStatusInUseException) refusal).getExtensions())
                        .containsEntry("statusId", custom)
                        .doesNotContainKey("affectedTicketCount"));
        assertThat(statusRepository.findById(custom)).isPresent();

        ticketStatusService.delete(ADMIN, delete(custom, open));

        SecurityContextHolder.clearContext();
        assertThat(statusRepository.findById(custom)).isEmpty();
        assertThat(ticketStatuses()).containsExactly(open, open);
    }

    @Test
    @DisplayName("Given a status used by one A ticket only, when the person limited to A deletes it without a replacement, then the refusal tells the count, since they see every ticket on it")
    void statusUsedOnlyByA_limitedPersonIsToldTheCount() {
        String custom = status("Waiting on vendor", TicketStatusKind.CUSTOM);
        ticket("t-a1", ORG_A, custom);

        limitedToA();

        assertThatThrownBy(() -> ticketStatusService.delete(ADMIN, delete(custom, null)))
                .isInstanceOf(TicketStatusInUseException.class)
                .satisfies(refusal -> assertThat(((TicketStatusInUseException) refusal).getExtensions())
                        .containsEntry("affectedTicketCount", 1L));
    }

    @Test
    @DisplayName("Given a status used by A and B tickets, when a person with every customer deletes it without a replacement, then the refusal tells both, as today")
    void statusUsedByAAndB_personWithEveryCustomerIsToldTheTotal() {
        String custom = status("Waiting on vendor", TicketStatusKind.CUSTOM);
        ticket("t-a1", ORG_A, custom);
        ticket("t-b1", ORG_B, custom);

        everyCustomer();

        assertThatThrownBy(() -> ticketStatusService.delete(ADMIN, delete(custom, null)))
                .isInstanceOf(TicketStatusInUseException.class)
                .satisfies(refusal -> assertThat(((TicketStatusInUseException) refusal).getExtensions())
                        .containsEntry("affectedTicketCount", 2L));
    }

    private CountedGenericQueryResult<ItemAssignment> list(AssignmentTargetType targetType) {
        return assignmentService.queryAssignments(ARTICLE, targetType,
                CursorPaginationCriteria.builder().limit(10).build(), null, null);
    }

    private void linkToCustomers(String... organizationIds) {
        for (String organizationId : organizationIds) {
            link(AssignmentTargetType.ORGANIZATION, organizationId);
        }
    }

    private void linkToDevices(String... machineIds) {
        for (String machineId : machineIds) {
            link(AssignmentTargetType.DEVICE, machineId);
        }
    }

    private void link(AssignmentTargetType targetType, String targetId) {
        mongoTemplate.insert(new Document("tenantId", TENANT_ID).append("itemId", ARTICLE)
                .append("itemType", ARTICLE_TYPE.name()).append("targetType", targetType.name())
                .append("targetId", targetId).append("displayName", targetId).append("createdAt", new Date()),
                "item_assignments");
    }

    private List<String> storedTargets(AssignmentTargetType targetType) {
        Query query = new Query(Criteria.where("itemId").is(ARTICLE).and("targetType").is(targetType));
        return mongoTemplate.find(query, Document.class, "item_assignments").stream()
                .map(link -> link.getString("targetId"))
                .toList();
    }

    private List<String> ticketStatuses() {
        return mongoTemplate.find(new Query(), Document.class, "tickets").stream()
                .map(ticket -> ticket.getString("statusId"))
                .toList();
    }

    private static DeleteTicketStatusInput delete(String id, String replacementId) {
        DeleteTicketStatusInput input = new DeleteTicketStatusInput();
        input.setId(id);
        input.setReplacementStatusId(replacementId);
        return input;
    }

    private String status(String name, TicketStatusKind kind) {
        String id = new ObjectId().toHexString();
        mongoTemplate.insert(new Document("_id", new ObjectId(id)).append("tenantId", TENANT_ID).append("name", name)
                .append("kind", kind.name()).append("position", "0|i0000:"), "ticket_statuses");
        return id;
    }

    private void organization(String organizationId, String name) {
        mongoTemplate.insert(new Document("tenantId", TENANT_ID).append("organizationId", organizationId)
                .append("name", name), "organizations");
    }

    private void machine(String machineId, String organizationId) {
        mongoTemplate.insert(new Document("tenantId", TENANT_ID).append("machineId", machineId)
                .append("organizationId", organizationId).append("hostname", machineId), "machines");
    }

    private void ticket(String id, String organizationId, String statusId) {
        mongoTemplate.insert(new Document("_id", id).append("tenantId", TENANT_ID).append("ticketNumber", id.hashCode())
                .append("organizationId", organizationId).append("statusId", statusId)
                .append("statusKind", TicketStatusKind.CUSTOM.name()).append("title", id), "tickets");
    }

    private static void limitedToA() {
        SecurityContextHolder.getContext().setAuthentication(AccessAuthentications.enforce("u-tech-a", "technician",
                AccessLevels.highest(), AccessAuthentications.customers(ORG_A)));
    }

    private static void everyCustomer() {
        SecurityContextHolder.getContext().setAuthentication(AccessAuthentications.enforce("u-admin", BuiltInRole.ADMIN));
    }
}
