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
    List<String> organizationIds;
    boolean withoutOrganization;
    List<String> deviceIds;
    String correlationId;
    String parentEventId;
    String rootEventId;
    List<String> remoteSessionIds;
    boolean topLevelOnly;
    String search;
    /**
     * When true, {@link #search} leaves out what technicians wrote to Mingo in chats that only have the searched
     * name in their title.
     * <p>
     * Every message of a chat is an audit event that carries the chat's title. After a few chats titled
     * "Simon Achebe Sign-In", a search for Simon returns mostly those messages and not what Simon did.
     * <p>
     * Still found: messages Simon wrote himself, messages of end users to Fae, and other actions on a chat, such as
     * archiving it.
     */
    boolean withoutMingoChatTitles;
}
