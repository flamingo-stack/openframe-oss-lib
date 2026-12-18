package com.openframe.data.mongo;

import com.openframe.data.document.CustomerScoped;
import org.bson.Document;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.BeansException;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.aggregation.TypedAggregation;
import org.springframework.data.mongodb.core.query.BasicQuery;
import org.springframework.data.mongodb.core.query.CriteriaDefinition;
import org.springframework.data.mongodb.core.query.Query;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The customer filter of one {@link CustomerScoped} collection for one set of allowed organization ids: the Mongo
 * criteria for reads, updates, deletes and aggregations, and the check for a record about to be written.
 */
public final class CustomerScopeFilter {

    /** The key of the combining operator; the original query and the scope go side by side under it. */
    private static final String AND = "$and";

    /** The stage name of a pipeline's filter. */
    private static final String MATCH = "$match";

    private final CustomerScoped rule;
    private final Set<String> allowed;

    /** The caller's user id for the {@link CustomerScoped#ownerField()} exception; null when there is none. */
    private final String callerId;

    /**
     * @param rule    the collection's {@link CustomerScoped} declaration
     * @param allowed the organization ids the caller may touch; empty matches no linked record
     */
    public CustomerScopeFilter(CustomerScoped rule, Set<String> allowed) {
        this(rule, allowed, null);
    }

    /**
     * @param rule     the collection's {@link CustomerScoped} declaration
     * @param allowed  the organization ids the caller may touch; empty matches no linked record
     * @param callerId the caller's user id, so their own records without a customer stay visible where the rule
     *                 names an owner field; null for none
     */
    public CustomerScopeFilter(CustomerScoped rule, Set<String> allowed, String callerId) {
        this.rule = rule;
        this.allowed = Set.copyOf(allowed);
        this.callerId = callerId;
    }

    /** The criteria a record of the collection must match to be inside the scope. */
    public Document criteria() {
        String field = rule.field();
        List<String> ids = List.copyOf(allowed);
        if (rule.many() && rule.anyOf()) {
            return new Document(field, new Document("$in", ids));
        }
        if (rule.many()) {
            Document notOutside = new Document(field,
                    new Document("$not", new Document("$elemMatch", new Document("$nin", ids))));
            Document namesOne = new Document(field, new Document("$exists", true).append("$ne", List.of()));
            return new Document(AND, List.of(namesOne, notOutside));
        }
        Document linked = new Document(field, new Document("$in", ids));
        if (rule.unlinkedVisible() || rule.unlinkedReadOnly()) {
            return new Document("$or", List.of(linked, new Document(field, null)));
        }
        if (hasOwnerException()) {
            Document own = new Document(field, null).append(rule.ownerField(), callerId);
            return new Document("$or", List.of(linked, own));
        }
        return linked;
    }

    /**
     * {@code query} limited to the scope. A query already limited by this filter comes back as it is, so a query
     * object reused for a count and a find is not wrapped twice.
     */
    public Query apply(Query query) {
        Document scope = criteria();
        Document original = query.getQueryObject();
        if (isApplied(original, scope)) {
            return query;
        }
        Document combined = original.isEmpty() ? new Document(scope) : new Document(AND, List.of(original, scope));
        return new ScopedQuery(query, combined);
    }

    /** Whether {@code queryObject} already carries {@code scope}, alone or as one part of an {@code $and}. */
    private static boolean isApplied(Document queryObject, Document scope) {
        if (queryObject.equals(scope)) {
            return true;
        }
        Object parts = queryObject.get(AND);
        return parts instanceof List<?> list && list.contains(scope);
    }

    /**
     * A copy of a query (fields, sort, paging, collation, hints) whose criteria are replaced by the scoped ones;
     * criteria added later are merged into them, as a {@link BasicQuery} does.
     */
    private static final class ScopedQuery extends BasicQuery {

        private final Document criteria;

        ScopedQuery(Query source, Document criteria) {
            super(source);
            this.criteria = criteria;
        }

        @Override
        public Document getQueryObject() {
            return criteria;
        }

        @Override
        public Query addCriteria(CriteriaDefinition definition) {
            criteria.putAll(definition.getCriteriaObject());
            return this;
        }
    }

    /** {@code aggregation} with the scope as its first stage, keeping its input type and options. */
    public Aggregation apply(Aggregation aggregation) {
        AggregationOperation match = context -> new Document(MATCH, context.getMappedObject(criteria()));
        List<AggregationOperation> stages = new ArrayList<>();
        stages.add(match);
        stages.addAll(aggregation.getPipeline().getOperations());
        Aggregation scoped = aggregation instanceof TypedAggregation<?> typed
                ? Aggregation.newAggregation(typed.getInputType(), stages)
                : Aggregation.newAggregation(stages);
        return scoped.withOptions(aggregation.getOptions());
    }

    /** Whether {@code entity}, about to be written, is inside the scope. */
    public boolean allows(Object entity) {
        Object value = read(entity, rule.field());
        if (rule.many()) {
            if (!(value instanceof Collection<?> ids) || ids.isEmpty()) {
                return false;
            }
            return rule.anyOf() ? ids.stream().anyMatch(allowed::contains) : allowed.containsAll(ids);
        }
        if (value == null) {
            return rule.unlinkedVisible() || isOwnRecord(entity);
        }
        return allowed.contains(value.toString());
    }

    /**
     * Stores the caller's customers on {@code entity} when the rule asks for it (decision 5) and the record names
     * none; a record that names customers is left as it is.
     *
     * @return whether the entity was changed
     */
    public boolean fillEmptyWithScope(Object entity) {
        if (!rule.many() || !rule.fillEmptyWithScope() || entity instanceof Document) {
            return false;
        }
        Object value = read(entity, rule.field());
        if (value instanceof Collection<?> ids && !ids.isEmpty()) {
            return false;
        }
        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(entity);
        wrapper.setAutoGrowNestedPaths(true);
        wrapper.setPropertyValue(rule.field(), new ArrayList<>(allowed.stream().sorted().toList()));
        return true;
    }

    /** Whether the rule names an owner field and the caller is known, so their own unlinked records count. */
    private boolean hasOwnerException() {
        return !rule.ownerField().isEmpty() && callerId != null && !rule.many();
    }

    /** Whether {@code entity} names the caller in the rule's owner field. */
    private boolean isOwnRecord(Object entity) {
        return hasOwnerException() && callerId.equals(read(entity, rule.ownerField()));
    }

    /** The value at {@code path}; null when a part of the path is null or the type has no such property. */
    private static Object read(Object entity, String path) {
        if (entity instanceof Document document) {
            return readDocument(document, path);
        }
        try {
            BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(entity);
            return wrapper.isReadableProperty(path) ? wrapper.getPropertyValue(path) : null;
        } catch (BeansException unreadable) {
            return null;
        }
    }

    /** The value at {@code path} in a raw document. */
    private static Object readDocument(Document document, String path) {
        Object current = document;
        for (String part : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(part);
        }
        return current;
    }
}
