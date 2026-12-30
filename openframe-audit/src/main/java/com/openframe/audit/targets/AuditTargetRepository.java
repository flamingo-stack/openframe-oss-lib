package com.openframe.audit.targets;

import com.mongodb.ReadPreference;
import com.openframe.data.service.AuditTenantResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

import static com.openframe.data.document.audit.AuditTargetType.TICKET;
import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
@RequiredArgsConstructor
public class AuditTargetRepository {

    private final MongoTemplate mongoTemplate;
    private final AuditTargetRegistry targets;
    private final AuditTenantResolver tenantResolver;

    public Optional<LoadedTarget> load(List<AuditTarget<?>> candidates, String id) {
        return candidates.stream()
                .map(target -> loadAs(target, id))
                .flatMap(Optional::stream)
                .findFirst();
    }

    private <T> Optional<LoadedTarget> loadAs(AuditTarget<T> target, String id) {
        Optional<T> document = target.container() == null
                ? Optional.ofNullable(mongoTemplate.findOne(primaryQuery(target.idField(), id), target.documentType()))
                : findElement(target.container(), target.idField(), id);
        return document
                .filter(found -> !belongsToAnotherTenant(target, found))
                .map(found -> new LoadedTarget(target, found, ticketOf(target, found)));
    }

    // The id comes from the caller, and not every document is limited to the tenant by the template it is read with.
    private <T> boolean belongsToAnotherTenant(AuditTarget<T> target, T document) {
        String servedTenantId = tenantResolver.isolatedTenantId();
        String tenantId = target.tenantId().apply(document);
        return servedTenantId != null && tenantId != null && !servedTenantId.equals(tenantId);
    }

    private <T> LoadedTarget ticketOf(AuditTarget<T> target, T document) {
        String ticketId = target.ticketId().apply(document);
        if (ticketId == null) {
            return null;
        }
        boolean complete = target.organizationIdOf(document) != null && target.deviceIdOf(document) != null;
        return complete ? null : load(targets.find(TICKET), ticketId).orElse(null);
    }

    private <C, T> Optional<T> findElement(AuditTarget.Container<C, T> container, String idField, String id) {
        C parent = mongoTemplate.findOne(primaryQuery(container.elementsField() + "." + idField, id), container.type());
        return Optional.ofNullable(parent).stream()
                .flatMap(found -> container.elements().apply(found).stream())
                .filter(element -> id.equals(container.elementId().apply(element)))
                .findFirst();
    }

    private static Query primaryQuery(String field, String id) {
        return Query.query(where(field).is(id)).withReadPreference(ReadPreference.primary());
    }
}
