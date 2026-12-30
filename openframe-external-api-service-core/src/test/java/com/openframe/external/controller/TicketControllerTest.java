package com.openframe.external.controller;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.TicketCreation;
import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.api.dto.ticket.TicketFilterOption;
import com.openframe.api.dto.ticket.TicketFilters;
import com.openframe.api.dto.ticket.TicketStatistics;
import com.openframe.api.dto.ticket.TicketStatusDefinitionCount;
import com.openframe.api.dto.ticket.TransitionTicketInput;
import com.openframe.api.dto.ticket.UpdateTicketInput;
import com.openframe.api.exception.ticket.InvalidTicketTransitionException;
import com.openframe.api.exception.ticket.TicketExternalRefConflictException;
import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.api.exception.ticket.TicketRequesterRefusedException;
import com.openframe.api.exception.ticket.TicketStatusNotFoundException;
import com.openframe.api.service.ApiAudit;
import com.openframe.audit.test.RecordedAudit;
import com.openframe.core.exception.BaseGlobalExceptionHandler;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.external.exception.GlobalExceptionHandler;
import com.openframe.external.exception.TicketNoteNotFoundException;
import com.openframe.api.service.ticket.TicketDedupService;
import com.openframe.api.service.ticket.TicketFilterService;
import com.openframe.api.service.ticket.TicketLifecycleService;
import com.openframe.api.service.ticket.TicketNoteService;
import com.openframe.api.service.ticket.TicketService;
import com.openframe.api.service.ticket.TicketStatisticsService;
import com.openframe.api.service.ticket.TicketStatusService;
import com.openframe.api.service.ticket.TicketTagService;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketExternalRef;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.external.dto.ticket.TicketResponse;
import com.openframe.external.mapper.TicketMapper;
import com.openframe.external.security.ApiKeyPrincipalResolver;
import com.openframe.external.service.TicketReadService;
import com.openframe.external.support.ExternalApiMockMvc;
import com.openframe.security.authentication.AuthPrincipal;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static com.openframe.external.support.ExternalApiMockMvc.USER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class TicketControllerTest {

    private static final String BASE = "/api/v1/tickets";
    private static final String TICKET_ID = "65f0c0ffee0123456789abcd";
    private static final Instant CREATED_AT = Instant.parse("2026-01-10T08:00:00.123456789Z");

    @Mock
    private TicketService ticketService;
    @Mock
    private TicketFilterService ticketFilterService;
    @Mock
    private TicketStatusService ticketStatusService;
    @Mock
    private TicketTagService ticketTagService;
    @Mock
    private TicketNoteService ticketNoteService;
    @Mock
    private TicketStatisticsService ticketStatisticsService;
    @Mock
    private TicketLifecycleService ticketLifecycleService;
    @Mock
    private TicketReadService ticketReadService;
    @Mock
    private ApiKeyPrincipalResolver principalResolver;
    @Mock
    private TicketDedupService ticketDedupService;

    private final RecordedAudit audit = RecordedAudit.withoutRecords(GlobalExceptionHandler.class,
            BaseGlobalExceptionHandler.class);
    private final ApiAudit apiAudit = new ApiAudit(audit.runner(), audit.recorder(),
            mock(IntegratedToolRepository.class), mock(ToolConnectionRepository.class),
            mock(MachineRepository.class));

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = ExternalApiMockMvc.standalone(new TicketController(
                ticketService, ticketFilterService, ticketStatusService, ticketTagService, ticketNoteService,
                ticketStatisticsService, ticketLifecycleService, ticketReadService, new TicketMapper(),
                principalResolver, ticketDedupService, apiAudit));
    }

    @Test
    void listWithoutParamsUsesDefaultsAndReturnsThePage() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        List<Ticket> items = List.of(ticket());
        CountedGenericQueryResult<Ticket> result = CountedGenericQueryResult.<Ticket>builder()
                .items(items)
                .pageInfo(PageInfo.builder().hasNextPage(true).startCursor(TICKET_ID).endCursor(TICKET_ID).build())
                .filteredCount(37)
                .build();
        when(ticketService.getTickets(same(principal), any(), any(), any(), any())).thenReturn(result);
        when(ticketReadService.toResponses(same(principal), same(items))).thenReturn(List.of(ticketResponse()));

        mockMvc.perform(get(BASE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tickets.length()").value(1))
                .andExpect(jsonPath("$.tickets[0].id").value(TICKET_ID))
                .andExpect(jsonPath("$.tickets[0].ticketNumber").value(42))
                .andExpect(jsonPath("$.tickets[0].customerId").value("org-1"))
                .andExpect(jsonPath("$.tickets[0].createdAt").value("2026-01-10T08:00:00.123Z"))
                .andExpect(jsonPath("$.pageInfo.hasNextPage").value(true))
                .andExpect(jsonPath("$.pageInfo.endCursor").value(TICKET_ID))
                .andExpect(jsonPath("$.filteredCount").value(37));

        ArgumentCaptor<TicketFilterInput> filter = ArgumentCaptor.forClass(TicketFilterInput.class);
        ArgumentCaptor<CursorPaginationCriteria> pagination = ArgumentCaptor.forClass(CursorPaginationCriteria.class);
        ArgumentCaptor<String> search = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SortInput> sort = ArgumentCaptor.forClass(SortInput.class);
        verify(ticketService).getTickets(same(principal), filter.capture(), pagination.capture(), search.capture(), sort.capture());
        assertEquals(new TicketFilterInput(), filter.getValue());
        assertEquals(20, pagination.getValue().getLimit());
        assertNull(pagination.getValue().getCursor());
        assertFalse(pagination.getValue().isBackward());
        assertNull(search.getValue());
        assertNull(sort.getValue());
    }

    @Test
    void listPassesQueryParamsIntoFilterPaginationSearchAndSort() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        stubEmptyPage(principal);

        mockMvc.perform(get(BASE)
                        .param("statusIds", "st-1", "st-2")
                        .param("customerIds", "org-1", "org-2")
                        .param("assigneeIds", "user-2")
                        .param("tagIds", "tag-1,tag-2")
                        .param("search", "printer")
                        .param("limit", "50")
                        .param("cursor", TICKET_ID)
                        .param("sortField", "ticketNumber")
                        .param("sortDirection", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tickets.length()").value(0))
                .andExpect(jsonPath("$.filteredCount").value(0));

        ArgumentCaptor<TicketFilterInput> filter = ArgumentCaptor.forClass(TicketFilterInput.class);
        ArgumentCaptor<CursorPaginationCriteria> pagination = ArgumentCaptor.forClass(CursorPaginationCriteria.class);
        ArgumentCaptor<SortInput> sort = ArgumentCaptor.forClass(SortInput.class);
        verify(ticketService).getTickets(same(principal), filter.capture(), pagination.capture(), eq("printer"), sort.capture());
        assertEquals(List.of("st-1", "st-2"), filter.getValue().getStatusIds());
        assertEquals(List.of("org-1", "org-2"), filter.getValue().getOrganizationIds());
        assertEquals(List.of("user-2"), filter.getValue().getAssigneeIds());
        assertEquals(List.of("tag-1", "tag-2"), filter.getValue().getTagIds());
        assertEquals(50, pagination.getValue().getLimit());
        assertEquals(TICKET_ID, pagination.getValue().getCursor());
        assertEquals(new SortInput("ticketNumber", SortDirection.ASC), sort.getValue());
    }

    @Test
    void listSortsByOrganizationNameWhenCustomerNameIsRequestedAndDefaultsToDescending() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        stubEmptyPage(principal);

        mockMvc.perform(get(BASE).param("sortField", "customerName"))
                .andExpect(status().isOk());

        ArgumentCaptor<SortInput> sort = ArgumentCaptor.forClass(SortInput.class);
        verify(ticketService).getTickets(same(principal), any(), any(), any(), sort.capture());
        assertEquals(new SortInput("organizationName", SortDirection.DESC), sort.getValue());
    }

    @Test
    void listTreatsBlankCursorAsFirstPage() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        stubEmptyPage(principal);

        mockMvc.perform(get(BASE).param("cursor", " "))
                .andExpect(status().isOk());

        ArgumentCaptor<CursorPaginationCriteria> pagination = ArgumentCaptor.forClass(CursorPaginationCriteria.class);
        verify(ticketService).getTickets(same(principal), any(), pagination.capture(), any(), any());
        assertNull(pagination.getValue().getCursor());
    }

    @Test
    void listAcceptsTheLimitBoundaries() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        stubEmptyPage(principal);

        mockMvc.perform(get(BASE).param("limit", "1")).andExpect(status().isOk());
        mockMvc.perform(get(BASE).param("limit", "100")).andExpect(status().isOk());

        ArgumentCaptor<CursorPaginationCriteria> pagination = ArgumentCaptor.forClass(CursorPaginationCriteria.class);
        verify(ticketService, times(2)).getTickets(same(principal), any(), pagination.capture(), any(), any());
        assertEquals(List.of(1, 100), pagination.getAllValues().stream().map(CursorPaginationCriteria::getLimit).toList());
    }

    @Test
    void listWithLimitAboveMaxIs400AndNeverReachesTheDomain() throws Exception {
        mockMvc.perform(get(BASE).param("limit", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        verifyNoInteractions(ticketService, ticketReadService);
    }

    @Test
    void listWithLimitBelowMinIs400AndNeverReachesTheDomain() throws Exception {
        mockMvc.perform(get(BASE).param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        verifyNoInteractions(ticketService, ticketReadService);
    }

    @Test
    void listWithNonNumericLimitIs400TypeMismatch() throws Exception {
        mockMvc.perform(get(BASE).param("limit", "many"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TYPE_MISMATCH"));

        verifyNoInteractions(ticketService, ticketReadService);
    }

    @Test
    void listWithMalformedCursorIs400AndNeverReachesTheDomain() throws Exception {
        resolvedPrincipal();

        mockMvc.perform(get(BASE).param("cursor", "not-a-ticket-id"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("Invalid cursor: not-a-ticket-id"));

        verifyNoInteractions(ticketService, ticketReadService);
    }

    @Test
    void filtersReturnOptionsAndPassQueryParamsIntoTheFilter() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        TicketFilters filters = TicketFilters.builder()
                .statuses(List.of(new TicketFilterOption("st-1", "Open")))
                .organizationIds(List.of(new TicketFilterOption("org-1", "Acme")))
                .assigneeIds(List.of(new TicketFilterOption("user-2", "Tim Tech")))
                .tagIds(List.of(new TicketFilterOption("tag-1", "vip")))
                .build();
        when(ticketFilterService.getFilters(same(principal), any())).thenReturn(CompletableFuture.completedFuture(filters));

        mockMvc.perform(get(BASE + "/filters")
                        .param("statusIds", "st-1")
                        .param("customerIds", "org-1")
                        .param("assigneeIds", "user-2")
                        .param("tagIds", "tag-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statuses[0].value").value("st-1"))
                .andExpect(jsonPath("$.statuses[0].label").value("Open"))
                .andExpect(jsonPath("$.customerIds[0].value").value("org-1"))
                .andExpect(jsonPath("$.customerIds[0].label").value("Acme"))
                .andExpect(jsonPath("$.assigneeIds[0].value").value("user-2"))
                .andExpect(jsonPath("$.tagIds[0].label").value("vip"));

        ArgumentCaptor<TicketFilterInput> filter = ArgumentCaptor.forClass(TicketFilterInput.class);
        verify(ticketFilterService).getFilters(same(principal), filter.capture());
        assertEquals(TicketFilterInput.builder()
                .statusIds(List.of("st-1"))
                .organizationIds(List.of("org-1"))
                .assigneeIds(List.of("user-2"))
                .tagIds(List.of("tag-1"))
                .build(), filter.getValue());
    }

    @Test
    void statusesAreListedInServiceOrderForAResolvedCaller() throws Exception {
        resolvedPrincipal();
        when(ticketStatusService.list()).thenReturn(List.of(
                TicketStatusDefinition.builder().id("st-ai").kind(TicketStatusKind.AI_ASSISTANCE).name("AI").position("a0").build(),
                TicketStatusDefinition.builder().id("st-1").kind(TicketStatusKind.CUSTOM).name("Open").color("#00ff00").build()));

        mockMvc.perform(get(BASE + "/statuses"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value("st-ai"))
                .andExpect(jsonPath("$[0].kind").value("AI_ASSISTANCE"))
                .andExpect(jsonPath("$[0].isSystem").value(true))
                .andExpect(jsonPath("$[0].systemKey").value("AI_ASSISTANCE"))
                .andExpect(jsonPath("$[0].position").value("a0"))
                .andExpect(jsonPath("$[1].id").value("st-1"))
                .andExpect(jsonPath("$[1].name").value("Open"))
                .andExpect(jsonPath("$[1].color").value("#00ff00"))
                .andExpect(jsonPath("$[1].isSystem").value(false))
                .andExpect(jsonPath("$[1].systemKey").doesNotExist());

        verify(principalResolver).resolve(USER_ID);
    }

    @Test
    void tagsAreListedForThePrincipal() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketTagService.getTags(same(principal))).thenReturn(List.of(
                Tag.builder().id("tag-1").key("vip").description("Very important").color("#ff0000")
                        .createdAt(CREATED_AT).createdBy("user-9").build()));

        mockMvc.perform(get(BASE + "/tags"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("tag-1"))
                .andExpect(jsonPath("$[0].key").value("vip"))
                .andExpect(jsonPath("$[0].description").value("Very important"))
                .andExpect(jsonPath("$[0].color").value("#ff0000"))
                .andExpect(jsonPath("$[0].createdAt").value("2026-01-10T08:00:00.123Z"))
                .andExpect(jsonPath("$[0].createdBy").value("user-9"));
    }

    @Test
    void statisticsAreReturnedForThePrincipal() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketStatisticsService.getStatistics(same(principal))).thenReturn(TicketStatistics.builder()
                .totalCount(12)
                .statusDefinitionCounts(List.of(new TicketStatusDefinitionCount(
                        TicketStatusDefinition.builder().id("st-1").kind(TicketStatusKind.CUSTOM).name("Open").build(), 5)))
                .averageResolutionTimeFormatted("2h 15m")
                .averageRating(4.5)
                .build());

        mockMvc.perform(get(BASE + "/statistics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(12))
                .andExpect(jsonPath("$.statusDefinitionCounts[0].status.id").value("st-1"))
                .andExpect(jsonPath("$.statusDefinitionCounts[0].status.name").value("Open"))
                .andExpect(jsonPath("$.statusDefinitionCounts[0].count").value(5))
                .andExpect(jsonPath("$.averageResolutionTimeFormatted").value("2h 15m"))
                .andExpect(jsonPath("$.averageRating").value(4.5));
    }

    @Test
    void ticketIsReadAndAssembledByTheReadService() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket ticket = ticket();
        when(ticketReadService.requireTicket(same(principal), eq(TICKET_ID))).thenReturn(ticket);
        when(ticketReadService.toResponse(same(principal), same(ticket))).thenReturn(ticketResponse());

        mockMvc.perform(get(BASE + "/" + TICKET_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID))
                .andExpect(jsonPath("$.ticketNumber").value(42))
                .andExpect(jsonPath("$.title").value("Printer is on fire"))
                .andExpect(jsonPath("$.statusKind").value("TECH_REQUIRED"))
                .andExpect(jsonPath("$.customerId").value("org-1"))
                .andExpect(jsonPath("$.customerName").value("Acme"))
                .andExpect(jsonPath("$.aiDisabled").value(true))
                .andExpect(jsonPath("$.createdAt").value("2026-01-10T08:00:00.123Z"));
    }

    @Test
    void unknownTicketIs404WithTicketErrorCode() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketReadService.requireTicket(same(principal), eq("missing"))).thenThrow(new TicketNotFoundException("missing"));

        mockMvc.perform(get(BASE + "/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Ticket not found: missing"));

        verify(ticketReadService, never()).toResponse(any(), any());
    }

    @Test
    void createIs201AndMapsTheRequestOntoTheDomainInput() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket created = ticket();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenReturn(new TicketCreation(created, true));
        when(ticketReadService.toResponse(same(principal), same(created))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(post(BASE), body(
                        "title", "Printer is on fire",
                        "description", "Smoke everywhere",
                        "statusId", "st-1",
                        "deviceId", "machine-1",
                        "customerId", "org-1",
                        "assigneeId", "user-2",
                        "tagIds", List.of("tag-1", "tag-2"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(TICKET_ID))
                .andExpect(jsonPath("$.title").value("Printer is on fire"))
                .andExpect(jsonPath("$.customerId").value("org-1"));

        ArgumentCaptor<CreateTicketInput> input = ArgumentCaptor.forClass(CreateTicketInput.class);
        verify(ticketDedupService).createOrRepeat(same(principal), input.capture());
        assertEquals(CreateTicketInput.builder()
                .title("Printer is on fire")
                .description("Smoke everywhere")
                .statusId("st-1")
                .deviceId("machine-1")
                .organizationId("org-1")
                .assigneeId("user-2")
                .tagIds(List.of("tag-1", "tag-2"))
                .creationSource(TicketCreationSource.API)
                .build(), input.getValue());
    }

    @Test
    void createWithOnlyATitleLeavesTheOptionalInputFieldsNull() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket created = ticket();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenReturn(new TicketCreation(created, true));
        when(ticketReadService.toResponse(same(principal), same(created))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(post(BASE), body("title", "T".repeat(255))))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateTicketInput> input = ArgumentCaptor.forClass(CreateTicketInput.class);
        verify(ticketDedupService).createOrRepeat(same(principal), input.capture());
        assertEquals(CreateTicketInput.builder().title("T".repeat(255)).creationSource(TicketCreationSource.API).build(),
                input.getValue());
    }

    @Test
    void createWithBlankTitleIs400WithFieldError() throws Exception {
        mockMvc.perform(jsonRequest(post(BASE), body("title", "   ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("title"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("Title is required"));

        verifyNoInteractions(ticketService, ticketReadService, principalResolver);
    }

    @Test
    void createWithoutTitleIs400() throws Exception {
        mockMvc.perform(jsonRequest(post(BASE), body("description", "no title")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("title"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void createWithOversizeTitleIs400() throws Exception {
        mockMvc.perform(jsonRequest(post(BASE), body("title", "T".repeat(256))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("title"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void createWithOversizeDescriptionIs400() throws Exception {
        mockMvc.perform(jsonRequest(post(BASE), body("title", "ok", "description", "d".repeat(5001))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("description"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void createWithTooManyTagsIs400() throws Exception {
        mockMvc.perform(jsonRequest(post(BASE), body("title", "ok", "tagIds", Collections.nCopies(21, "tag"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("tagIds"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void createWithMalformedJsonIs400() throws Exception {
        mockMvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{\"title\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void createWithoutBodyIs400() throws Exception {
        mockMvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void create_withARequester_idReachesTheDomain() throws Exception {
        // setup
        AuthPrincipal principal = resolvedPrincipal();
        ArgumentCaptor<CreateTicketInput> input = ArgumentCaptor.forClass(CreateTicketInput.class);
        Ticket created = ticket();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenReturn(new TicketCreation(created, true));
        when(ticketReadService.toResponse(same(principal), same(created))).thenReturn(ticketResponse());

        // execution
        mockMvc.perform(jsonRequest(post(BASE), body("title", "ok", "requesterId", "profile-1")))
                .andExpect(status().isCreated());

        // verifications
        verify(ticketDedupService).createOrRepeat(same(principal), input.capture());
        assertEquals("profile-1", input.getValue().getRequesterId());
    }

    @Test
    void update_withARequester_idReachesTheDomain() throws Exception {
        // setup
        AuthPrincipal principal = resolvedPrincipal();
        ArgumentCaptor<UpdateTicketInput> input = ArgumentCaptor.forClass(UpdateTicketInput.class);

        // execution
        mockMvc.perform(jsonRequest(patch(BASE + "/" + TICKET_ID), body("requesterId", "profile-1")))
                .andExpect(status().isOk());

        // verifications
        verify(ticketService).updateTicket(same(principal), eq(TICKET_ID), input.capture());
        assertEquals("profile-1", input.getValue().getRequesterId());
    }

    @ParameterizedTest
    @MethodSource("requesterRefusals")
    void create_requesterRefused_codeAndStatusOfTheRefusal(TicketRequesterRefusedException refusal, int status,
                                                           String code) throws Exception {
        // setup
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenThrow(refusal);

        // execution
        ResultActions result = mockMvc.perform(
                jsonRequest(post(BASE), body("title", "ok", "requesterId", "profile-1")));

        // verifications
        result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    @Test
    void unlinkRequester_ticketReturnedWithoutIt() throws Exception {
        // setup
        AuthPrincipal principal = resolvedPrincipal();
        Ticket unlinked = ticket();
        when(ticketService.unlinkRequesterFromTicket(same(principal), eq(TICKET_ID))).thenReturn(unlinked);
        when(ticketReadService.toResponse(same(principal), same(unlinked))).thenReturn(ticketResponse());

        // execution
        ResultActions result = mockMvc.perform(delete(BASE + "/" + TICKET_ID + "/requester"));

        // verifications
        result.andExpect(status().isOk()).andExpect(jsonPath("$.id").value(TICKET_ID));
    }

    private static Stream<Arguments> requesterRefusals() {
        return Stream.of(
                Arguments.of(TicketRequesterRefusedException.disabled(), 409, "TICKET_REQUESTER_DISABLED"),
                Arguments.of(TicketRequesterRefusedException.notFound("profile-1"), 404, "TICKET_REQUESTER_NOT_FOUND"),
                Arguments.of(TicketRequesterRefusedException.notEligible(), 409, "TICKET_REQUESTER_NOT_ELIGIBLE"),
                Arguments.of(TicketRequesterRefusedException.otherCustomer(), 409, "TICKET_REQUESTER_OTHER_CUSTOMER"));
    }

    @Test
    void createRejectedByTheDomainAsConflictIs409() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketDedupService.createOrRepeat(same(principal), any()))
                .thenThrow(new ConflictException(ErrorCode.CONFLICT, "Device doesn't belong to selected organization"));

        mockMvc.perform(jsonRequest(post(BASE), body("title", "ok", "deviceId", "machine-1", "customerId", "org-2")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value("Device doesn't belong to selected organization"));

        verifyNoInteractions(ticketReadService);
    }

    @Test
    void updateMapsTheRequestOntoTheDomainInputWithThePathId() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket updated = ticket();
        when(ticketService.updateTicket(same(principal), eq(TICKET_ID), any())).thenReturn(updated);
        when(ticketReadService.toResponse(same(principal), same(updated))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(patch(BASE + "/" + TICKET_ID), body(
                        "title", "New title",
                        "description", "New description",
                        "deviceId", "machine-2",
                        "customerId", "org-2",
                        "assigneeId", "user-3",
                        "tagIds", List.of("tag-9"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID));

        ArgumentCaptor<UpdateTicketInput> input = ArgumentCaptor.forClass(UpdateTicketInput.class);
        verify(ticketService).updateTicket(same(principal), eq(TICKET_ID), input.capture());
        assertEquals(UpdateTicketInput.builder()
                .id(TICKET_ID)
                .title("New title")
                .description("New description")
                .deviceId("machine-2")
                .organizationId("org-2")
                .assigneeId("user-3")
                .tagIds(List.of("tag-9"))
                .build(), input.getValue());
    }

    @Test
    void partialUpdateLeavesTheOmittedInputFieldsNull() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket updated = ticket();
        when(ticketService.updateTicket(same(principal), eq(TICKET_ID), any())).thenReturn(updated);
        when(ticketReadService.toResponse(same(principal), same(updated))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(patch(BASE + "/" + TICKET_ID), body("title", "Only the title")))
                .andExpect(status().isOk());

        ArgumentCaptor<UpdateTicketInput> input = ArgumentCaptor.forClass(UpdateTicketInput.class);
        verify(ticketService).updateTicket(same(principal), eq(TICKET_ID), input.capture());
        assertEquals(UpdateTicketInput.builder().id(TICKET_ID).title("Only the title").build(), input.getValue());
    }

    @Test
    void updateWithOversizeTitleIs400() throws Exception {
        mockMvc.perform(jsonRequest(patch(BASE + "/" + TICKET_ID), body("title", "T".repeat(256))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("title"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void updateWithOversizeDescriptionOrTooManyTagsIs400() throws Exception {
        mockMvc.perform(jsonRequest(patch(BASE + "/" + TICKET_ID), body("description", "d".repeat(5001))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("description"));
        mockMvc.perform(jsonRequest(patch(BASE + "/" + TICKET_ID), body("tagIds", Collections.nCopies(21, "tag"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("tagIds"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void updateOfUnknownTicketIs404() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketService.updateTicket(same(principal), eq("missing"), any()))
                .thenThrow(new TicketNotFoundException("missing"));

        mockMvc.perform(jsonRequest(patch(BASE + "/missing"), body("title", "x")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));

        verifyNoInteractions(ticketReadService);
    }

    @Test
    void transitionMapsThePathIdTargetStatusAndReason() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket transitioned = ticket();
        when(ticketLifecycleService.transition(same(principal), any())).thenReturn(transitioned);
        when(ticketReadService.toResponse(same(principal), same(transitioned))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(post(BASE + "/" + TICKET_ID + "/transition"),
                        body("toStatusId", "st-resolved", "reason", "Fixed on site")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID));

        ArgumentCaptor<TransitionTicketInput> input = ArgumentCaptor.forClass(TransitionTicketInput.class);
        verify(ticketLifecycleService).transition(same(principal), input.capture());
        assertEquals(TransitionTicketInput.builder()
                .ticketId(TICKET_ID)
                .toStatusId("st-resolved")
                .reason("Fixed on site")
                .build(), input.getValue());
    }

    @Test
    void transitionWithoutTargetStatusIs400() throws Exception {
        mockMvc.perform(jsonRequest(post(BASE + "/" + TICKET_ID + "/transition"), body("toStatusId", " ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("toStatusId"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("toStatusId is required"));

        verifyNoInteractions(ticketLifecycleService);
    }

    @Test
    void transitionWithOversizeReasonIs400() throws Exception {
        mockMvc.perform(jsonRequest(post(BASE + "/" + TICKET_ID + "/transition"),
                        body("toStatusId", "st-resolved", "reason", "r".repeat(501))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"));

        verifyNoInteractions(ticketLifecycleService);
    }

    @Test
    void transitionNotAllowedFromTheCurrentStatusIs409() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketLifecycleService.transition(same(principal), any())).thenThrow(new InvalidTicketTransitionException(
                TicketStatusKind.ARCHIVED, TicketStatusKind.TECH_REQUIRED, List.of("st-resolved")));

        mockMvc.perform(jsonRequest(post(BASE + "/" + TICKET_ID + "/transition"), body("toStatusId", "st-tech")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TICKET_INVALID_TRANSITION"));

        verifyNoInteractions(ticketReadService);
    }

    @Test
    void transitionToUnknownStatusIs404WithStatusErrorCode() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketLifecycleService.transition(same(principal), any()))
                .thenThrow(new TicketStatusNotFoundException("st-missing"));

        mockMvc.perform(jsonRequest(post(BASE + "/" + TICKET_ID + "/transition"), body("toStatusId", "st-missing")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_STATUS_NOT_FOUND"));
    }

    @Test
    void transitionOfUnknownTicketIs404() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketLifecycleService.transition(same(principal), any())).thenThrow(new TicketNotFoundException("missing"));

        mockMvc.perform(jsonRequest(post(BASE + "/missing/transition"), body("toStatusId", "st-1")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));
    }

    @Test
    void assignPassesTheAssigneeToTheDomain() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket assigned = ticket();
        when(ticketService.assignTicket(same(principal), eq(TICKET_ID), eq("user-2"))).thenReturn(assigned);
        when(ticketReadService.toResponse(same(principal), same(assigned))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(put(BASE + "/" + TICKET_ID + "/assignee"), body("assigneeId", "user-2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID))
                .andExpect(jsonPath("$.assignedTo").value("user-2"));
    }

    @Test
    void assignWithoutAssigneeIs400() throws Exception {
        mockMvc.perform(jsonRequest(put(BASE + "/" + TICKET_ID + "/assignee"), body("assigneeId", "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("assigneeId"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("assigneeId is required"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void unassignReturnsTheUpdatedTicket() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket unassigned = ticket();
        when(ticketService.unassignTicket(same(principal), eq(TICKET_ID))).thenReturn(unassigned);
        when(ticketReadService.toResponse(same(principal), same(unassigned))).thenReturn(ticketResponse());

        mockMvc.perform(delete(BASE + "/" + TICKET_ID + "/assignee"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID));
    }

    @Test
    void unlinkDeviceReturnsTheUpdatedTicket() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket unlinked = ticket();
        when(ticketService.unlinkDeviceFromTicket(same(principal), eq(TICKET_ID))).thenReturn(unlinked);
        when(ticketReadService.toResponse(same(principal), same(unlinked))).thenReturn(ticketResponse());

        mockMvc.perform(delete(BASE + "/" + TICKET_ID + "/device"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID));
    }

    @Test
    void unlinkCustomerUnlinksTheOrganizationInTheDomain() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket unlinked = ticket();
        when(ticketService.unlinkOrganizationFromTicket(same(principal), eq(TICKET_ID))).thenReturn(unlinked);
        when(ticketReadService.toResponse(same(principal), same(unlinked))).thenReturn(ticketResponse());

        mockMvc.perform(delete(BASE + "/" + TICKET_ID + "/customer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID));
    }

    @Test
    void addTagAssignsItAndThenReturnsTheReloadedTicket() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket ticket = ticket();
        when(ticketReadService.requireTicket(same(principal), eq(TICKET_ID))).thenReturn(ticket);
        when(ticketReadService.toResponse(same(principal), same(ticket))).thenReturn(ticketResponse());

        mockMvc.perform(post(BASE + "/" + TICKET_ID + "/tags/tag-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID));

        InOrder order = inOrder(ticketTagService, ticketReadService);
        order.verify(ticketTagService).addTagToTicket(same(principal), eq(TICKET_ID), eq("tag-1"));
        order.verify(ticketReadService).toResponse(same(principal), same(ticket));
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "DELETE"})
    void tagChangeOnUnknownTicketIs404AndNothingIsChanged(String method) throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketReadService.requireTicket(same(principal), eq("missing"))).thenThrow(new TicketNotFoundException("missing"));

        mockMvc.perform(request(HttpMethod.valueOf(method), BASE + "/missing/tags/tag-1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));

        verifyNoInteractions(ticketTagService);
    }

    @Test
    void removeTagUnassignsItAndThenReturnsTheReloadedTicket() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket ticket = ticket();
        when(ticketReadService.requireTicket(same(principal), eq(TICKET_ID))).thenReturn(ticket);
        when(ticketReadService.toResponse(same(principal), same(ticket))).thenReturn(ticketResponse());

        mockMvc.perform(delete(BASE + "/" + TICKET_ID + "/tags/tag-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID));

        InOrder order = inOrder(ticketTagService, ticketReadService);
        order.verify(ticketTagService).removeTagFromTicket(same(principal), eq(TICKET_ID), eq("tag-1"));
        order.verify(ticketReadService).toResponse(same(principal), same(ticket));
    }

    @Test
    void addNoteIs201WithTheCreatedNote() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketNoteService.addNote(same(principal), eq(TICKET_ID), eq("Called the customer")))
                .thenReturn(note("Called the customer"));

        mockMvc.perform(jsonRequest(post(BASE + "/" + TICKET_ID + "/notes"), body("content", "Called the customer")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("n-1"))
                .andExpect(jsonPath("$.ticketId").value(TICKET_ID))
                .andExpect(jsonPath("$.content").value("Called the customer"))
                .andExpect(jsonPath("$.authorId").value(USER_ID))
                .andExpect(jsonPath("$.createdAt").value("2026-01-10T08:00:00.123Z"));
    }

    @Test
    void addNoteWithBlankContentIs400() throws Exception {
        mockMvc.perform(jsonRequest(post(BASE + "/" + TICKET_ID + "/notes"), body("content", " ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("content"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("Content is required"));

        verifyNoInteractions(ticketNoteService);
    }

    @Test
    void addNoteWithOversizeContentIs400() throws Exception {
        mockMvc.perform(jsonRequest(post(BASE + "/" + TICKET_ID + "/notes"), body("content", "c".repeat(5001))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("content"));

        verifyNoInteractions(ticketNoteService);
    }

    @Test
    void updateNotePassesTheNoteIdAndContentToTheDomain() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketNoteService.updateNote(same(principal), eq("n-1"), eq("Edited"))).thenReturn(note("Edited"));

        mockMvc.perform(jsonRequest(put(BASE + "/" + TICKET_ID + "/notes/n-1"), body("content", "Edited")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("n-1"))
                .andExpect(jsonPath("$.content").value("Edited"));
    }

    @Test
    void addNoteToUnknownTicketIs404AndNothingIsCreated() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketReadService.requireTicket(same(principal), eq("missing"))).thenThrow(new TicketNotFoundException("missing"));

        mockMvc.perform(jsonRequest(post(BASE + "/missing/notes"), body("content", "Hello")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));

        verifyNoInteractions(ticketNoteService);
    }

    @Test
    void noteIsLookedUpUnderTheTicketFromThePathBeforeItIsChanged() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketNoteService.updateNote(same(principal), eq("n-1"), eq("Edited"))).thenReturn(note("Edited"));

        mockMvc.perform(jsonRequest(put(BASE + "/" + TICKET_ID + "/notes/n-1"), body("content", "Edited")))
                .andExpect(status().isOk());
        mockMvc.perform(delete(BASE + "/" + TICKET_ID + "/notes/n-1"))
                .andExpect(status().isNoContent());

        verify(ticketReadService, times(2)).requireNote(TICKET_ID, "n-1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUT", "DELETE"})
    void noteOfAnotherTicketIs404AndNothingIsChanged(String method) throws Exception {
        resolvedPrincipal();
        when(ticketReadService.requireNote(TICKET_ID, "n-1")).thenThrow(new TicketNoteNotFoundException("n-1"));

        mockMvc.perform(jsonRequest(request(HttpMethod.valueOf(method), BASE + "/" + TICKET_ID + "/notes/n-1"),
                        body("content", "Edited")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOTE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Ticket note not found: n-1"));

        verifyNoInteractions(ticketNoteService);
    }

    @ParameterizedTest
    @MethodSource("tagChanges")
    void tagChangeOnUnknownTicketIsAuditedOnceAsRefused(String method, AuditAction action) throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketReadService.requireTicket(same(principal), eq("missing"))).thenThrow(new TicketNotFoundException("missing"));

        mockMvc.perform(request(HttpMethod.valueOf(method), BASE + "/missing/tags/tag-1"))
                .andExpect(status().isNotFound());

        assertRefused(action, "missing", Map.of("tagIds", List.of("tag-1")),
                new TicketNotFoundException("missing").getMessage());
    }

    private static Stream<Arguments> tagChanges() {
        return Stream.of(Arguments.of("POST", AuditAction.TICKET_TAG_ADD),
                Arguments.of("DELETE", AuditAction.TICKET_TAG_REMOVE));
    }

    @Test
    void addNoteToUnknownTicketIsAuditedOnceAsRefused() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketReadService.requireTicket(same(principal), eq("missing"))).thenThrow(new TicketNotFoundException("missing"));

        mockMvc.perform(jsonRequest(post(BASE + "/missing/notes"), body("content", "Hello")))
                .andExpect(status().isNotFound());

        assertRefused(AuditAction.TICKET_NOTE_ADD, "missing", null, new TicketNotFoundException("missing").getMessage());
    }

    @ParameterizedTest
    @MethodSource("noteChanges")
    void changeOfAnUnknownNoteIsAuditedOnceAsRefused(String method, AuditAction action) throws Exception {
        resolvedPrincipal();
        when(ticketReadService.requireNote(TICKET_ID, "n-1")).thenThrow(new TicketNoteNotFoundException("n-1"));

        mockMvc.perform(jsonRequest(request(HttpMethod.valueOf(method), BASE + "/" + TICKET_ID + "/notes/n-1"),
                        body("content", "Edited")))
                .andExpect(status().isNotFound());

        assertRefused(action, TICKET_ID, Map.of("noteIds", List.of("n-1")), "Ticket note not found: n-1");
    }

    // A person limited to some customers does not see the note's ticket: the note service answers "not found" too.
    @ParameterizedTest
    @MethodSource("noteChanges")
    void changeOfANoteHiddenFromTheCallerIsAuditedOnceAsRefused(String method, AuditAction action) throws Exception {
        resolvedPrincipal();
        TicketNote hidden = note("Hidden");
        when(ticketReadService.requireNote(TICKET_ID, "n-1")).thenReturn(hidden);
        doThrow(new NotFoundException(ErrorCode.TICKET_NOTE_NOT_FOUND, "Note not found: n-1"))
                .when(ticketNoteService).requireVisible(hidden);

        mockMvc.perform(jsonRequest(request(HttpMethod.valueOf(method), BASE + "/" + TICKET_ID + "/notes/n-1"),
                        body("content", "Edited")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOTE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Note not found: n-1"));

        assertRefused(action, TICKET_ID, Map.of("noteIds", List.of("n-1")), "Note not found: n-1");
    }

    private static Stream<Arguments> noteChanges() {
        return Stream.of(Arguments.of("PUT", AuditAction.TICKET_NOTE_UPDATE),
                Arguments.of("DELETE", AuditAction.TICKET_NOTE_DELETE));
    }

    @Test
    void readOfAnUnknownTicketIsNotAudited() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketReadService.requireTicket(same(principal), eq("missing"))).thenThrow(new TicketNotFoundException("missing"));

        mockMvc.perform(get(BASE + "/missing")).andExpect(status().isNotFound());

        assertThat(audit.events()).isEmpty();
    }

    private void assertRefused(AuditAction action, String targetId, Map<String, Object> details, String reason) {
        assertThat(audit.events()).singleElement()
                .extracting(AuditEvent::getAction, AuditEvent::getOutcome, AuditEvent::getReason,
                        AuditEvent::getTargetType, AuditEvent::getTargetId, AuditEvent::getDetails)
                .containsExactly(action.getName(), AuditOutcome.REFUSED, reason, AuditTargetType.TICKET, targetId,
                        details);
    }

    @Test
    void updateNoteWithBlankContentIs400() throws Exception {
        mockMvc.perform(jsonRequest(put(BASE + "/" + TICKET_ID + "/notes/n-1"), body("content", "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        verifyNoInteractions(ticketNoteService);
    }

    @Test
    void updateNoteByNonAuthorIs403() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketNoteService.updateNote(same(principal), eq("n-1"), eq("Edited")))
                .thenThrow(new ForbiddenException(ErrorCode.OPERATION_NOT_ALLOWED, "Only the author can update this note"));

        mockMvc.perform(jsonRequest(put(BASE + "/" + TICKET_ID + "/notes/n-1"), body("content", "Edited")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OPERATION_NOT_ALLOWED"))
                .andExpect(jsonPath("$.message").value("Only the author can update this note"));
    }

    @Test
    void deleteNoteIs204WithoutBody() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();

        mockMvc.perform(delete(BASE + "/" + TICKET_ID + "/notes/n-1"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(ticketNoteService).deleteNote(same(principal), eq("n-1"));
    }

    @Test
    void unresolvableApiKeyOwnerIs401OnReadsAndNeverReachesTheDomain() throws Exception {
        when(principalResolver.resolve(USER_ID)).thenThrow(new UnauthorizedException("API key owner not found"));

        mockMvc.perform(get(BASE))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("API key owner not found"));
        mockMvc.perform(get(BASE + "/statuses"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(ticketService, ticketStatusService, ticketReadService);
    }

    @Test
    void inactiveApiKeyOwnerIs403OnWritesAndNeverReachesTheDomain() throws Exception {
        when(principalResolver.resolve(USER_ID)).thenThrow(new ForbiddenException("API key owner is not active"));

        mockMvc.perform(jsonRequest(post(BASE), body("title", "Printer is on fire")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("API key owner is not active"));
        mockMvc.perform(delete(BASE + "/" + TICKET_ID + "/notes/n-1"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(ticketService, ticketNoteService, ticketReadService);
    }

    private AuthPrincipal resolvedPrincipal() {
        AuthPrincipal principal = AuthPrincipal.builder().id(USER_ID).email("owner@example.com").build();
        when(principalResolver.resolve(USER_ID)).thenReturn(principal);
        return principal;
    }

    private void stubEmptyPage(AuthPrincipal principal) {
        List<Ticket> items = List.of();
        when(ticketService.getTickets(same(principal), any(), any(), any(), any()))
                .thenReturn(CountedGenericQueryResult.<Ticket>builder()
                        .items(items)
                        .pageInfo(PageInfo.builder().build())
                        .filteredCount(0)
                        .build());
        when(ticketReadService.toResponses(same(principal), same(items))).thenReturn(List.of());
    }

    private static Ticket ticket() {
        return Ticket.builder().id(TICKET_ID).ticketNumber(42).title("Printer is on fire").build();
    }

    private static TicketResponse ticketResponse() {
        return TicketResponse.builder()
                .id(TICKET_ID)
                .ticketNumber(42)
                .title("Printer is on fire")
                .statusKind(TicketStatusKind.TECH_REQUIRED)
                .customerId("org-1")
                .customerName("Acme")
                .assignedTo("user-2")
                .aiDisabled(true)
                .createdAt(CREATED_AT)
                .build();
    }

    private static TicketNote note(String content) {
        return TicketNote.builder()
                .id("n-1")
                .ticketId(TICKET_ID)
                .content(content)
                .authorId(USER_ID)
                .createdAt(CREATED_AT)
                .updatedAt(CREATED_AT)
                .build();
    }

    private static Map<String, Object> body(Object... keysAndValues) {
        Map<String, Object> body = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            body.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return body;
    }

    private static MockHttpServletRequestBuilder jsonRequest(MockHttpServletRequestBuilder request, Map<String, Object> body)
            throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON)
                .content(ExternalApiMockMvc.objectMapper().writeValueAsString(body));
    }

    @Test
    void post_withExternalRef_passesToService() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket created = ticket();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenReturn(new TicketCreation(created, true));
        when(ticketReadService.toResponse(same(principal), same(created))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(post(BASE), body("title", "Printer",
                        "externalRef", Map.of("system", "halo", "id", "48213", "url", "https://psa.example/t/48213"))))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateTicketInput> input = ArgumentCaptor.forClass(CreateTicketInput.class);
        verify(ticketDedupService).createOrRepeat(same(principal), input.capture());
        assertEquals(new TicketExternalRef("halo", "48213", "https://psa.example/t/48213"), input.getValue().getExternalRef());
    }

    @ParameterizedTest
    @MethodSource("invalidExternalRefs")
    void post_invalidRef_400(Map<String, Object> externalRef, String field) throws Exception {
        mockMvc.perform(jsonRequest(post(BASE), body("title", "Printer", "externalRef", externalRef)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("externalRef." + field));

        verifyNoInteractions(ticketService);
    }

    @ParameterizedTest
    @MethodSource("invalidExternalRefs")
    void put_invalidRef_400(Map<String, Object> externalRef, String field) throws Exception {
        mockMvc.perform(jsonRequest(put(BASE + "/" + TICKET_ID + "/external-ref"), externalRef))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value(field));

        verifyNoInteractions(ticketService);
    }

    static Stream<Arguments> invalidExternalRefs() {
        return Stream.of(
                Arguments.of(Map.of("system", "", "id", "1"), "system"),
                Arguments.of(Map.of("id", "1"), "system"),
                Arguments.of(Map.of("system", "s".repeat(51), "id", "1"), "system"),
                Arguments.of(Map.of("system", "halo", "id", ""), "id"),
                Arguments.of(Map.of("system", "halo", "id", "9".repeat(101)), "id"),
                Arguments.of(Map.of("system", "halo", "id", "1", "url", "javascript:alert(1)"), "url"),
                Arguments.of(Map.of("system", "halo", "id", "1", "url", "ftp://psa.example/1"), "url"));
    }

    @Test
    void post_refAtTheLengthLimits_accepted() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket created = ticket();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenReturn(new TicketCreation(created, true));
        when(ticketReadService.toResponse(same(principal), same(created))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(post(BASE), body("title", "Printer",
                        "externalRef", Map.of("system", "s".repeat(50), "id", "9".repeat(100), "url", "http://psa.example/1"))))
                .andExpect(status().isCreated());
    }

    @Test
    void post_conflict_409_withTicketId() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketDedupService.createOrRepeat(same(principal), any()))
                .thenThrow(new TicketExternalRefConflictException("t-other"));

        mockMvc.perform(jsonRequest(post(BASE), body("title", "Printer",
                        "externalRef", Map.of("system", "halo", "id", "48213"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value(containsString("t-other")));

        verifyNoInteractions(ticketReadService);
    }

    @Test
    void put_externalRef_200() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket updated = ticket();
        TicketExternalRef ref = new TicketExternalRef("halo", "48213", null);
        when(ticketService.setExternalRef(same(principal), eq(TICKET_ID), eq(ref))).thenReturn(updated);
        when(ticketReadService.toResponse(same(principal), same(updated))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(put(BASE + "/" + TICKET_ID + "/external-ref"), body("system", "halo", "id", "48213")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID));
    }

    @Test
    void put_unknownTicket_404() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketService.setExternalRef(same(principal), eq("missing"), any()))
                .thenThrow(new TicketNotFoundException("missing"));

        mockMvc.perform(jsonRequest(put(BASE + "/missing/external-ref"), body("system", "halo", "id", "48213")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));
    }

    @Test
    void put_heldByOther_409() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketService.setExternalRef(same(principal), eq(TICKET_ID), any()))
                .thenThrow(new TicketExternalRefConflictException("t-other"));

        mockMvc.perform(jsonRequest(put(BASE + "/" + TICKET_ID + "/external-ref"), body("system", "halo", "id", "48213")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("t-other")));
    }

    @Test
    void delete_externalRef_200() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket cleared = ticket();
        when(ticketService.clearExternalRef(same(principal), eq(TICKET_ID))).thenReturn(cleared);
        when(ticketReadService.toResponse(same(principal), same(cleared))).thenReturn(ticketResponse());

        mockMvc.perform(delete(BASE + "/" + TICKET_ID + "/external-ref"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID));
    }

    @Test
    void delete_unknownTicket_404() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        when(ticketService.clearExternalRef(same(principal), eq("missing")))
                .thenThrow(new TicketNotFoundException("missing"));

        mockMvc.perform(delete(BASE + "/missing/external-ref"))
                .andExpect(status().isNotFound());
    }

    @Test
    void list_byExternalRef_passesFilter() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        stubEmptyPage(principal);

        mockMvc.perform(get(BASE).param("externalSystem", "halo").param("externalId", "48213"))
                .andExpect(status().isOk());

        ArgumentCaptor<TicketFilterInput> filter = ArgumentCaptor.forClass(TicketFilterInput.class);
        verify(ticketService).getTickets(same(principal), filter.capture(), any(), any(), any());
        assertEquals("halo", filter.getValue().getExternalSystem());
        assertEquals("48213", filter.getValue().getExternalId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"externalSystem", "externalId"})
    void list_onlyOneOfPair_400(String param) throws Exception {
        mockMvc.perform(get(BASE).param(param, "x"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void list_updatedFrom_passedToTheFilter() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        stubEmptyPage(principal);

        mockMvc.perform(get(BASE).param("updatedFrom", "2026-12-10T12:00:00Z"))
                .andExpect(status().isOk());

        ArgumentCaptor<TicketFilterInput> filter = ArgumentCaptor.forClass(TicketFilterInput.class);
        verify(ticketService).getTickets(same(principal), filter.capture(), any(), any(), any());
        assertEquals(Instant.parse("2026-12-10T12:00:00Z"), filter.getValue().getUpdatedFrom());
    }

    @Test
    void list_updatedFromNotADateTime_400() throws Exception {
        mockMvc.perform(get(BASE).param("updatedFrom", "yesterday"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(ticketService);
    }

    // --- alert dedup key (CU-17tkuw6g44k) ---

    @Test
    void post_dedupKeyAtTheLengthLimit_acceptedAndPassedOn() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket created = ticket();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenReturn(new TicketCreation(created, true));
        when(ticketReadService.toResponse(same(principal), same(created))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(post(BASE), body("title", "Disk failing", "dedupKey", "k".repeat(200))))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateTicketInput> input = ArgumentCaptor.forClass(CreateTicketInput.class);
        verify(ticketDedupService).createOrRepeat(same(principal), input.capture());
        assertEquals("k".repeat(200), input.getValue().getDedupKey());
    }

    // The limit and the blank check apply to the key as stored: trimmed.
    @ParameterizedTest
    @ValueSource(strings = {"s1:alert-7\n", "s1:alert\n7", " s1:alert-7 "})
    void post_dedupKeyWithLineBreaksOrSpaces_accepted(String dedupKey) throws Exception {
        // setup
        AuthPrincipal principal = resolvedPrincipal();
        Ticket created = ticket();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenReturn(new TicketCreation(created, true));
        when(ticketReadService.toResponse(same(principal), same(created))).thenReturn(ticketResponse());

        // execution + verifications
        mockMvc.perform(jsonRequest(post(BASE), body("title", "Disk failing", "dedupKey", dedupKey)))
                .andExpect(status().isCreated());
    }

    @Test
    void post_dedupKeyAtTheLimitWithATrailingSpace_accepted() throws Exception {
        // setup
        AuthPrincipal principal = resolvedPrincipal();
        Ticket created = ticket();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenReturn(new TicketCreation(created, true));
        when(ticketReadService.toResponse(same(principal), same(created))).thenReturn(ticketResponse());

        // execution + verifications
        mockMvc.perform(jsonRequest(post(BASE), body("title", "Disk failing", "dedupKey", "k".repeat(200) + " ")))
                .andExpect(status().isCreated());
    }

    @Test
    void post_dedupKeyOverTheLengthLimit_400() throws Exception {
        mockMvc.perform(jsonRequest(post(BASE), body("title", "Disk failing", "dedupKey", "k".repeat(201))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("dedupKey"));

        verifyNoInteractions(ticketDedupService, ticketService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", " ", " 　 ", "\u001C"})
    void post_blankDedupKey_400(String dedupKey) throws Exception {
        mockMvc.perform(jsonRequest(post(BASE), body("title", "Disk failing", "dedupKey", dedupKey)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("dedupKey"));

        verifyNoInteractions(ticketDedupService, ticketService);
    }

    @Test
    void post_newTicket_201() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket created = ticket();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenReturn(new TicketCreation(created, true));
        when(ticketReadService.toResponse(same(principal), same(created))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(post(BASE), body("title", "Disk failing", "dedupKey", "s1:alert-7")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(TICKET_ID));
    }

    @Test
    void post_repeatOfAnOpenTicket_200WithThatTicket() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket open = ticket();
        when(ticketDedupService.createOrRepeat(same(principal), any())).thenReturn(new TicketCreation(open, false));
        when(ticketReadService.toResponse(same(principal), same(open))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(post(BASE), body("title", "Disk failing", "dedupKey", "s1:alert-7")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TICKET_ID));
    }

    @Test
    void list_dedupKey_passedToTheFilter() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        stubEmptyPage(principal);

        mockMvc.perform(get(BASE).param("dedupKey", "s1:alert-7"))
                .andExpect(status().isOk());

        ArgumentCaptor<TicketFilterInput> filter = ArgumentCaptor.forClass(TicketFilterInput.class);
        verify(ticketService).getTickets(same(principal), filter.capture(), any(), any(), any());
        assertEquals("s1:alert-7", filter.getValue().getDedupKey());
    }

    // The key is set only on create: a PATCH carrying one neither fails nor reaches the domain.
    @Test
    void patch_withDedupKey_keyIsNotUpdated() throws Exception {
        AuthPrincipal principal = resolvedPrincipal();
        Ticket updated = ticket();
        when(ticketService.updateTicket(same(principal), eq(TICKET_ID), any())).thenReturn(updated);
        when(ticketReadService.toResponse(same(principal), same(updated))).thenReturn(ticketResponse());

        mockMvc.perform(jsonRequest(patch(BASE + "/" + TICKET_ID), body("title", "New title", "dedupKey", "other")))
                .andExpect(status().isOk());

        ArgumentCaptor<UpdateTicketInput> input = ArgumentCaptor.forClass(UpdateTicketInput.class);
        verify(ticketService).updateTicket(same(principal), eq(TICKET_ID), input.capture());
        assertEquals(UpdateTicketInput.builder().id(TICKET_ID).title("New title").build(), input.getValue());
        verifyNoInteractions(ticketDedupService);
    }
}
