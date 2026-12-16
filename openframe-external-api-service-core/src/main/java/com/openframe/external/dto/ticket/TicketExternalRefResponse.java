package com.openframe.external.dto.ticket;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The ticket's counterpart in your PSA")
public record TicketExternalRefResponse(
        @Schema(description = "The outside system", example = "halo") String system,
        @Schema(description = "The ticket's id or number in that system", example = "48213") String id,
        @Schema(description = "Link to the ticket in that system", example = "https://psa.example.com/tickets/48213") String url
) {
}
