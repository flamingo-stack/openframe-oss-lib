package com.openframe.external.controller;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.TicketCreation;
import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.api.dto.ticket.TransitionTicketInput;
import com.openframe.api.dto.ticket.UpdateTicketInput;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.ticket.*;
import com.openframe.core.dto.ErrorResponse;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.external.web.ApiCaller;
import com.openframe.external.dto.ticket.*;
import com.openframe.external.mapper.TicketMapper;
import com.openframe.external.security.ApiKeyPrincipalResolver;
import com.openframe.external.service.TicketReadService;
import com.openframe.external.util.ExternalCursors;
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
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_ADD;
import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_DELETE;
import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_UPDATE;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditDetailKey.NOTE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.TAG_IDS;
import static com.openframe.data.document.audit.AuditTargetType.TICKET;
import static org.springframework.http.HttpStatus.*;
import static org.springframework.util.StringUtils.hasText;

/**
 * External REST API for tickets. Runs the shared ticket domain services (openframe-api-lib) on
 * behalf of the API key owner, so behaviour — numbering, lifecycle rules, notifications — is the
 * same as in the dashboard.
 */
@RequiresPermission(Permissions.TICKETS_VIEW)
@RestController
@RequestMapping("/api/v1/tickets")
@RequiredArgsConstructor
@Slf4j
@Validated
@Tag(name = "Tickets API v1", description = "Ticket management endpoints")
public class TicketController {

    private final TicketService ticketService;
    private final TicketFilterService ticketFilterService;
    private final TicketStatusService ticketStatusService;
    private final TicketTagService ticketTagService;
    private final TicketNoteService ticketNoteService;
    private final TicketStatisticsService ticketStatisticsService;
    private final TicketLifecycleService ticketLifecycleService;
    private final TicketReadService ticketReadService;
    private final TicketMapper ticketMapper;
    private final ApiKeyPrincipalResolver principalResolver;
    private final TicketDedupService ticketDedupService;
    private final ApiAudit apiAudit;

