package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketType;
import com.openframe.data.document.ticket.filter.TicketActivityCriteria;
import com.openframe.data.document.ticket.filter.TicketActivityFilter;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.ticket.publishing.TicketAggregateSpec;
import com.openframe.publishing.api.OutboxPublisher;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.openframe.data.document.ticket.Ticket;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class TicketRepositoryOperationsFilterTest {

    private static final Instant CUT_OFF = Instant.parse("2026-10-20T10:00:00Z");

    private static final String ESCALATED_BY_USER = "escalatedByUser";
    private static final String HAS_PENDING_APPROVAL = "hasPendingApproval";
    private static final String CREATION_SOURCE = "creationSource";
    private static final String TYPE = "type";
    private static final String EXTERNAL_SYSTEM = "externalRef.system";
    private static final String EXTERNAL_ID = "externalRef.externalId";
    private static final String OWNER_MACHINE_ID = "owner.machineId";
    private static final String OWNER_ORGANIZATION_ID = "owner.organizationId";
    private static final String REQUESTER_ACCOUNT_ID = "requester.accountId";
    private static final String CREATED_AT = "createdAt";
    private static final String ASSIGNED_TO = "assignedTo";
    private static final Set<String> ACCOUNT_IDS = Set.of("account-1", "account-2");

    @Mock private TenantAwareMongoTemplate mongoTemplate;
    @Mock private ObjectProvider<OutboxPublisher> outboxPublisher;
    @Mock private ObjectProvider<TicketAggregateSpec> ticketSpec;
    @Captor private ArgumentCaptor<Query> queryCaptor;
    @Captor private ArgumentCaptor<Update> updateCaptor;

    private TicketRepositoryOperationsImpl repository;

    @BeforeEach
    void setUp() {
        repository = new TicketRepositoryOperationsImpl(mongoTemplate, outboxPublisher, ticketSpec);
    }

    @Test
    void buildTicketQuery_requesterIds_combinedWithStatusAndCustomer() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder()
                .requesterIds(List.of("profile-1", "profile-folded"))
                .statusIds(List.of("st-open"))
                .organizationIds(List.of("org-1"))
                .build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query)
                .containsEntry("requesterPerson.profileId", new Document("$in", List.of("profile-1", "profile-folded")))
                .containsKeys("statusId", "organizationId");
    }

    @ParameterizedTest
    @NullAndEmptySource
    void buildTicketQuery_noRequesterIds_requesterNotNarrowed(List<String> requesterIds) {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().requesterIds(requesterIds).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey("requesterPerson.profileId");
    }

    @Test
    void buildTicketQuery_unassignedAlone_onlyTicketsWithNoAssignee() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().unassigned(true).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).containsEntry(ASSIGNED_TO, new Document("$in", Arrays.asList((Object) null)));
    }

    @Test
    void buildTicketQuery_unassignedWithAssignees_eitherGroup() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder()
                .assigneeIds(List.of("user-1"))
                .unassigned(true)
                .statusIds(List.of("st-open"))
                .build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query)
                .containsEntry(ASSIGNED_TO, new Document("$in", Arrays.asList(null, "user-1")))
                .containsKey("statusId");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = false)
    void buildTicketQuery_unassignedNotTrue_assigneesAsBefore(Boolean unassigned) {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().assigneeIds(List.of("user-1")).unassigned(unassigned).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).containsEntry(ASSIGNED_TO, new Document("$in", List.of("user-1")));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = false)
    void buildTicketQuery_unassignedNotTrueWithoutAssignees_assigneeNotNarrowed(Boolean unassigned) {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().unassigned(unassigned).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(ASSIGNED_TO);
    }

    @Test
    void buildTicketQuery_escalatedByUserTrue_onlyTicketsTheClientEscalated() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().escalatedByUser(true).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).containsEntry(ESCALATED_BY_USER, true);
    }

    // Tickets escalated by inactivity carry no value at all, and they are "not by the user" too.
    @Test
    void buildTicketQuery_escalatedByUserFalse_ticketsWithoutTheValueIncluded() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().escalatedByUser(false).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query.get(ESCALATED_BY_USER, Document.class)).containsEntry("$ne", true);
    }

    @Test
    void buildTicketQuery_hasPendingApprovalTrue_onlyFlaggedTickets() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().hasPendingApproval(true).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).containsEntry(HAS_PENDING_APPROVAL, true);
    }

    // Tickets created before the flag existed carry no value, and they are "not waiting" too.
    @Test
    void buildTicketQuery_hasPendingApprovalFalse_ticketsWithoutTheValueIncluded() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().hasPendingApproval(false).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query.get(HAS_PENDING_APPROVAL, Document.class)).containsEntry("$ne", true);
    }

    // guard: green before implementation
    @Test
    void buildTicketQuery_creationSources_inClauseOnCreationSource() {
        // setup
        List<TicketCreationSource> sources =
                List.of(TicketCreationSource.FAE_FORM, TicketCreationSource.ADMIN_DASHBOARD);
        TicketQueryFilter filter = TicketQueryFilter.builder().creationSources(sources).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query.get(CREATION_SOURCE, Document.class)).isEqualTo(new Document("$in", sources));
    }

    // guard: green before implementation
    @ParameterizedTest
    @NullAndEmptySource
    void buildTicketQuery_creationSourcesNullOrEmpty_noNarrowing(List<TicketCreationSource> sources) {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().creationSources(sources).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(CREATION_SOURCE);
    }

    @Test
    void buildTicketQuery_emptyRestriction_matchesNothing() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, List.of(), null).getQueryObject();

        // verifications
        assertThat(query).containsEntry("_id", null);
    }

    @Test
    void updatePendingApproval_flagSet_singleFieldUpdate() {
        // execution
        repository.updatePendingApproval("t-1", true);

        // verifications
        verify(mongoTemplate).updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(Ticket.class));
        assertThat(queryCaptor.getValue().getQueryObject()).containsEntry("_id", "t-1");
        assertThat(updateCaptor.getValue().getUpdateObject().get("$set", Document.class))
                .containsEntry(HAS_PENDING_APPROVAL, true)
                .hasSize(1);
    }

    // Spring adds $inc version +1 to an update unless the update already names the version.
    @Test
    void updatePendingApproval_keepsTheTicketVersion() {
        // execution
        repository.updatePendingApproval("t-1", false);

        // verifications
        verify(mongoTemplate).updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(Ticket.class));
        assertThat(updateCaptor.getValue().getUpdateObject().get("$inc", Document.class))
                .containsEntry("version", 0);
    }

    @Test
    void buildTicketQuery_escalatedByUserOmitted_noNarrowing() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(ESCALATED_BY_USER);
    }

    @Test
    void buildTicketQuery_ownerScopeWithOrganization_machineAndOrganizationSnapshotOrLegacyNull() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", null);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).containsEntry("owner.machineId", "machine-1");
        assertThat(query.get("owner.organizationId", Document.class))
                .isEqualTo(new Document("$in", Arrays.asList("org-b", null)));
    }

    @Test
    void buildTicketQuery_ownerScopeWithoutOrganization_machineOnly() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", null, null);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).containsEntry("owner.machineId", "machine-1");
        assertThat(query).doesNotContainKey("owner.organizationId");
    }

    @Test
    void buildTicketQuery_ownerScopeAndSearch_bothClausesKept() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", null);

        // execution
        Document query = repository.buildTicketQuery(null, "printer", null, scope).getQueryObject();

        // verifications
        assertThat(query).containsKeys("owner.machineId", "owner.organizationId", "$or");
    }

    @Test
    void buildTicketQuery_ownerScopeWithCutOffAndNoFilter_createdAtStartsAtTheCutOff() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", CUT_OFF);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(query.get("createdAt", Document.class)).isEqualTo(new Document("$gte", CUT_OFF));
    }

    @Test
    void buildTicketQuery_ownerScopeWithCutOffAndEarlierCreatedAtFrom_cutOffWins() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", CUT_OFF);
        TicketQueryFilter filter = TicketQueryFilter.builder().createdAtFrom(CUT_OFF.minusSeconds(60)).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, scope).getQueryObject();

        // verifications
        assertThat(query.get("createdAt", Document.class)).isEqualTo(new Document("$gte", CUT_OFF));
    }

    @Test
    void buildTicketQuery_ownerScopeWithCutOffAndLaterCreatedAtFrom_filterWins() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", CUT_OFF);
        TicketQueryFilter filter = TicketQueryFilter.builder().createdAtFrom(CUT_OFF.plusSeconds(60)).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, scope).getQueryObject();

        // verifications
        assertThat(query.get("createdAt", Document.class)).isEqualTo(new Document("$gte", CUT_OFF.plusSeconds(60)));
    }

    @Test
    void buildTicketQuery_ownerScopeWithCutOffAndCreatedAtTo_bothBoundsKept() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", CUT_OFF);
        TicketQueryFilter filter = TicketQueryFilter.builder().createdAtTo(CUT_OFF.plusSeconds(60)).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, scope).getQueryObject();

        // verifications
        assertThat(query.get("createdAt", Document.class))
                .isEqualTo(new Document("$gte", CUT_OFF).append("$lt", CUT_OFF.plusSeconds(60)));
    }

    @Test
    void buildTicketQuery_noOwnerScope_noOwnerClauses() {
        // execution
        Document query = repository.buildTicketQuery(null, null, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKeys("owner.machineId", "owner.organizationId", "createdAt");
    }

    @Test
    void buildTicketQuery_emptyAccountSet_identicalToToday() {
        // setup
        ClientOwnerScope withEmptySet = new ClientOwnerScope("machine-1", "org-b", CUT_OFF, Set.of());
        TicketQueryFilter filter = TicketQueryFilter.builder().createdAtTo(CUT_OFF.plusSeconds(60)).build();
        Document expected = new Document(OWNER_MACHINE_ID, "machine-1")
                .append(OWNER_ORGANIZATION_ID, new Document("$in", Arrays.asList("org-b", null)))
                .append("owner.personId", null)
                .append(CREATED_AT, new Document("$gte", CUT_OFF).append("$lt", CUT_OFF.plusSeconds(60)));

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, withEmptySet).getQueryObject();

        // verifications
        assertThat(query).isEqualTo(expected);
    }

    @Test
    void buildTicketQuery_accountSet_ownerOrEmailBranches() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", null, ACCOUNT_IDS);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKeys(OWNER_MACHINE_ID, OWNER_ORGANIZATION_ID, REQUESTER_ACCOUNT_ID);
        assertThat(unionConjuncts(query)).hasSize(1);
        assertThat(unionBranches(query)).hasSize(2);
        assertThat(ownerBranchOf(query)).isEqualTo(new Document(OWNER_MACHINE_ID, "machine-1")
                .append(OWNER_ORGANIZATION_ID, new Document("$in", Arrays.asList("org-b", null)))
                .append("owner.personId", null));
        assertThat(emailBranchOf(query)).containsOnlyKeys(CREATION_SOURCE, REQUESTER_ACCOUNT_ID);
        assertThat(String.valueOf(emailBranchOf(query).get(CREATION_SOURCE))).isEqualTo("EMAIL");
        assertThat(accountIdsIn(emailBranchOf(query))).containsExactlyInAnyOrder("account-1", "account-2");
    }

    @Test
    void buildTicketQuery_cutOffOnlyOnOwnerBranch() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", CUT_OFF, ACCOUNT_IDS);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(CREATED_AT);
        assertThat(unionConjuncts(query)).hasSize(1);
        assertThat(unionBranches(query)).hasSize(2);
        assertThat(ownerBranchOf(query)).containsEntry(CREATED_AT, new Document("$gte", CUT_OFF));
        assertThat(emailBranchOf(query)).doesNotContainKey(CREATED_AT);
    }

    @Test
    void buildTicketQuery_callerCreatedAtFrom_appliesToBothBranches() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", CUT_OFF, ACCOUNT_IDS);
        Instant from = CUT_OFF.minusSeconds(3600);
        TicketQueryFilter filter = TicketQueryFilter.builder().createdAtFrom(from).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).containsEntry(CREATED_AT, new Document("$gte", from));
        assertThat(unionConjuncts(query)).hasSize(1);
        assertThat(unionBranches(query)).hasSize(2);
        assertThat(ownerBranchOf(query)).containsEntry(CREATED_AT, new Document("$gte", CUT_OFF));
        assertThat(emailBranchOf(query)).doesNotContainKey(CREATED_AT);
    }

    @Test
    void buildTicketQuery_callerCreatedAtTo_appliesToBothBranches() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", CUT_OFF, ACCOUNT_IDS);
        Instant to = CUT_OFF.plusSeconds(3600);
        TicketQueryFilter filter = TicketQueryFilter.builder().createdAtTo(to).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).containsEntry(CREATED_AT, new Document("$lt", to));
        assertThat(unionConjuncts(query)).hasSize(1);
        assertThat(unionBranches(query)).hasSize(2);
        assertThat(ownerBranchOf(query)).containsEntry(CREATED_AT, new Document("$gte", CUT_OFF));
        assertThat(emailBranchOf(query)).doesNotContainKey(CREATED_AT);
    }

    @Test
    void buildTicketQuery_callerCreatedAtFromLaterThanCutOff_ownerBranchKeepsCutOff() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", CUT_OFF, ACCOUNT_IDS);
        Instant from = CUT_OFF.plusSeconds(3600);
        TicketQueryFilter filter = TicketQueryFilter.builder().createdAtFrom(from).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).containsEntry(CREATED_AT, new Document("$gte", from));
        assertThat(unionConjuncts(query)).hasSize(1);
        assertThat(unionBranches(query)).hasSize(2);
        assertThat(ownerBranchOf(query)).containsEntry(CREATED_AT, new Document("$gte", CUT_OFF));
        assertThat(emailBranchOf(query)).doesNotContainKey(CREATED_AT);
    }

    @Test
    void buildTicketQuery_search_searchAndUnionBothConjuncts() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", null, ACCOUNT_IDS);

        // execution
        Document query = repository.buildTicketQuery(null, "printer", null, scope).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey("$or");
        assertThat(unionConjuncts(query)).hasSize(2);
        assertThat(unionConjuncts(query))
                .extracting(conjunct -> conjunct.getList("$or", Document.class).size())
                .containsExactlyInAnyOrder(2, 4);
        assertThat(unionBranches(query))
                .extracting(alternative -> alternative.keySet().iterator().next())
                .contains("title", "deviceHostname", "organizationName", "assignedName");
        assertThat(ownerBranchOf(query)).containsEntry(OWNER_MACHINE_ID, "machine-1");
        assertThat(emailBranchOf(query)).containsKey(REQUESTER_ACCOUNT_ID);
    }

    @Test
    void buildTicketQuery_creationSourcesFilter_withUnion() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", null, ACCOUNT_IDS);
        List<TicketCreationSource> sources = List.of(TicketCreationSource.FAE_FORM, TicketCreationSource.EMAIL);
        TicketQueryFilter filter = TicketQueryFilter.builder().creationSources(sources).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).containsEntry(CREATION_SOURCE, new Document("$in", sources));
        assertThat(unionConjuncts(query)).hasSize(1);
        assertThat(unionBranches(query)).hasSize(2);
        assertThat(accountIdsIn(emailBranchOf(query))).containsExactlyInAnyOrder("account-1", "account-2");
    }

    private static List<Document> unionConjuncts(Document query) {
        return query.getList("$and", Document.class, List.of()).stream()
                .filter(conjunct -> conjunct.containsKey("$or"))
                .toList();
    }

    private static List<Document> unionBranches(Document query) {
        return unionConjuncts(query).stream()
                .flatMap(conjunct -> conjunct.getList("$or", Document.class).stream())
                .toList();
    }

    private static Document ownerBranchOf(Document query) {
        return unionBranches(query).stream()
                .filter(branch -> branch.containsKey(OWNER_MACHINE_ID))
                .findFirst()
                .orElse(new Document());
    }

    private static Document emailBranchOf(Document query) {
        return unionBranches(query).stream()
                .filter(branch -> branch.containsKey(REQUESTER_ACCOUNT_ID))
                .findFirst()
                .orElse(new Document());
    }

    private static List<Object> accountIdsIn(Document emailBranch) {
        Document accountIds = emailBranch.get(REQUESTER_ACCOUNT_ID, new Document());
        Collection<?> ids = accountIds.get("$in", Collection.class);
        return ids == null ? List.of() : new ArrayList<>(ids);
    }

    @Test
    void reproducesBug_CU17tkuw6c8t6_buildTicketQuery_searchWithActiveFilter_bothClausesKept() {
        // setup
        TicketActivityCriteria activity = TicketActivityCriteria.builder()
                .filters(List.of(TicketActivityFilter.ACTIVE))
                .defaultStaleCutoff(CUT_OFF)
                .build();
        TicketQueryFilter filter = TicketQueryFilter.builder().activity(activity).build();

        // execution
        String query = repository.buildTicketQuery(filter, "e2e-search-42", null, null).getQueryObject().toString();

        // verifications
        assertThat(query).contains("e2e-search-42", "lastActivityAt");
    }

    @Test
    void buildTicketQuery_accountSetWithSearchAndActivity_visibilityKeptWithBothClauses() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", null, ACCOUNT_IDS);
        TicketActivityCriteria activity = TicketActivityCriteria.builder()
                .filters(List.of(TicketActivityFilter.ACTIVE))
                .defaultStaleCutoff(CUT_OFF)
                .build();
        TicketQueryFilter filter = TicketQueryFilter.builder().activity(activity).build();

        // execution
        String query = repository.buildTicketQuery(filter, "e2e-search-42", null, scope).getQueryObject().toString();

        // verifications
        assertThat(query).contains("e2e-search-42", "lastActivityAt", OWNER_MACHINE_ID, REQUESTER_ACCOUNT_ID,
                "account-1", "account-2");
    }

    @Test
    void buildTicketQuery_accountSetWithSearch_visibilityKeptWithSearch() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", null, ACCOUNT_IDS);

        // execution
        String query = repository.buildTicketQuery(null, "e2e-search-42", null, scope).getQueryObject().toString();

        // verifications
        assertThat(query).contains("e2e-search-42", OWNER_MACHINE_ID, REQUESTER_ACCOUNT_ID, "account-1");
    }

    @Test
    void buildTicketQuery_typesIncident_inClauseWithIncidentOnly() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().types(List.of(TicketType.INCIDENT)).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(typesIn(query)).containsExactly(TicketType.INCIDENT);
    }

    @Test
    void buildTicketQuery_typesSupportRequest_inClauseAlsoMatchesTicketsWithoutType() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().types(List.of(TicketType.SUPPORT_REQUEST)).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(typesIn(query)).containsExactlyInAnyOrder(TicketType.SUPPORT_REQUEST, null);
    }

    @Test
    void buildTicketQuery_bothTypes_inClauseMatchesEveryTicket() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder()
                .types(List.of(TicketType.INCIDENT, TicketType.SUPPORT_REQUEST))
                .build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(typesIn(query)).containsExactlyInAnyOrder(TicketType.INCIDENT, TicketType.SUPPORT_REQUEST, null);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void buildTicketQuery_typesNullOrEmpty_noNarrowing(List<TicketType> types) {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().types(types).build();
        TicketQueryFilter incidents = TicketQueryFilter.builder().types(List.of(TicketType.INCIDENT)).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();
        Document incidentQuery = repository.buildTicketQuery(incidents, null, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(TYPE);
        assertThat(incidentQuery).containsKey(TYPE);
    }

    @Test
    void buildTicketQuery_externalRef_matchesSystemAndId() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().externalSystem("halo").externalId("48213").build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).containsEntry(EXTERNAL_SYSTEM, "halo").containsEntry(EXTERNAL_ID, "48213");
    }

    @Test
    void buildTicketQuery_noExternalRef_noNarrowing() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKeys(EXTERNAL_SYSTEM, EXTERNAL_ID);
    }

    @Test
    void buildTicketQuery_updatedFrom_editedOrActiveFromThatTime() {
        // setup
        Instant from = Instant.parse("2026-12-10T12:00:00Z");
        TicketQueryFilter filter = TicketQueryFilter.builder().updatedFrom(from).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query.getList("$or", Document.class)).containsExactlyInAnyOrder(
                new Document("updatedAt", new Document("$gte", from)),
                new Document("lastActivityAt", new Document("$gte", from)));
    }

    @Test
    void buildTicketQuery_noUpdatedFrom_noNarrowing() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKeys("$or", "updatedAt", "lastActivityAt");
    }

    private static Collection<Object> typesIn(Document query) {
        return query.get(TYPE, Document.class).get("$in", Collection.class);
    }

    @Test
    void buildTicketQuery_dedupKey_matchesTheKey() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder().dedupKey("s1:alert-7").build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).containsEntry("dedupKey", "s1:alert-7");
    }
}
