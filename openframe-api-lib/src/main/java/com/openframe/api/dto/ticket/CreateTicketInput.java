package com.openframe.api.dto.ticket;

import com.openframe.data.document.ticket.TicketExternalRef;
import com.openframe.data.document.ticket.TicketCreationSource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Create-ticket command (dashboard GraphQL input and external REST request both map onto it). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateTicketInput {
    @NotBlank
    @Size(max = 255)
    private String title;
    @Size(max = 5000)
    private String description;
    /** Lifecycle feature: initial custom status for manually created tickets (defaults to first custom). */
    private String statusId;
    private String deviceId;
    private String organizationId;
    private String assigneeId;
    private String requesterId;
    // TODO: insight is a SaaS concept and should not be named here.
    /** Raw insight id when the ticket is filed from an insight; links the two on create. */
    private String insightId;
    // Raw insight group id when the ticket is filed from a group; links the two on create.
    private String insightGroupId;
    // Set by the caller that knows where the request came from (the external API); null keeps the default.
    private TicketCreationSource creationSource;
    // External API only: an alert's dedup key; null on every other create.
    private String dedupKey;
    @Size(max = 20)
    private List<String> tagIds;
    //TODO Backward compatibility alias. Remove after FE alignment
    @Deprecated
    private List<String> labelIds;
    @Size(max = 20)
    private List<String> tempAttachmentIds;
    @Size(max = 50)
    private List<String> assignedOrganizationIds;
    @Size(max = 50)
    private List<String> assignedDeviceIds;
    @Size(max = 50)
    private List<String> assignedTicketIds;
    @Size(max = 50)
    private List<String> assignedKnowledgeArticleIds;
    /** PSA reference; admin creates only (the External API). */
    @Valid
    private TicketExternalRef externalRef;
}
