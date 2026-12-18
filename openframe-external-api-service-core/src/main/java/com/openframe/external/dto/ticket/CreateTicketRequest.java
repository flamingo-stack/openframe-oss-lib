package com.openframe.external.dto.ticket;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

@Schema(description = "Create ticket request")
public record CreateTicketRequest(
        @NotBlank(message = "Title is required")
        @Size(max = 255)
        @Schema(description = "Ticket title", requiredMode = Schema.RequiredMode.REQUIRED)
        String title,

        @Size(max = 5000)
        @Schema(description = "Ticket description")
        String description,

        @Schema(description = "Initial status id: any custom status, or the TECH_REQUIRED system status. " +
                "Defaults to the first custom status. See GET /api/v1/tickets/statuses.")
        String statusId,

        @Schema(description = "machineId of the device to link")
        String deviceId,

        @Schema(description = "Customer id to link. Derived from the device when omitted; must match the device's customer when both are given.")
        String customerId,

        @Schema(description = "User ID to assign the ticket to")
        String assigneeId,

        @Schema(description = "Id of the person who raised the ticket; must be at the ticket's customer")
        String requesterId,

        @Size(max = 20)
        @Schema(description = "Tag ids to assign (see GET /api/v1/tickets/tags)")
        List<String> tagIds,

        @Valid
        @Schema(description = "PSA reference to keep on the ticket. A reference already on another ticket is rejected with 409.")
        TicketExternalRefRequest externalRef,

        // 1-200 characters once stripped the way the key is stored (String.strip), line breaks allowed.
        @Pattern(regexp = "(?s)\\p{javaWhitespace}*\\P{javaWhitespace}(.{0,198}\\P{javaWhitespace})?\\p{javaWhitespace}*", message = "must be 1-200 characters, not counting leading and trailing spaces")
        @Schema(description = "Dedup key of an alert from another tool, 1-200 characters, unique per tenant. While a " +
                "ticket with this key is open, a repeat adds to it instead of opening a new ticket: the repeat counter " +
                "grows, a note records the alert when its title or description changed, the rest of the request is " +
                "ignored and the response is 200. Once that ticket is resolved, the key opens a new ticket. Use a tool " +
                "prefix, e.g. `sentinelone:<alertId>`, so keys of different tools never meet.",
                example = "sentinelone:1873402")
        String dedupKey
) {
}
