package com.openframe.api.service.knowledgebase;

import com.openframe.api.dto.knowledgebase.CreateArticleCommand;
import com.openframe.api.dto.knowledgebase.FolderChildrenAction;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.AssignmentService;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.knowledgebase.KnowledgeBaseArticleStatus;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItem;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItemType;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeBaseServiceTest {

    private static final String USER_ID = "user-1";
    private static final String UNKNOWN_TAG_ID = "tag-unknown";
    private static final String ITEM_ID = "item-1";
    private static final String FOLDER_ID = "folder-1";
    private static final String TARGET_FOLDER_ID = "folder-2";

    @Mock private KnowledgeBaseItemRepository repository;
    @Mock private KnowledgeBaseTagService knowledgeBaseTagService;
    @Mock private AssignmentService assignmentService;
    @Mock private ApiAudit apiAudit;

    @Captor private ArgumentCaptor<List<KnowledgeBaseItem>> batch;

    @InjectMocks private KnowledgeBaseService service;

    @Test
    void createArticle_unknownTag_articleNotSaved() {
        // setup
        List<String> tagIds = List.of(UNKNOWN_TAG_ID);
        CreateArticleCommand command = CreateArticleCommand.builder()
                .name("VPN setup")
                .tagIds(tagIds)
                .build();
        NotFoundException tagNotFound = new NotFoundException(ErrorCode.TAG_NOT_FOUND, "Tag not found: " + UNKNOWN_TAG_ID);
        doThrow(tagNotFound).when(knowledgeBaseTagService).requireExistingTags(tagIds);

        // execution
        assertThrows(NotFoundException.class, () -> service.createArticle(USER_ID, command));

        // verifications
        verify(repository, never()).save(any(KnowledgeBaseItem.class));
        verifyNoInteractions(assignmentService);
    }

    @Test
    void publishArticle_archivedArticle_publishedUnderUnarchive() {
        // setup
        KnowledgeBaseItem archived = article(ITEM_ID, "VPN setup", KnowledgeBaseArticleStatus.ARCHIVED);
        givenSavableItem(archived);
        givenPublishRunsFor(archived);

        // execution
        KnowledgeBaseItem published = service.publishArticle(ITEM_ID);

        // verifications
        assertThat(published.getStatus()).isEqualTo(KnowledgeBaseArticleStatus.PUBLISHED);
    }

    @Test
    void publishArticle_folder_refusedInsideTheAuditedWork() {
        // setup
        KnowledgeBaseItem folder = folder(ITEM_ID, "Docs");
        when(repository.findById(ITEM_ID)).thenReturn(Optional.of(folder));
        givenPublishRunsFor(folder);

        // execution
        assertThatThrownBy(() -> service.publishArticle(ITEM_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Only articles can be published.");
    }

    @Test
    void deleteFolder_moveChildrenIntoAnArticle_refusedWithoutChildEvents() {
        givenFolderWithChildren(article("article-1", "VPN setup", KnowledgeBaseArticleStatus.DRAFT));
        when(repository.findById(TARGET_FOLDER_ID)).thenReturn(Optional.of(
                article(TARGET_FOLDER_ID, "Printer guide", KnowledgeBaseArticleStatus.PUBLISHED)));

        assertThatThrownBy(() -> service.deleteFolder(FOLDER_ID, FolderChildrenAction.MOVE, TARGET_FOLDER_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Parent must be a folder: folder-2");

        verifyNoInteractions(apiAudit);
    }

    @Test
    void deleteFolder_archiveNestedFolder_recordsTheSubFolderDeleteAndTheArchiveOfItsArticle() {
        // setup
        givenSubFolderWithArticle();

        // execution
        service.deleteFolder(FOLDER_ID, FolderChildrenAction.ARCHIVE, null);

        // verifications
        verify(apiAudit).recordKbFolderDeleted(folder("folder-3", "Guides"));
        verify(apiAudit).archiveKbArticles(batch.capture(), any());
        assertThat(batch.getValue()).extracting(KnowledgeBaseItem::getId).containsExactly("article-1");
    }

    @Test
    void deleteFolder_moveChildrenIntoAnotherFolder_recordsTheirMoveOutOfTheDeletedFolder() {
        // setup
        givenFolderWithChildren(article("article-1", "VPN setup", KnowledgeBaseArticleStatus.DRAFT));
        when(repository.findById(TARGET_FOLDER_ID)).thenReturn(Optional.of(folder(TARGET_FOLDER_ID, "Guides")));

        // execution
        service.deleteFolder(FOLDER_ID, FolderChildrenAction.MOVE, TARGET_FOLDER_ID);

        // verifications
        verify(apiAudit).recordKbChildrenMoved(batch.capture(), eq(FOLDER_ID));
        assertThat(batch.getValue())
                .extracting(KnowledgeBaseItem::getId, KnowledgeBaseItem::getParentId)
                .containsExactly(tuple("article-1", TARGET_FOLDER_ID));
    }

    private void givenSavableItem(KnowledgeBaseItem item) {
        when(repository.findById(ITEM_ID)).thenReturn(Optional.of(item));
        when(repository.save(item)).thenReturn(item);
    }

    private void givenPublishRunsFor(KnowledgeBaseItem item) {
        when(apiAudit.changeKbArticleStatus(eq(item), eq(KnowledgeBaseArticleStatus.PUBLISHED), any()))
                .thenAnswer(invocation -> invocation.<Supplier<KnowledgeBaseItem>>getArgument(2).get());
    }

    private void givenFolderWithChildren(KnowledgeBaseItem... children) {
        when(repository.findById(FOLDER_ID)).thenReturn(Optional.of(folder(FOLDER_ID, "Docs")));
        when(repository.findByParentId(FOLDER_ID)).thenReturn(List.of(children));
    }

    private void givenSubFolderWithArticle() {
        givenFolderWithChildren(folder("folder-3", "Guides"));
        when(repository.findByParentId("folder-3")).thenReturn(List.of(
                article("article-1", "VPN setup", KnowledgeBaseArticleStatus.PUBLISHED)));
    }

    private static KnowledgeBaseItem folder(String id, String name) {
        return KnowledgeBaseItem.builder().id(id).type(KnowledgeBaseItemType.FOLDER).name(name).build();
    }

    private static KnowledgeBaseItem article(String id, String name, KnowledgeBaseArticleStatus status) {
        return KnowledgeBaseItem.builder()
                .id(id)
                .type(KnowledgeBaseItemType.ARTICLE)
                .name(name)
                .parentId(FOLDER_ID)
                .status(status)
                .build();
    }
}
