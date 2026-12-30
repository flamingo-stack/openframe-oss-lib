package com.openframe.data.repository.rmm;

import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomScheduleScriptExecutionRepositoryImplRespondedTest {

    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);
    private final CustomScheduleScriptExecutionRepositoryImpl repo =
            new CustomScheduleScriptExecutionRepositoryImpl(mongoTemplate);

    @Test
    @SuppressWarnings("unchecked")
    void countResponded_matchesOnlyFinishedStatuses() {
        when(mongoTemplate.aggregate(any(Aggregation.class), eq(ScriptExecution.class), eq(Document.class)))
                .thenReturn(new AggregationResults<>(List.of(), new Document()));

        repo.countRespondedDevicesByExecutionIds("t1", List.of("exec-1"));

        ArgumentCaptor<Aggregation> captor = ArgumentCaptor.forClass(Aggregation.class);
        verify(mongoTemplate).aggregate(captor.capture(), eq(ScriptExecution.class), eq(Document.class));
        Document match = (Document) captor.getValue().toPipeline(Aggregation.DEFAULT_CONTEXT).getFirst().get("$match");
        List<ExecutionStatus> statuses = (List<ExecutionStatus>) ((Document) match.get("status")).get("$in");
        assertThat(statuses).containsExactlyInAnyOrder(
                ExecutionStatus.SUCCESS, ExecutionStatus.SCRIPT_ERROR, ExecutionStatus.FAILED, ExecutionStatus.CANCELLED);
    }
}
