package com.openframe.data.document.device.mdm;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Value;
import lombok.experimental.Accessors;
import org.springframework.data.annotation.PersistenceCreator;

/** Controls how an unsuccessful Windows profile creates an incident and an optional ticket. */
@Value
@AllArgsConstructor(access = AccessLevel.PRIVATE, onConstructor_ = @PersistenceCreator)
@Accessors(fluent = true)
public class MdmProfileIncidentRule {

    public static final MdmProfileIncidentRule DEFAULT = new MdmProfileIncidentRule(
            true, MdmProfileSeverity.MEDIUM, false, null, null);

    @JsonProperty("createIncident")
    boolean createIncident;
    @JsonProperty("severity")
    MdmProfileSeverity severity;
    @JsonIgnore
    AutomaticTicketSettings automaticTicket;

    @JsonCreator
    public MdmProfileIncidentRule(@JsonProperty("createIncident") boolean createIncident,
                                  @JsonProperty("severity") MdmProfileSeverity severity,
                                  @JsonProperty("createTicket") boolean createTicket,
                                  @JsonProperty("ticketStatusId") String ticketStatusId,
                                  @JsonProperty("ticketAssigneeId") String ticketAssigneeId) {
        this(createIncident, severity, new AutomaticTicketSettings(createTicket, ticketStatusId, ticketAssigneeId));
    }

    @JsonProperty("createTicket")
    public boolean createTicket() {
        return automaticTicket.enabled();
    }

    @JsonProperty("ticketStatusId")
    public String ticketStatusId() {
        return automaticTicket.statusId();
    }

    @JsonProperty("ticketAssigneeId")
    public String ticketAssigneeId() {
        return automaticTicket.assigneeId();
    }

    public record AutomaticTicketSettings(boolean enabled, String statusId, String assigneeId) {}
}
