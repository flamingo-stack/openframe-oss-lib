package com.openframe.api.service.rmm.script;

import com.openframe.api.service.ApiAudit;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.repository.tag.TagRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static com.openframe.data.document.tag.TagEntityType.SCRIPT;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScriptTagServiceReplaceTagsTest {

    private static final String SCRIPT_ID = "script-1";

    @Mock private TagRepository tagRepository;
    @Mock private TagAssignmentRepository tagAssignmentRepository;
    @Mock private ApiAudit apiAudit;
    @InjectMocks private ScriptTagService service;

    @Test
    void replaceTags_tagIdsNull_auditsAnEmptyTagSetAfterTheSave() {
        // setup
        assignedBefore("t1");

        // execution
        service.replaceTags(SCRIPT_ID, null);

        // verifications
        verify(apiAudit).recordScriptTagChanges(eq(SCRIPT_ID), eq(Set.of("t1")), eq(Set.of()), any());
    }

    @Test
    void replaceTags_tagsReplaced_readsTheAssignedTagsBeforeDeletingThem() {
        // execution
        service.replaceTags(SCRIPT_ID, List.of("t1"));

        // verifications
        InOrder order = inOrder(tagAssignmentRepository);
        order.verify(tagAssignmentRepository).findByEntityIdAndEntityType(SCRIPT_ID, SCRIPT);
        order.verify(tagAssignmentRepository).deleteByEntityIdAndEntityType(SCRIPT_ID, SCRIPT);
    }

    private void assignedBefore(String... tagIds) {
        when(tagAssignmentRepository.findByEntityIdAndEntityType(SCRIPT_ID, SCRIPT))
                .thenReturn(Stream.of(tagIds).map(ScriptTagServiceReplaceTagsTest::assignment).toList());
    }

    private static TagAssignment assignment(String tagId) {
        return TagAssignment.builder().entityId(SCRIPT_ID).tagId(tagId).entityType(SCRIPT).build();
    }
}
