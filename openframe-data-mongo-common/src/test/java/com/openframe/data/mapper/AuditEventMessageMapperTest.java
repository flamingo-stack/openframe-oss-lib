package com.openframe.data.mapper;

import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.model.audit.AuditEventMessage;
import com.openframe.data.service.AuditDocumentConverter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventMessageMapperTest {

    @Mock private AuditDocumentConverter documentConverter;

    @InjectMocks private AuditEventMessageMapperImpl mapper;

    @Test
    void toMessage_eventWithDetailsAndChanges_writesTheTimeInMillisecondsAndEachMapAsItsOwnText() {
        // setup
        Map<String, Object> details = Map.of("via", "dialog");
        Map<String, AuditChange> changes = Map.of("title", new AuditChange("Printer broken", "Printer offline"));
        AuditEvent event = AuditEvent.builder()
                .occurredAt(Instant.ofEpochMilli(1_798_539_330_123L))
                .details(details)
                .changes(changes)
                .build();
        when(documentConverter.jsonTextOf(details)).thenReturn("text of the details");
        when(documentConverter.jsonTextOf(changes)).thenReturn("text of the changes");

        // execution
        AuditEventMessage message = mapper.toMessage(event);

        // verifications
        AuditEventMessage expected = AuditEventMessage.builder()
                .occurredAt(1_798_539_330_123L)
                .details("text of the details")
                .changes("text of the changes")
                .build();
        assertThat(message).isEqualTo(expected);
    }
}
