package com.openframe.external.controller;

import com.openframe.core.dto.ErrorResponse;
import com.openframe.external.dto.ticket.TicketAttachmentDownloadResponse;
import com.openframe.external.security.ApiKeyPrincipalResolver;
import com.openframe.external.service.TicketAttachmentDownloadService;
import com.openframe.external.web.ApiCaller;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RequiresPermission(Permissions.TICKETS_VIEW)
@RestController
@RequestMapping("/api/v1/tickets")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Tickets API v1", description = "Ticket management endpoints")
public class TicketAttachmentController {

    private final TicketAttachmentDownloadService ticketAttachmentDownloadService;
    private final ApiKeyPrincipalResolver principalResolver;

    @Operation(summary = "Get a ticket file download link",
            description = "Returns a short-lived signed URL to download a file listed in the ticket's attachments. "
                    + "The link expires after 15 minutes; request a new one for each download.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Download link issued"),
            @ApiResponse(responseCode = "404", description = "Ticket not found, or it has no such file",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/{ticketId}/attachments/{attachmentId}/download-url")
    public TicketAttachmentDownloadResponse getAttachmentDownloadUrl(
            @Parameter(description = "Ticket ID") @PathVariable String ticketId,
            @Parameter(description = "Attachment ID from the ticket's attachments") @PathVariable String attachmentId,
            @Parameter(hidden = true) ApiCaller caller) {

        log.debug("Generating download URL for attachment {} of ticket {} - userId: {}, apiKeyId: {}",
                attachmentId, ticketId, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        String downloadUrl = ticketAttachmentDownloadService
                .generateDownloadUrl(principal, ticketId, attachmentId).url();
        return new TicketAttachmentDownloadResponse(downloadUrl);
    }
}
