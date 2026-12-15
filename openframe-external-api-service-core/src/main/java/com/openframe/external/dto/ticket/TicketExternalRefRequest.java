package com.openframe.external.dto.ticket;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "The ticket's counterpart in your PSA. One per ticket; a system and id pair belongs to one ticket only. Stored without surrounding spaces and with the system in lower case, so \"Halo\" and \"halo\" are the same reference.")
public record TicketExternalRefRequest(
        @NotBlank(message = "system is required")
        @Size(max = 50)
        @Schema(description = "The outside system", example = "halo", requiredMode = Schema.RequiredMode.REQUIRED)
        String system,

        @NotBlank(message = "id is required")
        @Size(max = 100)
        @Schema(description = "The ticket's id or number in that system", example = "48213",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String id,

        @Size(max = 2048)
        @Pattern(regexp = "^https?://\\S+$", message = "url must be an http or https link")
        @Schema(description = "Link to the ticket in that system", example = "https://psa.example.com/tickets/48213")
        String url
) {
}
