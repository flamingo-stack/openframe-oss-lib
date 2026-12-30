package com.openframe.external.controller;

import com.openframe.core.dto.ErrorResponse;
import com.openframe.external.dto.ticket.TicketConversationResponse;
import com.openframe.external.security.ApiKeyPrincipalResolver;
import com.openframe.external.service.TicketConversationService;
import com.openframe.external.web.ApiCaller;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RequiresPermission(Permissions.TICKETS_VIEW)
@RestController
@RequestMapping("/api/v1/tickets")
@RequiredArgsConstructor
@Slf4j
@Validated
@Tag(name = "Tickets API v1", description = "Ticket management endpoints")
public class TicketConversationController {

    private final TicketConversationService ticketConversationService;
    private final ApiKeyPrincipalResolver principalResolver;

    @Operation(summary = "Get a ticket's conversation",
            description = "The ticket's conversation in one timeline, oldest first: what the client saw in chat or by email "
                    + "(the client's, Fae's and the technicians' messages) and the internal notes. The technician's own chat "
                    + "with Mingo, AI reasoning and tool calls are not included. Attachments carry metadata only.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "A page of the conversation"),
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/{id}/conversation")
    public TicketConversationResponse getConversation(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(description = "Maximum number of entries to return (1-100)")
            @RequestParam(defaultValue = "" + TicketConversationService.DEFAULT_LIMIT) @Min(1) @Max(100) Integer limit,
            @Parameter(description = "Cursor for the next page (pageInfo.endCursor). An unreadable cursor is rejected with 400.")
            @RequestParam(required = false) String cursor,
            @Parameter(hidden = true) ApiCaller caller) {

        log.debug("Getting conversation of ticket {} - userId: {}, apiKeyId: {}, limit: {}", id, caller.userId(),
                caller.apiKeyId(), limit);
        return ticketConversationService.getConversation(principalResolver.resolve(caller.userId()), id, cursor, limit);
    }
}
