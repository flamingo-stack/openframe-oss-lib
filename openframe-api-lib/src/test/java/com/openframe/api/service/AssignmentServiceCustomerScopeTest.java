package com.openframe.api.service;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.core.access.SystemJob;
import com.openframe.data.document.assignment.AssignmentItemType;
import com.openframe.data.document.assignment.AssignmentTargetType;
import com.openframe.data.document.assignment.ItemAssignment;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.repository.assignment.ItemAssignmentRepository;
import com.openframe.data.repository.cursor.KeysetCursor;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An article linked to customers A and B, and to a device of each: a person limited to A sees, counts and removes
 * only A's links; the links to B stay. A person with every customer is unchanged.
 */
class AssignmentServiceCustomerScopeTest {

    private static final String ARTICLE = "a1";
    private static final AssignmentTargetType ORGANIZATION = AssignmentTargetType.ORGANIZATION;
    private static final AssignmentTargetType DEVICE = AssignmentTargetType.DEVICE;

    private final ItemAssignmentRepository repository = mock(ItemAssignmentRepository.class);
    private final OrganizationRepository organizationRepository = mock(OrganizationRepository.class);
    private final MachineRepository machineRepository = mock(MachineRepository.class);
    private final ApiAudit apiAudit = mock(ApiAudit.class);
    private final AssignmentService service = new AssignmentService(repository, organizationRepository,
            machineRepository, mock(TicketRepository.class), mock(KnowledgeBaseItemRepository.class), apiAudit);

    @BeforeEach
    void seed() {
        when(repository.findByItemIdAndTargetType(ARTICLE, ORGANIZATION))
                .thenReturn(List.of(link(ORGANIZATION, "org-a"), link(ORGANIZATION, "org-b")));
        when(repository.findByItemIdAndTargetType(ARTICLE, DEVICE))
                .thenReturn(List.of(link(DEVICE, "dev-a"), link(DEVICE, "dev-b")));
        when(repository.findByItemIdAndTargetTypeAndTargetId(eq(ARTICLE), any(), anyString()))
                .thenAnswer(call -> Optional.of(link(call.getArgument(1), call.getArgument(2))));
        // The scope filter: the system finds both, a caller limited to A only A's.
        when(organizationRepository.findByOrganizationIdIn(any())).thenAnswer(call -> organizations(call.getArgument(0)));
        when(machineRepository.findByMachineIdIn(any())).thenAnswer(call -> machines(call.getArgument(0)));
        doAnswer(call -> {
            call.<Runnable>getArgument(5).run();
            return null;
        }).when(apiAudit).unassignItem(any(), any(), any(), any(), any(), any());
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Saving the article's customers without A, as the person limited to A, removes A and keeps B")
    void limitedToA_replaceKeepsB() {
        ScopedTestCallers.signInScopedTo("org-a");

        service.replaceAssignments(ARTICLE, AssignmentItemType.KNOWLEDGE_ARTICLE, ORGANIZATION, List.of());

        verify(repository).deleteByItemIdAndTargetTypeAndTargetId(ARTICLE, ORGANIZATION, "org-a");
        verify(repository, never()).deleteByItemIdAndTargetTypeAndTargetId(ARTICLE, ORGANIZATION, "org-b");
    }

    @Test
    @DisplayName("Removing every device link, as the person limited to A, keeps B's device")
    void limitedToA_unassignAllKeepsBDevice() {
        ScopedTestCallers.signInScopedTo("org-a");

        service.unassignAllByType(ARTICLE, DEVICE);

        verify(repository).deleteByItemIdAndTargetTypeAndTargetId(ARTICLE, DEVICE, "dev-a");
        verify(repository, never()).deleteByItemIdAndTargetTypeAndTargetId(ARTICLE, DEVICE, "dev-b");
    }

    @Test
    @DisplayName("The person limited to A gets counts without B's links, and the list query leaves B out")
    void limitedToA_countsAndListLeaveBOut() {
        ScopedTestCallers.signInScopedTo("org-a");
        when(repository.countByItemIdGroupedByTargetType(ARTICLE)).thenReturn(Map.of(ORGANIZATION, 2L, DEVICE, 2L));
        when(repository.countAssignments(eq(ARTICLE), eq(ORGANIZATION), eq(Set.of("org-b")), isNull())).thenReturn(1L);
        when(repository.findAssignmentsWithCursor(eq(ARTICLE), eq(ORGANIZATION), eq(Set.of("org-b")), isNull(),
                anyString(), anyString(), any(), anyBoolean(), anyInt())).thenReturn(List.of(link(ORGANIZATION, "org-a")));
        when(repository.getDefaultSortField()).thenReturn("createdAt");
        when(repository.keysetCursor(any(), anyString(), anyString())).thenReturn(
                KeysetCursor.ofString("createdAt", Sort.Direction.DESC, "x", "000000000000000000000001"));

        assertThat(service.countAssignmentsByTargetType(ARTICLE)).isEqualTo(Map.of(ORGANIZATION, 1L, DEVICE, 1L));
        CountedGenericQueryResult<ItemAssignment> page = service.queryAssignments(ARTICLE, ORGANIZATION,
                CursorPaginationCriteria.builder().limit(10).build(), null, null);

        assertThat(page.getItems()).extracting(ItemAssignment::getTargetId).containsExactly("org-a");
        assertThat(page.getFilteredCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("A person with every customer gets every link counted and removes what the list leaves out, as before")
    void everyCustomer_isUnchanged() {
        when(repository.countByItemIdGroupedByTargetType(ARTICLE)).thenReturn(Map.of(ORGANIZATION, 2L));

        assertThat(service.countAssignmentsByTargetType(ARTICLE)).isEqualTo(Map.of(ORGANIZATION, 2L));
        service.replaceAssignments(ARTICLE, AssignmentItemType.KNOWLEDGE_ARTICLE, ORGANIZATION, List.of());

        verify(repository).deleteByItemIdAndTargetTypeAndTargetId(ARTICLE, ORGANIZATION, "org-a");
        verify(repository).deleteByItemIdAndTargetTypeAndTargetId(ARTICLE, ORGANIZATION, "org-b");
        verify(organizationRepository, never()).findByOrganizationIdIn(any());
    }

    private static List<Organization> organizations(Collection<String> ids) {
        return ids.stream()
                .filter(id -> SystemJob.isRunning() || "org-a".equals(id))
                .<Organization>map(id -> Organization.builder().organizationId(id).build())
                .toList();
    }

    private static List<Machine> machines(Collection<String> ids) {
        return ids.stream()
                .filter(id -> SystemJob.isRunning() || "dev-a".equals(id))
                .map(id -> {
                    Machine machine = new Machine();
                    machine.setMachineId(id);
                    return machine;
                })
                .toList();
    }

    private static ItemAssignment link(AssignmentTargetType targetType, String targetId) {
        return ItemAssignment.builder().itemId(ARTICLE).itemType(AssignmentItemType.KNOWLEDGE_ARTICLE)
                .targetType(targetType).targetId(targetId).displayName(targetId).build();
    }
}