    @Operation(summary = "Get list of tickets",
            description = "Retrieve a cursor-paginated list of tickets with optional filtering, search and sorting. " +
                    "Cursors are ticket ids taken from pageInfo.endCursor.")
    @GetMapping
    @ResponseStatus(OK)
    public TicketsResponse getTickets(
            @Parameter(description = "Status ids to filter by (see /statuses)")
            @RequestParam(required = false) List<String> statusIds,
            @Parameter(description = "Customer ids to filter by")
            @RequestParam(required = false) List<String> customerIds,
            @Parameter(description = "Assignee user IDs to filter by")
            @RequestParam(required = false) List<String> assigneeIds,
            @Parameter(description = "Tag ids to filter by (see /tags)")
            @RequestParam(required = false) List<String> tagIds,
            @Parameter(description = "Search in title, description, ticket number, device, customer and assignee")
            @RequestParam(required = false) String search,
            @Parameter(description = "Maximum number of items to return (default: 20, max: 100)")
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) Integer limit,
            @Parameter(description = "Cursor for pagination (ticket id from pageInfo.endCursor). An unreadable cursor is rejected with 400.")
            @RequestParam(required = false) String cursor,
            @Parameter(description = "Field to sort by (e.g. createdAt, updatedAt, ticketNumber, statusKind, customerName, assignedName, deviceHostname)")
            @RequestParam(required = false) String sortField,
            @Parameter(description = "Sort direction (ASC or DESC), default: DESC")
            @RequestParam(required = false, defaultValue = "DESC") String sortDirection,
            @Parameter(description = "PSA system of the reference to look up; requires externalId")
            @RequestParam(required = false) @Size(max = 50) String externalSystem,
            @Parameter(description = "PSA ticket id of the reference to look up; requires externalSystem")
            @RequestParam(required = false) @Size(max = 100) String externalId,
            @Parameter(description = "Only tickets changed at or after this time (ISO-8601): edited, moved or with a new message")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant updatedFrom,
            @Parameter(description = "Alert dedup key the ticket was created with")
            @RequestParam(required = false) @Size(max = 200) String dedupKey,
            @Parameter(hidden = true) ApiCaller caller) {
        if (hasText(externalSystem) != hasText(externalId)) {
            throw new ValidationException("externalSystem and externalId must be given together");
        }

        log.debug("Getting tickets - userId: {}, apiKeyId: {}, limit: {}, cursor: {}, search: {}, sortField: {}, sortDirection: {}",
                caller.userId(), caller.apiKeyId(), limit, cursor, search, sortField, sortDirection);

        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        TicketFilterInput filter = filter(statusIds, customerIds, assigneeIds, tagIds);
        if (hasText(externalSystem)) {
            filter.setExternalSystem(externalSystem);
            filter.setExternalId(externalId);
        }
        filter.setUpdatedFrom(updatedFrom);
        filter.setDedupKey(dedupKey);
        CountedGenericQueryResult<Ticket> result = ticketService.getTickets(
                principal,
                filter,
                CursorPaginationCriteria.builder().cursor(ExternalCursors.requireTicketCursor(cursor)).limit(limit).build(),
                search,
                SortInput.from("customerName".equals(sortField) ? "organizationName" : sortField, sortDirection));
        return ticketMapper.toTicketsResponse(result, ticketReadService.toResponses(principal, result.getItems()));
    }

    @Operation(summary = "Get ticket filter options",
            description = "Retrieve the available status, customer, assignee and tag filter values")
    @GetMapping("/filters")
    @ResponseStatus(OK)
    public TicketFiltersResponse getTicketFilters(
            @RequestParam(required = false) List<String> statusIds,
            @RequestParam(required = false) List<String> customerIds,
            @RequestParam(required = false) List<String> assigneeIds,
            @RequestParam(required = false) List<String> tagIds,
            @Parameter(hidden = true) ApiCaller caller) {

        log.debug("Getting ticket filters - userId: {}, apiKeyId: {}", caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        return ticketMapper.toFiltersResponse(ticketFilterService.getFilters(
                principal, filter(statusIds, customerIds, assigneeIds, tagIds)).join());
    }

    @Operation(summary = "Get ticket statuses",
            description = "Retrieve the tenant's ticket lifecycle statuses (system and custom) in board order")
    @GetMapping("/statuses")
    @ResponseStatus(OK)
    public List<TicketStatusResponse> getTicketStatuses(
            @Parameter(hidden = true) ApiCaller caller) {

        log.debug("Getting ticket statuses - userId: {}, apiKeyId: {}", caller.userId(), caller.apiKeyId());
        principalResolver.resolve(caller.userId());
        return ticketMapper.toStatusResponses(ticketStatusService.list());
    }

    @Operation(summary = "Get ticket tags", description = "Retrieve the tags available for tickets")
    @GetMapping("/tags")
    @ResponseStatus(OK)
    public List<TicketTagResponse> getTicketTags(
            @Parameter(hidden = true) ApiCaller caller) {

        log.debug("Getting ticket tags - userId: {}, apiKeyId: {}", caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        return ticketMapper.toTagResponses(ticketTagService.getTags(principal));
    }

    @Operation(summary = "Get ticket statistics", description = "Retrieve ticket counts per status and resolution metrics")
    @GetMapping("/statistics")
    @ResponseStatus(OK)
    public TicketStatisticsResponse getTicketStatistics(
            @Parameter(hidden = true) ApiCaller caller) {

        log.debug("Getting ticket statistics - userId: {}, apiKeyId: {}", caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        return ticketMapper.toStatisticsResponse(ticketStatisticsService.getStatistics(principal));
    }

    @Operation(summary = "Get ticket by ID", description = "Retrieve a single ticket with its tags, notes and attachments")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/{id}")
    @ResponseStatus(OK)
    public TicketResponse getTicket(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(hidden = true) ApiCaller caller) {

        log.debug("Getting ticket {} - userId: {}, apiKeyId: {}", id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        return ticketReadService.toResponse(principal, ticketReadService.requireTicket(principal, id));
    }

    @Operation(summary = "Create a ticket",
            description = "Create a ticket on behalf of the API key owner, exactly as from the dashboard: the ticket gets " +
                    "the next ticket number, lands in the requested (or first custom) status and the assignee is notified.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Ticket created",
                    content = @Content(schema = @Schema(implementation = TicketResponse.class))),
            @ApiResponse(responseCode = "200", description = "Alert repeat added to the open ticket with the same dedupKey",
                    content = @Content(schema = @Schema(implementation = TicketResponse.class))),
            @ApiResponse(responseCode = "404", description = "An assignee, requester, device, customer, status or tag in the request does not exist",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "The device or the requester does not belong to the selected customer, the person cannot be a requester, or requesters are not turned on",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @PostMapping
    public ResponseEntity<TicketResponse> createTicket(
            @Valid @RequestBody CreateTicketRequest request,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Creating ticket '{}' - userId: {}, apiKeyId: {}", request.title(), caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        CreateTicketInput input = CreateTicketInput.builder()
                .title(request.title())
                .description(request.description())
                .statusId(request.statusId())
                .deviceId(request.deviceId())
                .organizationId(request.customerId())
                .assigneeId(request.assigneeId())
                .requesterId(request.requesterId())
                .tagIds(request.tagIds())
                .creationSource(TicketCreationSource.API)
                .externalRef(ticketMapper.toExternalRef(request.externalRef()))
                .dedupKey(request.dedupKey())
                .build();
        TicketCreation creation = ticketDedupService.createOrRepeat(principal, input);
        TicketResponse body = ticketReadService.toResponse(principal, creation.ticket());
        HttpStatus status = creation.created() ? CREATED : OK;
        return ResponseEntity.status(status).body(body);
    }

    @Operation(summary = "Update a ticket",
            description = "Partially update title, description, linked device/customer, assignee and tags. " +
                    "Use the transition endpoint to change the status.")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found, or an assignee, requester, device, customer or tag in the request does not exist",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "The device or the requester does not belong to the selected customer, the person cannot be a requester, or requesters are not turned on",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @PatchMapping("/{id}")
    @ResponseStatus(OK)
    public TicketResponse updateTicket(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Valid @RequestBody UpdateTicketRequest request,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Updating ticket {} - userId: {}, apiKeyId: {}", id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        UpdateTicketInput input = UpdateTicketInput.builder()
                .id(id)
                .title(request.title())
                .description(request.description())
                .deviceId(request.deviceId())
                .organizationId(request.customerId())
                .assigneeId(request.assigneeId())
                .requesterId(request.requesterId())
                .tagIds(request.tagIds())
                .build();
        return ticketReadService.toResponse(principal, ticketService.updateTicket(principal, id, input));
    }

    @Operation(summary = "Transition a ticket to another status",
            description = "Move the ticket to one of its availableTransitions. Resolving stamps resolvedAt/resolvedBy; " +
                    "leaving AI assistance hands the conversation over to a technician.")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket or status not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Transition not allowed from the current status",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @PostMapping("/{id}/transition")
    @ResponseStatus(OK)
    public TicketResponse transitionTicket(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Valid @RequestBody TransitionTicketRequest request,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Transitioning ticket {} to status {} - userId: {}, apiKeyId: {}", id, request.toStatusId(), caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        TransitionTicketInput input = TransitionTicketInput.builder()
                .ticketId(id)
                .toStatusId(request.toStatusId())
                .reason(request.reason())
                .build();
        return ticketReadService.toResponse(principal, ticketLifecycleService.transition(principal, input));
    }

    @Operation(summary = "Set the ticket's PSA reference",
            description = "Set or replace the reference to the ticket's counterpart in your PSA. " +
                    "Find the ticket by it later with GET /api/v1/tickets?externalSystem=&externalId=.")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "The reference is already set on another ticket; the message names it",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @PutMapping("/{id}/external-ref")
    @ResponseStatus(OK)
    public TicketResponse setExternalRef(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Valid @RequestBody TicketExternalRefRequest request,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Setting external ref of ticket {} - userId: {}, apiKeyId: {}", id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        return ticketReadService.toResponse(principal,
                ticketService.setExternalRef(principal, id, ticketMapper.toExternalRef(request)));
    }

    @Operation(summary = "Clear the ticket's PSA reference")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @DeleteMapping("/{id}/external-ref")
    @ResponseStatus(OK)
    public TicketResponse clearExternalRef(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Clearing external ref of ticket {} - userId: {}, apiKeyId: {}", id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        return ticketReadService.toResponse(principal, ticketService.clearExternalRef(principal, id));
    }

    @Operation(summary = "Assign a ticket", description = "Assign the ticket to a user (the assignee is notified)")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found, or the assignee does not exist",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @PutMapping("/{id}/assignee")
    @ResponseStatus(OK)
    public TicketResponse assignTicket(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Valid @RequestBody AssignTicketRequest request,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Assigning ticket {} to {} - userId: {}, apiKeyId: {}", id, request.assigneeId(), caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        return ticketReadService.toResponse(principal, ticketService.assignTicket(principal, id, request.assigneeId()));
    }

    @Operation(summary = "Unassign a ticket", description = "Remove the current assignee")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @DeleteMapping("/{id}/assignee")
    @ResponseStatus(OK)
    public TicketResponse unassignTicket(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Unassigning ticket {} - userId: {}, apiKeyId: {}", id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        return ticketReadService.toResponse(principal, ticketService.unassignTicket(principal, id));
    }

    @Operation(summary = "Unlink the device", description = "Remove the linked device from the ticket")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @DeleteMapping("/{id}/device")
    @ResponseStatus(OK)
    public TicketResponse unlinkDevice(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Unlinking device from ticket {} - userId: {}, apiKeyId: {}", id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        return ticketReadService.toResponse(principal, ticketService.unlinkDeviceFromTicket(principal, id));
    }

    @Operation(summary = "Unlink the requester", description = "Remove the person who raised the ticket from the ticket")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Requesters are not turned on",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @DeleteMapping("/{id}/requester")
    @ResponseStatus(OK)
    public TicketResponse unlinkRequester(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Unlinking requester from ticket {} - userId: {}, apiKeyId: {}", id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        Ticket unlinked = ticketService.unlinkRequesterFromTicket(principal, id);
        return ticketReadService.toResponse(principal, unlinked);
    }

    @Operation(summary = "Unlink the customer",
            description = "Remove the linked customer (and, as a consequence, the linked device) from the ticket")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @DeleteMapping("/{id}/customer")
    @ResponseStatus(OK)
    public TicketResponse unlinkCustomer(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Unlinking customer from ticket {} - userId: {}, apiKeyId: {}", id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        return ticketReadService.toResponse(principal, ticketService.unlinkOrganizationFromTicket(principal, id));
    }

    @Operation(summary = "Add a tag to a ticket")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @PostMapping("/{id}/tags/{tagId}")
    @ResponseStatus(OK)
    public TicketResponse addTag(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(description = "Tag ID (see /tags)") @PathVariable String tagId,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Adding tag {} to ticket {} - userId: {}, apiKeyId: {}", tagId, id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        apiAudit.lookUp(TICKET_TAG_ADD, TICKET, id, Map.of(TAG_IDS.getKey(), List.of(tagId)),
                () -> ticketReadService.requireTicket(principal, id));
        ticketTagService.addTagToTicket(principal, id, tagId);
        return getTicket(id, caller);
    }

    @Operation(summary = "Remove a tag from a ticket")
    @ApiResponses({
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @DeleteMapping("/{id}/tags/{tagId}")
    @ResponseStatus(OK)
    public TicketResponse removeTag(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(description = "Tag ID") @PathVariable String tagId,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Removing tag {} from ticket {} - userId: {}, apiKeyId: {}", tagId, id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        apiAudit.lookUp(TICKET_TAG_REMOVE, TICKET, id, Map.of(TAG_IDS.getKey(), List.of(tagId)),
                () -> ticketReadService.requireTicket(principal, id));
        ticketTagService.removeTagFromTicket(principal, id, tagId);
        return getTicket(id, caller);
    }

    @Operation(summary = "Add an internal note to a ticket")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Note created",
                    content = @Content(schema = @Schema(implementation = TicketNoteResponse.class))),
            @ApiResponse(responseCode = "404", description = "Ticket not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @PostMapping("/{id}/notes")
    @ResponseStatus(CREATED)
    public TicketNoteResponse addNote(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Valid @RequestBody TicketNoteRequest request,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Adding note to ticket {} - userId: {}, apiKeyId: {}", id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        apiAudit.lookUp(TICKET_NOTE_ADD, TICKET, id, Map.of(), () -> ticketReadService.requireTicket(principal, id));
        return ticketMapper.toNoteResponse(ticketNoteService.addNote(principal, id, request.content()));
    }

    @Operation(summary = "Update a ticket note", description = "Only the note author can edit it")
    @ApiResponses({
            @ApiResponse(responseCode = "403", description = "Only the note author may change it",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Note not found on this ticket",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @PutMapping("/{id}/notes/{noteId}")
    @ResponseStatus(OK)
    public TicketNoteResponse updateNote(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(description = "Note ID") @PathVariable String noteId,
            @Valid @RequestBody TicketNoteRequest request,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Updating note {} on ticket {} - userId: {}, apiKeyId: {}", noteId, id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        lookUpNote(TICKET_NOTE_UPDATE, id, noteId);
        return ticketMapper.toNoteResponse(ticketNoteService.updateNote(principal, noteId, request.content()));
    }

    @Operation(summary = "Delete a ticket note", description = "Only the note author can delete it")
    @ApiResponses({
            @ApiResponse(responseCode = "403", description = "Only the note author may change it",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Note not found on this ticket",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @RequiresPermission(Permissions.TICKETS_MANAGE)
    @DeleteMapping("/{id}/notes/{noteId}")
    @ResponseStatus(NO_CONTENT)
    public void deleteNote(
            @Parameter(description = "Ticket ID") @PathVariable String id,
            @Parameter(description = "Note ID") @PathVariable String noteId,
            @Parameter(hidden = true) ApiCaller caller) {

        log.info("Deleting note {} on ticket {} - userId: {}, apiKeyId: {}", noteId, id, caller.userId(), caller.apiKeyId());
        AuthPrincipal principal = principalResolver.resolve(caller.userId());
        lookUpNote(TICKET_NOTE_DELETE, id, noteId);
        ticketNoteService.deleteNote(principal, noteId);
    }

    private void lookUpNote(AuditAction action, String ticketId, String noteId) {
        apiAudit.lookUp(action, TICKET, ticketId, Map.of(NOTE_IDS.getKey(), List.of(noteId)),
                () -> requireVisibleNote(ticketId, noteId));
    }

    // The note service also hides a note whose ticket the caller cannot see.
    private void requireVisibleNote(String ticketId, String noteId) {
        ticketReadService.requireNote(ticketId, noteId);
        ticketNoteService.requireNote(noteId);
    }

    private static TicketFilterInput filter(List<String> statusIds, List<String> customerIds,
                                            List<String> assigneeIds, List<String> tagIds) {
        return TicketFilterInput.builder()
                .statusIds(statusIds)
                .organizationIds(customerIds)
                .assigneeIds(assigneeIds)
                .tagIds(tagIds)
                .build();
    }
}
