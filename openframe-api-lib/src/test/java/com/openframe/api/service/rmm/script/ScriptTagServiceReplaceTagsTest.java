package com.openframe.api.service.rmm.script;

import com.openframe.api.service.ApiAudit;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.repository.tag.TagRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.openframe.data.document.tag.TagEntityType.SCRIPT;
import static org.assertj.core.api.Assertions.assertThat;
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
    @Captor private ArgumentCaptor<Function<List<String>, List<Tag>>> tagsByIdCaptor;
    @InjectMocks private ScriptTagService service;

    @Test
    void replaceTags_tagsChanged_recordsAnAddPerNewTagAndARemovePerDroppedTag() {
        assignedBefore("t1", "t2");
        when(tagRepository.findAllById(List.of("t3", "t1"))).thenReturn(List.of(tag("t3", "region"), tag("t1", "env")));

        service.replaceTags(SCRIPT_ID, List.of("t2", "t3"));

        verify(apiAudit).recordScriptTagChanges(eq(SCRIPT_ID), eq(Set.of("t1", "t2")), eq(Set.of("t2", "t3")),
                tagsByIdCaptor.capture());
        assertThat(tagsByIdCaptor.getValue().apply(List.of("t3", "t1")))
                .extracting(Tag::getKey)
                .containsExactly("region", "env");
    }

    @Test
    void replaceTags_sameTagsInAnotherOrder_recordsNothing() {
        assignedBefore("t1", "t2");

        service.replaceTags(SCRIPT_ID, List.of("t2", "t1"));

        verify(apiAudit).recordScriptTagChanges(eq(SCRIPT_ID), eq(Set.of("t1", "t2")), eq(Set.of("t1", "t2")), any());
    }

    @Test
    void replaceTags_tagIdsNull_recordsARemoveForTheAssignedTag() {
        assignedBefore("t1");

        service.replaceTags(SCRIPT_ID, null);

        verify(apiAudit).recordScriptTagChanges(eq(SCRIPT_ID), eq(Set.of("t1")), eq(Set.of()), any());
    }

    @Test
    void replaceTags_tagIdRepeated_recordsOneAdd() {
        assignedBefore();

        service.replaceTags(SCRIPT_ID, List.of("t1", "t1"));

        verify(apiAudit).recordScriptTagChanges(eq(SCRIPT_ID), eq(Set.of()), eq(Set.of("t1")), any());
    }

    @Test
    void replaceTags_tagsReplaced_readsTheAssignedTagsBeforeDeletingThem() {
        service.replaceTags(SCRIPT_ID, List.of("t1"));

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

    private static Tag tag(String id, String key) {
        return Tag.builder().id(id).key(key).build();
    }
}
