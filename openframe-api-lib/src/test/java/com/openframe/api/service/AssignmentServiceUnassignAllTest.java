package com.openframe.api.service;

import com.openframe.data.document.assignment.AssignmentItemType;
import com.openframe.data.document.assignment.AssignmentTargetType;
import com.openframe.data.document.assignment.ItemAssignment;
import com.openframe.data.repository.assignment.ItemAssignmentRepository;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssignmentServiceUnassignAllTest {

    private static final AssignmentTargetType ORGANIZATION = AssignmentTargetType.ORGANIZATION;

    private final ItemAssignmentRepository repository = mock(ItemAssignmentRepository.class);
    private final ApiAudit apiAudit = mock(ApiAudit.class);
    private final AssignmentService service = new AssignmentService(
            repository,
            mock(OrganizationRepository.class),
            mock(MachineRepository.class),
            mock(TicketRepository.class),
            mock(KnowledgeBaseItemRepository.class), apiAudit);

    @Test
    void unassignAllByType_severalLinks_storesOneDeleteEventPerLink() {
        twoLinkedCustomers();

        service.unassignAllByType("a1", ORGANIZATION);

        verify(apiAudit).unassignItem(eq(AssignmentItemType.KNOWLEDGE_ARTICLE), eq("a1"), eq(ORGANIZATION), eq("o1"),
                eq("Customer o1"), any());
        verify(apiAudit).unassignItem(eq(AssignmentItemType.KNOWLEDGE_ARTICLE), eq("a1"), eq(ORGANIZATION), eq("o2"),
                eq("Customer o2"), any());
    }

    @Test
    void unassignAllByType_severalLinks_deletesEachLinkWithoutReadingItAgain() {
        twoLinkedCustomers();

        service.unassignAllByType("a1", ORGANIZATION);

        verify(repository).deleteByItemIdAndTargetTypeAndTargetId("a1", ORGANIZATION, "o1");
        verify(repository).deleteByItemIdAndTargetTypeAndTargetId("a1", ORGANIZATION, "o2");
        verify(repository, never()).findByItemIdAndTargetTypeAndTargetId(any(), any(), any());
    }

    private void twoLinkedCustomers() {
        when(repository.findByItemIdAndTargetType("a1", ORGANIZATION)).thenReturn(List.of(link("o1"), link("o2")));
        doAnswer(invocation -> {
            invocation.<Runnable>getArgument(5).run();
            return null;
        }).when(apiAudit).unassignItem(any(), any(), any(), any(), any(), any());
    }

    private static ItemAssignment link(String targetId) {
        return ItemAssignment.builder()
                .itemId("a1")
                .itemType(AssignmentItemType.KNOWLEDGE_ARTICLE)
                .targetType(ORGANIZATION)
                .targetId(targetId)
                .displayName("Customer " + targetId)
                .build();
    }
}
