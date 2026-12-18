package com.openframe.api.service.ticket;

import com.openframe.api.service.ApiAudit;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketTagServiceSyncTest {

    private static final String TICKET_ID = "ticket-1";

    @Mock private TagRepository tagRepository;
    @Mock private TagAssignmentRepository tagAssignmentRepository;
    @Mock private TicketRepository ticketRepository;
    @Mock private ApiAudit apiAudit;

    @InjectMocks private TicketTagService service;

    @Test
    void syncTagAssignments_tagsReplaced_recordsOnlyTheRemovedAndTheAddedTags() {
        when(tagRepository.findAllById(List.of("t2", "t3")))
                .thenReturn(List.of(Tag.builder().id("t2").build(), Tag.builder().id("t3").build()));
        when(tagAssignmentRepository.findByEntityIdAndEntityType(TICKET_ID, TagEntityType.TICKET))
                .thenReturn(List.of(assigned("t1"), assigned("t2")));

        service.syncTagAssignments(TICKET_ID, List.of("t2", "t3"));

        InOrder order = inOrder(apiAudit);
        order.verify(apiAudit).recordTicketTagRemoved(TICKET_ID, "t1", null);
        order.verify(apiAudit).recordTicketTagAdded(TICKET_ID, "t3", null);
        order.verifyNoMoreInteractions();
    }

    @Test
    void syncTagAssignments_tagRepeatedInTheList_isAssignedOnce() {
        when(tagRepository.findAllById(List.of("t3"))).thenReturn(List.of(Tag.builder().id("t3").build()));
        when(tagAssignmentRepository.findByEntityIdAndEntityType(TICKET_ID, TagEntityType.TICKET))
                .thenReturn(List.of());

        service.syncTagAssignments(TICKET_ID, List.of("t3", "t3"));

        verify(tagAssignmentRepository).saveAll(List.of(assigned("t3")));
    }

    private static TagAssignment assigned(String tagId) {
        return TagAssignment.builder().entityId(TICKET_ID).tagId(tagId).entityType(TagEntityType.TICKET).build();
    }
}
