package com.openframe.data.document.audit;

import lombok.AllArgsConstructor;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@AllArgsConstructor
@Document(collection = "audit_events_unsent")
public class UnsentAuditEvent {

    @Id
    private String id;
    private String message;
}
