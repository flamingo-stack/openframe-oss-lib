package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.TicketAttachment;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration;
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

@SpringBootTest(classes = TicketAttachmentRepositoryIT.TestApplication.class)
@Tag("integration")
@Execution(CONCURRENT)
class TicketAttachmentRepositoryIT extends BaseMongoIntegrationTest {

    private static final String DATABASE = "ticket_attachments_" + UUID.randomUUID().toString().replace("-", "");

    @Autowired private TicketAttachmentRepository repository;

    @DynamicPropertySource
    static void isolateDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.database", () -> DATABASE);
    }

    @AfterAll
    static void dropIsolatedDatabase(@Autowired MongoTemplate mongoTemplate) {
        assertThat(mongoTemplate.getDb().getName()).isEqualTo(DATABASE);
        mongoTemplate.getDb().drop();
    }

    @Test
    void findByTicketIdAndStoragePathFromPrimary_matchesOnlyThatTicketAndPath() {
        // setup
        String ticketId = UUID.randomUUID().toString();
        String path = "attachments/" + ticketId + "/email-receipt-1/1-invoice.pdf";
        TicketAttachment target = repository.save(attachment(ticketId, path));
        repository.save(attachment(ticketId, "attachments/" + ticketId + "/email-receipt-1/2-photo.png"));
        repository.save(attachment(UUID.randomUUID().toString(), path));

        // execution
        Optional<TicketAttachment> found = repository.findByTicketIdAndStoragePathFromPrimary(ticketId, path);

        // verifications
        assertThat(found).map(TicketAttachment::getId).contains(target.getId());
    }

    @Test
    void insertIfAbsentWithResult_existingPath_returnsOriginalWithoutCountingAnInsertion() {
        // setup
        String ticketId = UUID.randomUUID().toString();
        String path = "attachments/" + ticketId + "/email-receipt-1/1-invoice.pdf";
        TicketAttachment original = attachment(ticketId, path);
        TicketAttachment retry = original.toBuilder().fileName("different-name").build();

        // execution
        TicketAttachmentInsertionResult first = repository.insertIfAbsentWithResult(original);
        TicketAttachmentInsertionResult second = repository.insertIfAbsentWithResult(retry);

        // verifications
        assertThat(first.inserted()).isTrue();
        assertThat(second.inserted()).isFalse();
        assertThat(second.attachment()).isEqualTo(first.attachment());
        assertThat(repository.findByTicketIdAndStoragePathFromPrimary(ticketId, path))
                .contains(first.attachment());
    }

    @Test
    void insertNewAttempt_committedCopyAlreadyExists_returnsOriginalActualPath() {
        // setup
        String ticketId = UUID.randomUUID().toString();
        String logicalPath = "attachments/" + ticketId + "/chat/file";
        String firstPath = logicalPath + "/first-attempt";
        TicketAttachment original = attachment(ticketId, firstPath);
        TicketAttachment retry = attachment(ticketId, logicalPath + "/next-attempt");

        // execution
        TicketAttachmentInsertionResult first = repository.insertIfAbsentWithResult(original, logicalPath);
        TicketAttachmentInsertionResult second = repository.insertIfAbsentWithResult(retry, logicalPath);

        // verifications
        assertThat(first.inserted()).isTrue();
        assertThat(second.inserted()).isFalse();
        assertThat(second.attachment()).isEqualTo(first.attachment());
        assertThat(repository.findByTicketId(ticketId)).containsExactly(first.attachment());
        assertThat(first.attachment().getStoragePath()).isEqualTo(firstPath);
    }

    @Test
    void insertNewAttempt_previouslyLinkedLogicalPath_reusesExistingAttachmentId() {
        // setup
        String ticketId = UUID.randomUUID().toString();
        String logicalPath = "attachments/" + ticketId + "/chat/file";
        TicketAttachment existing = repository.insertIfAbsent(attachment(ticketId, logicalPath));

        // execution
        TicketAttachmentInsertionResult attempt = repository.insertIfAbsentWithResult(
                attachment(ticketId, logicalPath + "/new-attempt"), logicalPath);

        // verifications
        assertThat(attempt.inserted()).isFalse();
        assertThat(attempt.attachment()).isEqualTo(existing);
        assertThat(repository.findById(existing.getId())).contains(existing);
    }

    private static TicketAttachment attachment(String ticketId, String storagePath) {
        return TicketAttachment.builder()
                .tenantId("tenant-1")
                .ticketId(ticketId)
                .fileName("file")
                .contentType("application/octet-stream")
                .fileSize(10L)
                .storagePath(storagePath)
                .uploadedBy("email")
                .build();
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({MongoAutoConfiguration.class, DataMongoAutoConfiguration.class})
    @EnableMongoRepositories(basePackageClasses = TicketAttachmentRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                    classes = TicketAttachmentRepository.class))
    static class TestApplication {
    }
}
