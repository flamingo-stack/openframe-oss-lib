package com.openframe.data.repository.fleet.software;

import com.openframe.data.document.fleet.software.FleetHostSoftwareEntry;
import com.openframe.data.document.fleet.software.FleetHostSoftwareWindowsDetails;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.FindAndReplaceOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetSoftwareMirrorRepositoryTest {

    private static final FleetHostSoftwareEntry ROW = new FleetHostSoftwareEntry("7:9", 7L, 9L);

    @Mock private MongoTemplate mongoTemplate;
    @Mock private BulkOperations bulk;
    @InjectMocks private FleetSoftwareMirrorRepository repository;

    @Test
    void write_savedAndDeletedRows_goInOneBulk() {
        when(mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, FleetHostSoftwareEntry.class)).thenReturn(bulk);

        repository.write(FleetHostSoftwareEntry.class, Map.of("7:9", ROW), List.of("7:10", "7:11"));

        ArgumentCaptor<FindAndReplaceOptions> options = ArgumentCaptor.captor();
        verify(bulk).replaceOne(eq(Query.query(Criteria.where("_id").is("7:9"))), eq(ROW), options.capture());
        assertThat(options.getValue().isUpsert()).isTrue();
        verify(bulk).remove(Query.query(Criteria.where("_id").in(List.of("7:10", "7:11"))));
        verify(bulk).execute();
    }

    @Test
    void write_nothingDeleted_sendsNoDelete() {
        when(mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, FleetHostSoftwareEntry.class)).thenReturn(bulk);

        repository.write(FleetHostSoftwareEntry.class, Map.of("7:9", ROW), List.of());

        verify(bulk, never()).remove(any(Query.class));
        verify(bulk).execute();
    }

    @Test
    void write_nothingChanged_doesNotCallMongo() {
        repository.write(FleetHostSoftwareEntry.class, Map.of(), List.of());

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void deleteWindowsDetailsOf_deletesBySoftwareId() {
        repository.deleteWindowsDetailsOf(List.of(9L));

        verify(mongoTemplate).remove(
                Query.query(Criteria.where("softwareId").in(List.of(9L))), FleetHostSoftwareWindowsDetails.class);
    }
}
