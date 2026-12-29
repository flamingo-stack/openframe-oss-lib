package com.openframe.api.dto.audit;

import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditOutcome;
import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.List;

@Value
@Builder(toBuilder = true)
public class AuditEventFilterCriteria {
    Instant occurredFrom;
    Instant occurredTo;
    List<AuditActorType> actorTypes;
    List<String> actorIds;
    List<String> actions;
    List<AuditOutcome> outcomes;
    List<String> targetTypes;
    List<String> targetIds;
    /**
     * Holds the id of the chat the technician is in right now, so that when they ask the AI assistant to search for
     * "Zoom", the AI assistant doesn't find events of that same chat.
     */
    String excludedTargetId;
    List<String> organizationIds;
    boolean withoutOrganization;
    List<String> deviceIds;
    String correlationId;
    List<String> parentEventIds;
    List<String> rootEventIds;
    List<String> remoteSessionIds;
    boolean topLevelOnly;
    String search;
    /**
     * When a technician asks "What happened with Zoom?", the AI assistant finds what was done with Zoom, for example
     * that it was installed on a PC. Without this field, it would also find what technicians asked the AI assistant
     * about Zoom in any chat. These questions are still found by the technician's name. The field is false when the
     * technician asks about the chats themselves, for example "Which chats were about Zoom?".
     */
    boolean withoutMessagesToAssistant;
}
