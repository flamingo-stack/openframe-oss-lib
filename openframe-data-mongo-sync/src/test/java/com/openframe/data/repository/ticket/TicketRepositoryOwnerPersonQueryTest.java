package com.openframe.data.repository.ticket;

import com.mongodb.client.result.UpdateResult;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.ticket.publishing.TicketAggregateSpec;
import com.openframe.publishing.api.OutboxPublisher;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketRepositoryOwnerPersonQueryTest {

    private static final String MACHINE = "machine-1";
    private static final String CUSTOMER = "org-b";
    private static final String PERSON = "profile-1";
    private static final String KEPT_PERSON = "profile-kept";
    private static final String OWNER_MACHINE_ID = "owner.machineId";
    private static final String OWNER_ORGANIZATION_ID = "owner.organizationId";
    private static final String OWNER_PERSON_ID = "owner.personId";
    private static final String REQUESTER_ACCOUNT_ID = "requester.accountId";
    private static final String CREATED_AT = "createdAt";
    private static final Instant ASSIGNED_AT = Instant.parse("2026-10-20T10:00:00Z");
    private static final Set<String> LINKED_ACCOUNTS = Set.of("account-1");

    @Mock private TenantAwareMongoTemplate mongoTemplate;
    @Mock private ObjectProvider<OutboxPublisher> outboxPublisher;
    @Mock private ObjectProvider<TicketAggregateSpec> ticketSpec;
    @Mock private UpdateResult updateResult;

    @Captor private ArgumentCaptor<Query> queryCaptor;
    @Captor private ArgumentCaptor<Update> updateCaptor;

    private TicketRepositoryOperationsImpl repository;

    @BeforeEach
    void setUp() {
        repository = new TicketRepositoryOperationsImpl(mongoTemplate, outboxPublisher, ticketSpec);
    }

    @Test
    void buildTicketQuery_nobodySignedIn_deviceClauseOnlyForTicketsThatStoreNoPerson() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, null);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(query)
                .containsEntry(OWNER_MACHINE_ID, MACHINE)
                .containsEntry(OWNER_ORGANIZATION_ID, new Document("$in", Arrays.asList(CUSTOMER, null)))
                .containsEntry(OWNER_PERSON_ID, null);
    }

    @Test
    void buildTicketQuery_nobodySignedInOnADeviceWithLinkedAccounts_deviceBranchOnlyForTicketsThatStoreNoPerson() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, null, LINKED_ACCOUNTS);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(unionBranches(query)).hasSize(2);
        assertThat(branchWith(query, OWNER_MACHINE_ID)).containsEntry(OWNER_PERSON_ID, null);
        assertThat(branchWith(query, REQUESTER_ACCOUNT_ID)).doesNotContainKey(OWNER_PERSON_ID);
    }

    @Test
    void buildTicketQuery_somebodySignedIn_theirTicketsOrTheDeviceTicketsThatStoreNoPerson() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, null).withPerson(PERSON);
        Document personBranch = new Document(OWNER_PERSON_ID, PERSON);
        Document deviceBranch = new Document(OWNER_MACHINE_ID, MACHINE)
                .append(OWNER_ORGANIZATION_ID, new Document("$in", Arrays.asList(CUSTOMER, null)))
                .append(OWNER_PERSON_ID, null);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKeys(OWNER_MACHINE_ID, OWNER_ORGANIZATION_ID, OWNER_PERSON_ID);
        assertThat(unionBranches(query)).containsExactlyInAnyOrder(personBranch, deviceBranch);
    }

    @Test
    void buildTicketQuery_somebodySignedInOnADeviceAssignedLater_assignmentDateLimitsTheDeviceBranchOnly() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT).withPerson(PERSON);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(CREATED_AT);
        assertThat(branchWith(query, OWNER_MACHINE_ID)).containsEntry(CREATED_AT, new Document("$gte", ASSIGNED_AT));
        assertThat(branchEqualTo(query, new Document(OWNER_PERSON_ID, PERSON))).hasSize(1);
    }

    @Test
    void buildTicketQuery_somebodySignedInAndCallerAsksFromADate_callerDateOnTopAndAssignmentDateInTheDeviceBranch() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT).withPerson(PERSON);
        Instant callerFrom = ASSIGNED_AT.minusSeconds(86_400);
        TicketQueryFilter filter = TicketQueryFilter.builder().createdAtFrom(callerFrom).build();

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, scope).getQueryObject();

        // verifications
        assertThat(query).containsEntry(CREATED_AT, new Document("$gte", callerFrom));
        assertThat(branchWith(query, OWNER_MACHINE_ID)).containsEntry(CREATED_AT, new Document("$gte", ASSIGNED_AT));
    }

    @Test
    void buildTicketQuery_somebodySignedInWithOwnAccounts_emailBranchOfTheirAccountsNotTheDevices() {
        // setup
        Set<String> ownAccounts = Set.of("account-own");
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, null, LINKED_ACCOUNTS)
                .withPerson(PERSON, ownAccounts);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(unionBranches(query)).hasSize(3);
        assertThat(branchEqualTo(query, new Document(OWNER_PERSON_ID, PERSON))).hasSize(1);
        assertThat(branchWith(query, OWNER_MACHINE_ID)).containsEntry(OWNER_PERSON_ID, null);
        assertThat(branchWith(query, REQUESTER_ACCOUNT_ID))
                .containsKey("creationSource")
                .containsEntry(REQUESTER_ACCOUNT_ID, new Document("$in", ownAccounts));
    }

    @Test
    void buildTicketQuery_somebodySignedInWithoutAccountsOnADeviceWithLinkedAccounts_noEmailBranch() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, null, LINKED_ACCOUNTS).withPerson(PERSON);

        // execution
        Document query = repository.buildTicketQuery(null, null, null, scope).getQueryObject();

        // verifications
        assertThat(unionBranches(query)).hasSize(2);
        assertThat(branchEqualTo(query, new Document(OWNER_PERSON_ID, PERSON))).hasSize(1);
        assertThat(branchWith(query, OWNER_MACHINE_ID)).containsEntry(OWNER_PERSON_ID, null);
    }

    @Test
    void buildTicketQuery_somebodySignedInAndSearchText_visibilityAndSearchBothKept() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, null).withPerson(PERSON);

        // execution
        Document query = repository.buildTicketQuery(null, "printer", null, scope).getQueryObject();

        // verifications
        assertThat(query.getList("$and", Document.class)).hasSize(2);
        assertThat(branchEqualTo(query, new Document(OWNER_PERSON_ID, PERSON))).hasSize(1);
    }

    @Test
    void moveOwnerPerson_severalOlderIds_theirTicketsPointToTheKeptPerson() {
        // setup
        List<String> foldedIds = List.of("profile-folded", "profile-folded-earlier");
        when(mongoTemplate.updateMulti(any(Query.class), any(Update.class), eq(Ticket.class)))
                .thenReturn(updateResult);
        when(updateResult.getModifiedCount()).thenReturn(2L);

        // execution
        long moved = repository.moveOwnerPerson(foldedIds, KEPT_PERSON);

        // verifications
        verify(mongoTemplate).updateMulti(queryCaptor.capture(), updateCaptor.capture(), eq(Ticket.class));
        assertThat(moved).isEqualTo(2);
        assertThat(queryCaptor.getValue().getQueryObject())
                .isEqualTo(new Document(OWNER_PERSON_ID, new Document("$in", foldedIds)));
        assertThat(updateCaptor.getValue().getUpdateObject())
                .isEqualTo(new Document("$set", new Document(OWNER_PERSON_ID, KEPT_PERSON)));
    }

    @ParameterizedTest
    @NullAndEmptySource
    void moveOwnerPerson_noOlderIds_nothingWritten(List<String> foldedIds) {
        // setup
        String keptPersonId = KEPT_PERSON;

        // execution
        long moved = repository.moveOwnerPerson(foldedIds, keptPersonId);

        // verifications
        assertThat(moved).isZero();
        verifyNoInteractions(mongoTemplate);
    }

    private static List<Document> unionBranches(Document query) {
        return query.getList("$and", Document.class, List.of()).stream()
                .filter(conjunct -> conjunct.containsKey("$or"))
                .flatMap(conjunct -> conjunct.getList("$or", Document.class).stream())
                .filter(branch -> !branch.containsKey("title") && !branch.containsKey("description"))
                .toList();
    }

    private static Document branchWith(Document query, String key) {
        return unionBranches(query).stream()
                .filter(branch -> branch.containsKey(key))
                .findFirst()
                .orElse(new Document());
    }

    private static List<Document> branchEqualTo(Document query, Document expected) {
        return unionBranches(query).stream()
                .filter(expected::equals)
                .toList();
    }
}
