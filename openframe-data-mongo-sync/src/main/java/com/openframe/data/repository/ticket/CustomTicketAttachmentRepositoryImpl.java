package com.openframe.data.repository.ticket;

import com.mongodb.ReadPreference;
import com.openframe.data.document.ticket.TicketAttachment;
import com.openframe.data.document.ticket.TicketAttachment.Fields;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.time.temporal.ChronoUnit.MILLIS;

/** Atomically inserts ticket attachment metadata while preserving an existing copy on retry. */
@RequiredArgsConstructor
public class CustomTicketAttachmentRepositoryImpl implements CustomTicketAttachmentRepository {
    private static final String DOCUMENT_ID = "_id";

    private final MongoTemplate mongoTemplate;

    @Override
    public TicketAttachment insertIfAbsent(TicketAttachment attachment) {
        return insertIfAbsentWithResult(attachment).attachment();
    }

    @Override
    public TicketAttachmentInsertionResult insertIfAbsentWithResult(TicketAttachment attachment) {
        String storagePath = attachment.getStoragePath();
        Query query = Query.query(ticketScope(attachment).and(Fields.storagePath).is(storagePath));
        String id = attachmentId(attachment.getTenantId(), storagePath);
        return insertTicketAttachment(attachment, query, id);
    }

    @Override
    public TicketAttachmentInsertionResult insertIfAbsentWithResult(TicketAttachment attachment,
                                                                    String logicalStoragePath) {
        String id = attachmentId(attachment.getTenantId(), logicalStoragePath);
        Query query = Query.query(ticketScope(attachment).and(DOCUMENT_ID).is(id));
        return insertTicketAttachment(attachment, query, id);
    }

    private Criteria ticketScope(TicketAttachment attachment) {
        return Criteria.where(Fields.tenantId).is(attachment.getTenantId())
                .and(Fields.ticketId).is(attachment.getTicketId());
    }

    private String attachmentId(String tenantId, String storagePath) {
        String identity = tenantId + "/" + storagePath;
        return UUID.nameUUIDFromBytes(identity.getBytes(UTF_8)).toString();
    }

    private TicketAttachmentInsertionResult insertTicketAttachment(TicketAttachment attachment, Query query, String id) {
        Instant uploadedAt = Instant.now().truncatedTo(MILLIS);
        Update update = new Update()
                .setOnInsert(DOCUMENT_ID, id)
                .setOnInsert(Fields.storagePath, attachment.getStoragePath())
                .setOnInsert(Fields.fileName, attachment.getFileName())
                .setOnInsert(Fields.contentType, attachment.getContentType())
                .setOnInsert(Fields.fileSize, attachment.getFileSize())
                .setOnInsert(Fields.uploadedBy, attachment.getUploadedBy())
                .setOnInsert(Fields.uploadedAt, uploadedAt);

        TicketAttachment existing = findOrInsert(query, update);
        if (existing != null) {
            return new TicketAttachmentInsertionResult(existing, false);
        }
        TicketAttachment inserted = attachment.toBuilder().id(id).uploadedAt(uploadedAt).build();
        return new TicketAttachmentInsertionResult(inserted, true);
    }

    private TicketAttachment findOrInsert(Query query, Update update) {
        FindAndModifyOptions options = FindAndModifyOptions.options().upsert(true);
        try {
            return mongoTemplate.findAndModify(query, update, options, TicketAttachment.class);
        } catch (DuplicateKeyException exception) {
            return findConcurrentCopy(query, exception);
        }
    }

    private TicketAttachment findConcurrentCopy(Query query, DuplicateKeyException exception) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw exception;
        }
        return Optional.ofNullable(mongoTemplate.findOne(query.withReadPreference(ReadPreference.primary()),
                        TicketAttachment.class))
                .orElseThrow(() -> exception);
    }
}
