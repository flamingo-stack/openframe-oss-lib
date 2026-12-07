package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.filter.TicketActivityCriteria;
import com.openframe.data.document.ticket.filter.TicketActivityFilter;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.data.repository.ticket.publishing.TicketAggregateSpec;
import com.openframe.publishing.api.OutboxPublisher;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.list;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketRepositoryOperationsActivitySearchTest {

    private static final Instant CUT_OFF = Instant.parse("2026-10-20T10:00:00Z");
    private static final String AND_OPERATOR = "$and";
    private static final String OR_OPERATOR = "$or";
    private static final String SEARCH = "printer";
    private static final String CURSOR_HEX = "65f1a2b3c4d5e6f708192a3b";
    private static final int TEXT_ALTERNATIVES = 4;
    private static final String TITLE = "title";
    private static final String LAST_ACTIVITY_AT = "lastActivityAt";
    private static final Map<TicketActivityFilter, String> ACTIVITY_FIELDS = Map.of(
            TicketActivityFilter.ACTIVE, LAST_ACTIVITY_AT,
            TicketActivityFilter.STALE, LAST_ACTIVITY_AT,
            TicketActivityFilter.AWAITING_EXTERNAL, "awaitingClientSince");

    @Mock private TenantAwareMongoTemplate mongoTemplate;
    @Mock private ObjectProvider<OutboxPublisher> outboxPublisher;
    @Mock private ObjectProvider<TicketAggregateSpec> ticketSpec;
    @Captor private ArgumentCaptor<Query> queryCaptor;

    private TicketRepositoryOperationsImpl repository;

    @BeforeEach
    void setUp() {
        repository = new TicketRepositoryOperationsImpl(mongoTemplate, outboxPublisher, ticketSpec);
    }

    @ParameterizedTest
    @EnumSource(TicketActivityFilter.class)
    void buildTicketQuery_searchWithEachActivityValue_activityAndSearchAreTwoConjuncts(TicketActivityFilter value) {
        // setup
        TicketQueryFilter filter = filterOf(activityOf(value));

        // execution
        Document query = repository.buildTicketQuery(filter, SEARCH, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(OR_OPERATOR);
        assertThat(alternativeCountsOf(query)).containsExactly(1, TEXT_ALTERNATIVES);
        List<Document> conjuncts = conjunctsOf(query);
        assertThat(conjuncts).first().asString().contains(ACTIVITY_FIELDS.get(value)).doesNotContain(TITLE);
        assertThat(conjuncts).last().asString().contains(TITLE, SEARCH).doesNotContain(ACTIVITY_FIELDS.get(value));
    }

    @Test
    void buildTicketQuery_searchWithEveryActivityValue_oneActivityAlternativePerValue() {
        // setup
        TicketQueryFilter filter = filterOf(activityOf(TicketActivityFilter.values()));

        // execution
        Document query = repository.buildTicketQuery(filter, SEARCH, null, null).getQueryObject();

        // verifications
        assertThat(alternativeCountsOf(query))
                .containsExactly(TicketActivityFilter.values().length, TEXT_ALTERNATIVES);
    }

    @Test
    void buildTicketQuery_searchWithPerStatusCutoffs_statusClausesStayInsideTheActivityConjunct() {
        // setup
        TicketActivityCriteria activity = TicketActivityCriteria.builder()
                .filters(List.of(TicketActivityFilter.STALE))
                .staleCutoffByStatusId(Map.of("status-1", CUT_OFF))
                .defaultStaleCutoff(CUT_OFF.minusSeconds(60))
                .build();

        // execution
        Document query = repository.buildTicketQuery(filterOf(activity), SEARCH, null, null).getQueryObject();

        // verifications
        assertThat(alternativeCountsOf(query)).containsExactly(2, TEXT_ALTERNATIVES);
        assertThat(conjunctsOf(query)).first().asString().contains("status-1", "$nin");
        assertThat(query).doesNotContainKey("statusId");
    }

    @Test
    void buildTicketQuery_numericSearchWithActivity_ticketNumberAlternativeKept() {
        // setup
        TicketQueryFilter filter = filterOf(activityOf(TicketActivityFilter.ACTIVE));

        // execution
        Document query = repository.buildTicketQuery(filter, "4217", null, null).getQueryObject();

        // verifications
        assertThat(alternativeCountsOf(query)).containsExactly(1, TEXT_ALTERNATIVES + 1);
        assertThat(conjunctsOf(query)).last()
                .extracting(TicketRepositoryOperationsActivitySearchTest::alternativesOf, list(Document.class))
                .last()
                .isEqualTo(new Document("ticketNumber", 4217));
    }

    @Test
    void buildTicketQuery_searchWithActivityAndOtherFilters_otherFiltersStayTopLevel() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder()
                .activity(activityOf(TicketActivityFilter.ACTIVE))
                .statusIds(List.of("status-1"))
                .escalatedByUser(true)
                .build();
        List<String> restrictToTicketIds = List.of("ticket-1");
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", null);

        // execution
        Document query = repository.buildTicketQuery(filter, SEARCH, restrictToTicketIds, scope).getQueryObject();

        // verifications
        assertThat(query).containsKeys("statusId", "escalatedByUser", "_id", "owner.machineId",
                "owner.organizationId", AND_OPERATOR);
        assertThat(query).doesNotContainKey(OR_OPERATOR);
        assertThat(alternativeCountsOf(query)).containsExactly(1, TEXT_ALTERNATIVES);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void buildTicketQuery_activityWithoutSearchText_activityAloneOwnsTheTopLevelOr(String search) {
        // setup
        TicketQueryFilter filter = filterOf(activityOf(TicketActivityFilter.STALE));

        // execution
        Document query = repository.buildTicketQuery(filter, search, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(AND_OPERATOR);
        assertThat(alternativesOf(query)).hasSize(1);
    }

    @Test
    void buildTicketQuery_searchWithoutFilter_searchAloneOwnsTheTopLevelOr() {
        // setup
        TicketQueryFilter noFilter = null;

        // execution
        Document query = repository.buildTicketQuery(noFilter, SEARCH, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(AND_OPERATOR);
        assertThat(alternativesOf(query)).hasSize(TEXT_ALTERNATIVES);
    }

    @Test
    void buildTicketQuery_searchWithEmptyActivity_searchAloneOwnsTheTopLevelOr() {
        // setup
        TicketActivityCriteria activity = TicketActivityCriteria.builder()
                .filters(List.of())
                .defaultStaleCutoff(CUT_OFF)
                .build();

        // execution
        Document query = repository.buildTicketQuery(filterOf(activity), SEARCH, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(AND_OPERATOR);
        assertThat(alternativesOf(query)).hasSize(TEXT_ALTERNATIVES);
    }

    @Test
    void buildTicketQuery_searchWithActivityThatHasNoCutoff_searchAloneOwnsTheTopLevelOr() {
        // setup
        TicketActivityCriteria activity = TicketActivityCriteria.builder()
                .filters(List.of(TicketActivityFilter.ACTIVE))
                .build();

        // execution
        Document query = repository.buildTicketQuery(filterOf(activity), SEARCH, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKey(AND_OPERATOR);
        assertThat(alternativesOf(query)).hasSize(TEXT_ALTERNATIVES);
    }

    @Test
    void buildTicketQuery_neitherSearchNorActivity_noKeylessClause() {
        // setup
        TicketQueryFilter filter = filterOf(null);

        // execution
        Document query = repository.buildTicketQuery(filter, null, null, null).getQueryObject();

        // verifications
        assertThat(query).doesNotContainKeys(AND_OPERATOR, OR_OPERATOR);
    }

    @Test
    void findTicketsWithCursor_searchWithActivityAndCursor_cursorBoundJoinsTheTwoConjuncts() {
        // setup
        when(mongoTemplate.find(any(Query.class), eq(Ticket.class))).thenReturn(List.of());
        Query filtered = repository.buildTicketQuery(
                filterOf(activityOf(TicketActivityFilter.ACTIVE)), SEARCH, null, null);
        CursorPosition position = new CursorPosition.RowId(CURSOR_HEX);

        // execution
        repository.findTicketsWithCursor(filtered, position, false, 20, "_id", "DESC");

        // verifications
        verify(mongoTemplate).find(queryCaptor.capture(), eq(Ticket.class));
        List<Document> conjuncts = conjunctsOf(queryCaptor.getValue().getQueryObject());
        assertThat(conjuncts).hasSize(3);
        assertThat(conjuncts).first().asString().contains(LAST_ACTIVITY_AT);
        assertThat(conjuncts).element(1).asString().contains(TITLE, SEARCH);
        assertThat(conjuncts).last().isEqualTo(new Document("_id", new Document("$lt", new ObjectId(CURSOR_HEX))));
    }

    private static TicketActivityCriteria activityOf(TicketActivityFilter... values) {
        return TicketActivityCriteria.builder()
                .filters(List.of(values))
                .defaultStaleCutoff(CUT_OFF)
                .build();
    }

    private static TicketQueryFilter filterOf(TicketActivityCriteria activity) {
        return TicketQueryFilter.builder().activity(activity).build();
    }

    private static List<Document> conjunctsOf(Document query) {
        return query.getList(AND_OPERATOR, Document.class);
    }

    private static List<Integer> alternativeCountsOf(Document query) {
        return conjunctsOf(query).stream()
                .map(TicketRepositoryOperationsActivitySearchTest::alternativesOf)
                .map(List::size)
                .toList();
    }

    private static List<Document> alternativesOf(Document clause) {
        return clause.getList(OR_OPERATOR, Document.class);
    }
}
