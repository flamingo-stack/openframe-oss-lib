package com.openframe.data.document.ticket;
import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.FieldNameConstants;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.Instant;
/**
 * Primary ticket entity for PSA/Ticketing functionality.
 * Owns all metadata; Dialog becomes a simplified child.
 *
 * Tags are stored via unified TagAssignment (shared tag system).
 * Attachments are stored in TicketAttachment collection.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldNameConstants
@CustomerScoped(ownerField = "assignedTo")
@Document(collection = "tickets")
@CompoundIndexes({
        @CompoundIndex(name = "tenant_ticketNumber_idx", def = "{'tenantId':1,'ticketNumber':1}", unique = true),
        @CompoundIndex(name = "status_kind", def = "{'statusKind': 1}"),
        @CompoundIndex(name = "status_id_order", def = "{'statusId': 1, 'order': 1}"),
        // Board activity filter: per-column staleness scan. Never edit a live index def in place.
        @CompoundIndex(name = "tenant_status_activity", def = "{'tenantId': 1, 'statusId': 1, 'lastActivityAt': 1}"),
        @CompoundIndex(name = "tenant_creation_source", def = "{'tenantId': 1, 'creationSource': 1}"),
        // Rule 3 of the inbound email pipeline's Match: the email tickets of a sender with a normalised subject.
        @CompoundIndex(name = "tenant_email_sender_subject",
                def = "{'tenantId': 1, 'emailOrigin.senderAddress': 1, 'emailOrigin.subjectKey': 1}"),
        @CompoundIndex(name = "tenant_requester_account_source",
                def = "{'tenantId': 1, 'requester.accountId': 1, 'creationSource': 1}"),
        // One ticket per outside reference; tickets without one are not indexed.
        @CompoundIndex(name = "tenant_external_ref",
                def = "{'tenantId': 1, 'externalRef.system': 1, 'externalRef.externalId': 1}",
                unique = true, partialFilter = "{'externalRef': {$type: 'object'}}"),
        @CompoundIndex(name = "tenant_requester_profile", def = "{'tenantId': 1, 'requesterPerson.profileId': 1}",
                partialFilter = "{'requesterPerson.profileId': {'$exists': true}}"),
        @CompoundIndex(name = "tenant_owner_person", def = "{'tenantId': 1, 'owner.personId': 1}",
                partialFilter = "{'owner.personId': {'$exists': true}}"),
        // One open ticket per alert dedup key; must list TicketStatusKind.OPEN_KINDS.
        @CompoundIndex(name = "tenant_open_dedup_key", def = "{'tenantId': 1, 'dedupKey': 1}", unique = true,
                partialFilter = "{'dedupKeyActive': true, 'statusKind': {$in: ['AI_ASSISTANCE', 'TECH_REQUIRED', 'CUSTOM']}}")
})
public class Ticket implements TenantScoped {
    @Id
    private String id;
    private String tenantId;
    private Integer ticketNumber;
    private String title;
    private String description;
    private String statusId;
    private TicketStatusKind statusKind;
    private TicketCreationSource creationSource;
    @Builder.Default
    private TicketType type = TicketType.SUPPORT_REQUEST;
    private TicketOwner owner;
    // Set only on tickets created from an inbound email; null on every other ticket.
    private TicketEmailOrigin emailOrigin;
    // The directory account the email sender was matched to; null when nobody matched.
    private TicketRequester requester;
    // Set only through the External API; null on every other ticket.
    private TicketExternalRef externalRef;
    private RequesterPerson requesterPerson;
    // Set only through the External API: an alert's dedup key; a repeat while the ticket is open adds to it.
    private String dedupKey;
    // False once a reopened ticket found its key held by another open ticket; null without a key.
    private Boolean dedupKeyActive;
    private Integer repeatCount;
    private Instant lastRepeatAt;
    // Digest of the last recorded title and description, so an unchanged repeat adds no note.
    private String lastRepeatDigest;
    @Indexed
    private String deviceId;
    private String deviceHostname;
    @Indexed
    private String organizationId;
    private String organizationName;
    private String reporterId;
    private String reporterName;
    @Indexed
    private String assignedTo;
    private String assignedName;
    private Boolean escalatedByUser;
    // Denormalized from the linked chat's approval requests; null reads as false.
    private Boolean hasPendingApproval;
    private String order;
    @CreatedDate
    private Instant createdAt;
    @LastModifiedDate
    private Instant updatedAt;
    private Instant resolvedAt;
    private Instant lastActivityAt;
    private Instant awaitingClientSince;
    private TicketResolver resolvedBy;
    @Indexed
    private String resolvedById;
    private String resolvedByName;
    private Integer reopenCount;
    @Version
    private Long version;

    public Instant effectiveLastActivityAt() {
        return lastActivityAt != null ? lastActivityAt : createdAt;
    }

    public boolean isAiDisabled() {
        return statusKind != null && statusKind != TicketStatusKind.AI_ASSISTANCE;
    }
}
