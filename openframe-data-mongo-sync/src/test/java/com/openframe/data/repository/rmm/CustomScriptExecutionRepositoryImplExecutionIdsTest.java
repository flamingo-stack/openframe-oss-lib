package com.openframe.data.repository.rmm;

import com.openframe.data.document.rmm.filter.ExecutionFacetField;
import com.openframe.data.document.rmm.filter.ExecutionOwnerScope;
import com.openframe.data.document.rmm.filter.ScriptExecutionQueryFilter;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomScriptExecutionRepositoryImplExecutionIdsTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String SCHEDULE_ID = "schedule-1";
    private static final String RUN_A = "run-a";
    private static final String RUN_B = "run-b";
    private static final String CURSOR = "6a681dba27c56915cbcaac2d";
    private static final String SORT_FIELD = "_id";
    private static final ExecutionOwnerScope OWNER = ExecutionOwnerScope.forSchedule(SCHEDULE_ID);
    private static final Document RUN_CLAUSE = new Document("$in", List.of(RUN_A, RUN_B));

    @Mock private MongoTemplate mongoTemplate;

    @Captor private ArgumentCaptor<Query> queryCaptor;
    @Captor private ArgumentCaptor<Aggregation> aggregationCaptor;

    @InjectMocks private CustomScriptExecutionRepositoryImpl repository;

    @Test
    void findPage_executionIds_matchesExactlyWithIn() {
        // setup
        ScriptExecutionQueryFilter filter = ScriptExecutionQueryFilter.builder()
                .executionIds(List.of(RUN_A, RUN_B))
                .build();

        // execution
        repository.findPage(TENANT_ID, OWNER, filter, SORT_FIELD, Sort.Direction.DESC, null, false, 20, null);

        // verifications
        verify(mongoTemplate).find(queryCaptor.capture(), eq(ScriptExecution.class));
        assertThat(queryCaptor.getValue().getQueryObject()).containsEntry("executionId", RUN_CLAUSE);
    }

    @Test
    void count_executionIds_sameInClauseAsPage() {
        // setup
        ScriptExecutionQueryFilter filter = ScriptExecutionQueryFilter.builder()
                .executionIds(List.of(RUN_A, RUN_B))
                .build();

        // execution
        repository.count(TENANT_ID, OWNER, filter, null);

        // verifications
        verify(mongoTemplate).count(queryCaptor.capture(), eq(ScriptExecution.class));
        assertThat(queryCaptor.getValue().getQueryObject()).containsEntry("executionId", RUN_CLAUSE);
    }

    @Test
    void findPage_executionIdsAndSearch_bothApply() {
        // setup
        ScriptExecutionQueryFilter filter = ScriptExecutionQueryFilter.builder()
                .executionIds(List.of(RUN_A, RUN_B))
                .build();

        // execution
        repository.findPage(TENANT_ID, OWNER, filter, SORT_FIELD, Sort.Direction.DESC, null, false, 20, "disk");

        // verifications
        verify(mongoTemplate).find(queryCaptor.capture(), eq(ScriptExecution.class));
        Document queryObject = queryCaptor.getValue().getQueryObject();
        assertThat(conjunctClause(queryObject, "executionId")).isEqualTo(RUN_CLAUSE);
        assertThat(searchFields(conjunctClause(queryObject, "$or")))
                .containsExactly("executionId", "machineId", "stdout", "stderr");
    }

    @Test
    void findPage_executionIdsAndDispatchedRangeAndInitiators_allApply() {
        // setup
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-02T00:00:00Z");
        ScriptExecutionQueryFilter filter = ScriptExecutionQueryFilter.builder()
                .executionIds(List.of(RUN_A, RUN_B))
                .initiatedByIds(List.of("user-1"))
                .dispatchedAtFrom(from)
                .dispatchedAtTo(to)
                .build();

        // execution
        repository.findPage(TENANT_ID, OWNER, filter, SORT_FIELD, Sort.Direction.DESC, null, false, 20, null);

        // verifications
        verify(mongoTemplate).find(queryCaptor.capture(), eq(ScriptExecution.class));
        Document queryObject = queryCaptor.getValue().getQueryObject();
        assertThat(conjunctClause(queryObject, "executionId")).isEqualTo(RUN_CLAUSE);
        assertThat(conjunctClause(queryObject, "initiatedBy")).isEqualTo(new Document("$in", List.of("user-1")));
        assertThat(conjunctClause(queryObject, "dispatchedAt")).isEqualTo(new Document("$gte", from).append("$lte", to));
    }

    @Test
    void findPage_executionIdsAndStatusesAndMachines_allApply() {
        // setup
        ScriptExecutionQueryFilter filter = ScriptExecutionQueryFilter.builder()
                .executionIds(List.of(RUN_A, RUN_B))
                .statuses(List.of(ExecutionStatus.FAILED))
                .machineIds(List.of("machine-1"))
                .build();

        // execution
        repository.findPage(TENANT_ID, OWNER, filter, SORT_FIELD, Sort.Direction.DESC, null, false, 20, null);

        // verifications
        verify(mongoTemplate).find(queryCaptor.capture(), eq(ScriptExecution.class));
        assertThat(queryCaptor.getValue().getQueryObject())
                .containsEntry("executionId", RUN_CLAUSE)
                .containsEntry("status", new Document("$in", List.of(ExecutionStatus.FAILED)))
                .containsEntry("machineId", new Document("$in", List.of("machine-1")));
    }

    @ParameterizedTest
    @EnumSource(ExecutionFacetField.class)
    void facet_executionIds_keptForEveryFacetField(ExecutionFacetField facet) {
        // setup
        ScriptExecutionQueryFilter filter = ScriptExecutionQueryFilter.builder()
                .executionIds(List.of(RUN_A, RUN_B))
                .statuses(List.of(ExecutionStatus.FAILED))
                .initiatedByIds(List.of("user-1"))
                .machineIds(List.of("machine-1"))
                .build();
        when(mongoTemplate.aggregate(any(Aggregation.class), eq(ScriptExecution.class), eq(Document.class)))
                .thenReturn(new AggregationResults<>(List.of(), new Document()));

        // execution
        repository.facet(TENANT_ID, OWNER, filter, null, facet);

        // verifications
        verify(mongoTemplate).aggregate(aggregationCaptor.capture(), eq(ScriptExecution.class), eq(Document.class));
        assertThat(matchStage(aggregationCaptor.getValue())).containsEntry("executionId", RUN_CLAUSE);
    }

    @ParameterizedTest
    @CsvSource({"false, $lt", "true, $gt"})
    void findPage_executionIdsWithCursor_keptInBothDirections(boolean backward, String cursorOperator) {
        // setup
        ScriptExecutionQueryFilter filter = ScriptExecutionQueryFilter.builder()
                .executionIds(List.of(RUN_A, RUN_B))
                .build();

        // execution
        repository.findPage(TENANT_ID, OWNER, filter, SORT_FIELD, Sort.Direction.DESC, CURSOR, backward, 20, null);

        // verifications
        verify(mongoTemplate).find(queryCaptor.capture(), eq(ScriptExecution.class));
        assertThat(queryCaptor.getValue().getQueryObject())
                .containsEntry("executionId", RUN_CLAUSE)
                .containsEntry("_id", new Document(cursorOperator, new ObjectId(CURSOR)));
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void findPage_executionIdsWithCompoundCursor_keptInBothDirections(boolean backward) {
        // setup
        ScriptExecutionQueryFilter filter = ScriptExecutionQueryFilter.builder()
                .executionIds(List.of(RUN_A, RUN_B))
                .build();
        String cursor = "1796000000000|" + CURSOR;

        // execution
        repository.findPage(TENANT_ID, OWNER, filter, "dispatchedAt", Sort.Direction.DESC, cursor, backward, 20, null);

        // verifications
        verify(mongoTemplate).find(queryCaptor.capture(), eq(ScriptExecution.class));
        Document queryObject = queryCaptor.getValue().getQueryObject();
        assertThat(conjunctClause(queryObject, "executionId")).isEqualTo(RUN_CLAUSE);
        assertThat(conjunctClause(queryObject, "$or")).isNotNull();
    }

    @ParameterizedTest
    @MethodSource("noExecutionIds")
    void findPage_nullOrEmptyExecutionIds_queryUnchanged(List<String> executionIds) {
        // setup
        ScriptExecutionQueryFilter filter = ScriptExecutionQueryFilter.builder()
                .executionIds(executionIds)
                .statuses(List.of(ExecutionStatus.FAILED))
                .build();
        Document expected = new Document("tenantId", TENANT_ID)
                .append("scheduleId", SCHEDULE_ID)
                .append("status", new Document("$in", List.of(ExecutionStatus.FAILED)));

        // execution
        repository.findPage(TENANT_ID, OWNER, filter, SORT_FIELD, Sort.Direction.DESC, null, false, 20, null);

        // verifications
        verify(mongoTemplate).find(queryCaptor.capture(), eq(ScriptExecution.class));
        assertThat(queryCaptor.getValue().getQueryObject()).isEqualTo(expected);
    }

    private static Stream<Arguments> noExecutionIds() {
        return Stream.of(Arguments.of((Object) null), Arguments.of(List.of()));
    }

    private static Document matchStage(Aggregation aggregation) {
        return aggregation.toPipeline(Aggregation.DEFAULT_CONTEXT).stream()
                .filter(stage -> stage.containsKey("$match"))
                .map(stage -> stage.get("$match", Document.class))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> searchFields(Object disjunction) {
        return ((List<?>) disjunction).stream()
                .map(Document.class::cast)
                .map(clause -> clause.keySet().iterator().next())
                .toList();
    }

    private static Object conjunctClause(Document node, String key) {
        if (node.containsKey(key)) {
            return node.get(key);
        }
        Object conjuncts = node.get("$and");
        if (!(conjuncts instanceof List<?> list)) {
            return null;
        }
        return list.stream()
                .filter(Document.class::isInstance)
                .map(conjunct -> conjunctClause((Document) conjunct, key))
                .filter(clause -> clause != null)
                .findFirst()
                .orElse(null);
    }
}
