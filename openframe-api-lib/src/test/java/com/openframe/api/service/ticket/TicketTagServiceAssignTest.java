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
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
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

    private Boolean changed;

    @Test
    void addTagToTicket_tagNotOnTheTicket_assignsItAndReportsAChange() {
        urgentTagOnAnExistingTicket();
        runsTheAuditedAdd();
        when(tagAssignmentRepository.findByEntityIdAndTagIdAndEntityType(TICKET_ID, TAG_ID, TagEntityType.TICKET))
                .thenReturn(Optional.empty());

        service.addTagToTicket(admin(), TICKET_ID, TAG_ID);

        assertThat(changed).isTrue();
        verify(tagAssignmentRepository).save(ASSIGNMENT);
    }

    @Test
    void addTagToTicket_tagAlreadyOnTheTicket_assignsNothingAndReportsNoChange() {
        urgentTagOnAnExistingTicket();
        runsTheAuditedAdd();
        when(tagAssignmentRepository.findByEntityIdAndTagIdAndEntityType(TICKET_ID, TAG_ID, TagEntityType.TICKET))
                .thenReturn(Optional.of(ASSIGNMENT));

        service.addTagToTicket(admin(), TICKET_ID, TAG_ID);

        assertThat(changed).isFalse();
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
    void removeTagFromTicket_tagOnTheTicket_removesItAndReportsAChange() {
        urgentTagOnAnExistingTicket();
        runsTheAuditedRemove();
        when(tagAssignmentRepository.findByEntityIdAndTagIdAndEntityType(TICKET_ID, TAG_ID, TagEntityType.TICKET))
                .thenReturn(Optional.of(ASSIGNMENT));

        service.removeTagFromTicket(admin(), TICKET_ID, TAG_ID);

        assertThat(changed).isTrue();
        verify(tagAssignmentRepository).deleteByEntityIdAndTagIdAndEntityType(TICKET_ID, TAG_ID, TagEntityType.TICKET);
    }

    @Test
    void removeTagFromTicket_tagNotOnTheTicket_reportsNoChange() {
        urgentTagOnAnExistingTicket();
        runsTheAuditedRemove();
        when(tagAssignmentRepository.findByEntityIdAndTagIdAndEntityType(TICKET_ID, TAG_ID, TagEntityType.TICKET))
                .thenReturn(Optional.empty());

        service.removeTagFromTicket(admin(), TICKET_ID, TAG_ID);

        assertThat(changed).isFalse();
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
    void createTagAssignments_twoTags_recordsBothAsAdded() {
        service.createTagAssignments(TICKET_ID, List.of(TAG_ID, "tag-2"));

        verify(apiAudit).recordTicketTagChanges(TICKET_ID, List.of(TAG_ID, "tag-2"), List.of());
    }

    private void urgentTagOnAnExistingTicket() {
        urgentTag();
        when(ticketRepository.existsById(TICKET_ID)).thenReturn(true);
    }

    private void urgentTag() {
        when(tagRepository.findById(TAG_ID)).thenReturn(Optional.of(URGENT));
    }

    private void runsTheAuditedAdd() {
        doAnswer(this::runWork).when(apiAudit).addTicketTag(any(), any(), any(), any());
    }

    private void runsTheAuditedRemove() {
        doAnswer(this::runWork).when(apiAudit).removeTicketTag(any(), any(), any(), any());
    }

    private Object runWork(InvocationOnMock invocation) {
        changed = invocation.<BooleanSupplier>getArgument(3).getAsBoolean();
        return null;
    }

    private static AuthPrincipal admin() {
        return AuthPrincipal.builder().id("user-1").actorType(ActorType.ADMIN).build();
    }

    private static AuthPrincipal agent() {
        return AuthPrincipal.builder().id("machine-1").actorType(ActorType.AGENT).build();
    }
}
