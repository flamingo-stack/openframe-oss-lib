package com.openframe.api.service.ticket;

import com.openframe.api.service.ApiAudit;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketTagServiceAssignTest {

    private static final String TICKET_ID = "ticket-1";
    private static final String TAG_ID = "tag-1";
    private static final Tag URGENT = Tag.builder().id(TAG_ID).key("urgent").build();
    private static final TagAssignment ASSIGNMENT =
            TagAssignment.builder().entityId(TICKET_ID).tagId(TAG_ID).entityType(TagEntityType.TICKET).build();

    @Mock private TagRepository tagRepository;
    @Mock private TagAssignmentRepository tagAssignmentRepository;
    @Mock private TicketRepository ticketRepository;
    @Mock private ApiAudit apiAudit;
    @InjectMocks private TicketTagService service;

    @Test
    void addTagToTicket_tagNotOnTheTicket_assignsItAndAnswersChanged() {
        urgentTagOnAnExistingTicket();
        runsTheAuditedAdd();
        when(tagAssignmentRepository.findByEntityIdAndTagIdAndEntityType(TICKET_ID, TAG_ID, TagEntityType.TICKET))
                .thenReturn(Optional.empty());

        assertThat(service.addTagToTicket(admin(), TICKET_ID, TAG_ID)).isTrue();

        verify(tagAssignmentRepository).save(ASSIGNMENT);
    }

    @Test
    void addTagToTicket_tagAlreadyOnTheTicket_assignsNothingAndAnswersUnchanged() {
        urgentTagOnAnExistingTicket();
        runsTheAuditedAdd();
        when(tagAssignmentRepository.findByEntityIdAndTagIdAndEntityType(TICKET_ID, TAG_ID, TagEntityType.TICKET))
                .thenReturn(Optional.of(ASSIGNMENT));

        assertThat(service.addTagToTicket(admin(), TICKET_ID, TAG_ID)).isFalse();

        verify(tagAssignmentRepository, never()).save(ASSIGNMENT);
    }

    @Test
    void addTagToTicket_callerNotAdmin_isRefusedInsideTheAuditedRun() {
        urgentTag();
        runsTheAuditedAdd();

        assertThatThrownBy(() -> service.addTagToTicket(agent(), TICKET_ID, TAG_ID))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Operation requires ADMIN access");

        verify(apiAudit).addTicketTag(eq(TICKET_ID), eq(TAG_ID), eq(URGENT), any());
    }

    @Test
    void removeTagFromTicket_tagOnTheTicket_removesItAndAnswersChanged() {
        urgentTagOnAnExistingTicket();
        runsTheAuditedRemove();
        when(tagAssignmentRepository.findByEntityIdAndTagIdAndEntityType(TICKET_ID, TAG_ID, TagEntityType.TICKET))
                .thenReturn(Optional.of(ASSIGNMENT));

        assertThat(service.removeTagFromTicket(admin(), TICKET_ID, TAG_ID)).isTrue();

        verify(tagAssignmentRepository).deleteByEntityIdAndTagIdAndEntityType(TICKET_ID, TAG_ID, TagEntityType.TICKET);
    }

    @Test
    void removeTagFromTicket_tagNotOnTheTicket_answersUnchanged() {
        urgentTagOnAnExistingTicket();
        runsTheAuditedRemove();
        when(tagAssignmentRepository.findByEntityIdAndTagIdAndEntityType(TICKET_ID, TAG_ID, TagEntityType.TICKET))
                .thenReturn(Optional.empty());

        assertThat(service.removeTagFromTicket(admin(), TICKET_ID, TAG_ID)).isFalse();
    }

    @Test
    void removeTagFromTicket_callerNotAdmin_isRefusedInsideTheAuditedRun() {
        urgentTag();
        runsTheAuditedRemove();

        assertThatThrownBy(() -> service.removeTagFromTicket(agent(), TICKET_ID, TAG_ID))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Operation requires ADMIN access");

        verify(apiAudit).removeTicketTag(eq(TICKET_ID), eq(TAG_ID), eq(URGENT), any());
    }

    @Test
    void createTagAssignments_tagRepeatedInTheList_assignsItOnce() {
        service.createTagAssignments(TICKET_ID, List.of(TAG_ID, TAG_ID));

        verify(tagAssignmentRepository).saveAll(List.of(ASSIGNMENT));
    }

    @Test
    void createTagAssignments_twoTags_recordsOneAddPerTag() {
        urgentTag();
        Tag vip = Tag.builder().id("tag-2").key("vip").build();
        when(tagRepository.findById("tag-2")).thenReturn(Optional.of(vip));

        service.createTagAssignments(TICKET_ID, List.of(TAG_ID, "tag-2"));

        verify(apiAudit).recordTicketTagAdded(TICKET_ID, TAG_ID, URGENT);
        verify(apiAudit).recordTicketTagAdded(TICKET_ID, "tag-2", vip);
    }

    private void urgentTagOnAnExistingTicket() {
        urgentTag();
        when(ticketRepository.existsById(TICKET_ID)).thenReturn(true);
    }

    private void urgentTag() {
        when(tagRepository.findById(TAG_ID)).thenReturn(Optional.of(URGENT));
    }

    private void runsTheAuditedAdd() {
        when(apiAudit.addTicketTag(any(), any(), any(), any()))
                .thenAnswer(invocation -> invocation.<BooleanSupplier>getArgument(3).getAsBoolean());
    }

    private void runsTheAuditedRemove() {
        when(apiAudit.removeTicketTag(any(), any(), any(), any()))
                .thenAnswer(invocation -> invocation.<BooleanSupplier>getArgument(3).getAsBoolean());
    }

    private static AuthPrincipal admin() {
        return AuthPrincipal.builder().id("user-1").actorType(ActorType.ADMIN).build();
    }

    private static AuthPrincipal agent() {
        return AuthPrincipal.builder().id("machine-1").actorType(ActorType.AGENT).build();
    }
}
