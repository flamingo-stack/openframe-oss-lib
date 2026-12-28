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
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.CriteriaDefinition;
import org.springframework.data.mongodb.core.query.Query;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The customer filter of one {@link CustomerScoped} collection for one set of allowed organization ids: the Mongo
 * criteria for reads, updates, deletes and aggregations, and the check for a record about to be written.
 */
public final class CustomerScopeFilter {

    /** The key of the combining operator; the original query and the scope go side by side under it. */
    private static final String AND = "$and";

    /** The stage name of a pipeline's filter. */
    private static final String MATCH = "$match";

    /** The key under which an aggregation-pipeline update keeps its stages. */
    private static final String PIPELINE = "";

    /** Update operators that store the value they name. */
    private static final Set<String> ASSIGNING = Set.of("$set", "$setOnInsert");

    /** Update operators that add the values they name to a list. */
    private static final Set<String> ADDING = Set.of("$addToSet", "$push");

    /** Pipeline-update stages that assign the fields they name. */
    private static final Set<String> ASSIGNING_STAGES = Set.of("$set", "$addFields");

    /** A record whose customer could not be read; {@link #allows(Object)} never lets it through. */
    private static final Document UNREADABLE = new Document("__unreadable__", true);

    private final CustomerScoped rule;
    private final Set<String> allowed;

    /** The caller's user id for the {@link CustomerScoped#ownerField()} exception; null when there is none. */
    private final String callerId;

    /**
     * The {@link CustomerScoped#linkField()} keys linked to one of the allowed customers, looked up on first use, so
     * a check that only asks whether a filter applies costs no read of the link collection.
     */
    private final Supplier<Set<String>> linkedKeysLookup;

    /** {@link #linkedKeysLookup}'s answer once read; null before. */
    private Set<String> linkedKeys;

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
        this(rule, allowed, callerId, Set::of);
    }

    /**
     * @param rule       the collection's {@link CustomerScoped} declaration
     * @param allowed    the organization ids the caller may touch; empty matches no linked record
     * @param callerId   the caller's user id for the owner exception; null for none
     * @param linkedKeys the {@link CustomerScoped#linkField()} keys whose link records belong to an allowed customer,
     *                   read at most once and only when the rule names a link field; empty matches no record by its
     *                   key
     */
    public CustomerScopeFilter(CustomerScoped rule, Set<String> allowed, String callerId,
                               Supplier<Set<String>> linkedKeys) {
        this.rule = rule;
        this.allowed = Set.copyOf(allowed);
        this.callerId = callerId;
        this.linkedKeysLookup = linkedKeys;
    }

    /** Whether the rule lets a record in through a {@link CustomerScoped#linkField()} key. */
    public boolean hasLink() {
        return !rule.linkField().isEmpty() && !rule.many();
    }

    /** The linked keys in a stable order, read on first use. */
    private List<String> keys() {
        return linkedKeys().stream().sorted().toList();
    }

    private Set<String> linkedKeys() {
        if (linkedKeys == null) {
            Set<String> found = linkedKeysLookup.get();
            linkedKeys = found == null ? Set.of() : Set.copyOf(found);
        }
        return linkedKeys;
    }

    /** {@code own}, the criteria of the record's own customer field, widened by its link key where the rule has one. */
    private Document withLink(Document own) {
        if (!hasLink()) {
            return own;
        }
        Document linked = new Document(rule.linkField(), new Document("$in", keys()));
        return new Document("$or", List.of(own, linked));
    }

    /** The criteria a record of the collection must match to be inside the scope. */
    public Document criteria() {
        return withLink(ownCriteria());
    }

    /** {@link #criteria()} on the record's own customer field alone. */
    private Document ownCriteria() {
        String field = rule.field();
        List<String> ids = ids();
        if (rule.many() && rule.anyOf()) {
            return new Document(field, new Document("$in", ids));
        }
        if (rule.many()) {
            Document notOutside = new Document(field,
                    new Document("$not", new Document("$elemMatch", new Document("$nin", ids))));
            // $type array keeps out a missing field, an explicit null and a single id stored as a plain value
            Document namesOne = new Document(field, new Document("$type", "array").append("$ne", List.of()));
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
     * The criteria a record must match to be changed or removed: as {@link #criteria()}, except that a tenant default
     * of a {@link CustomerScoped#unlinkedReadOnly()} collection is never matched, so an update, upsert,
     * find-and-modify or delete cannot reach it.
     */
    public Document writeCriteria() {
        if (rule.unlinkedReadOnly() && !rule.unlinkedVisible() && !rule.many()) {
            return withLink(new Document(rule.field(), new Document("$in", ids())));
        }
        return criteria();
    }

    /** The allowed ids in a stable order, so the same scope always renders the same criteria. */
    private List<String> ids() {
        return allowed.stream().sorted().toList();
    }

    /**
     * {@code query} limited to the scope. A query already limited by this filter comes back as it is, so a query
     * object reused for a count and a find is not wrapped twice.
     */
    public Query apply(Query query) {
        return apply(query, criteria());
    }

    /** {@code query} limited to the records the caller may change or remove ({@link #writeCriteria()}). */
    public Query applyForWrite(Query query) {
        return apply(query, writeCriteria());
    }

    private static Query apply(Query query, Document scope) {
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
     * A copy of a query (fields, sort, paging, collation, hints) whose criteria are replaced by the scoped ones.
     * Criteria added later join them as one more part of an {@code $and}, so an added {@code $and}, {@code $or} or
     * condition on the customer field can only narrow the scope, never replace it.
     */
    private static final class ScopedQuery extends BasicQuery {

        private Document criteria;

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
            Document added = definition.getCriteriaObject();
            if (criteria.size() == 1 && criteria.get(AND) instanceof List<?> parts) {
                List<Object> joined = new ArrayList<>(parts);
                joined.add(added);
                criteria = new Document(AND, joined);
            } else {
                criteria = new Document(AND, List.of(criteria, added));
            }
            return this;
        }
    }

    /**
     * {@code aggregation} with the scope as its first stage, keeping its input type and options.
     * <p>
     * A pipeline that must start with its own stage ({@code $search}, {@code $searchMeta}, {@code $geoNear},
     * {@code $vectorSearch}) fails once the scope's {@code $match} is put before it. None exists today; one that is
     * added has to put the scope's criteria after that stage itself and read through a named
     * {@code CustomerScopeBypass}.
     */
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

    /**
     * Whether {@code update}, applied to a record inside the scope, keeps it inside: an update that stores a customer
     * outside the scope, adds one to a list of customers that must all be inside, or removes, renames or computes
     * the customer field is refused. An update that does not touch the field always passes.
     *
     * @param update the update document with its values already in their stored form (documents, lists, ids)
     */
    public boolean allowsUpdate(Document update) {
        if (update.get(PIPELINE) instanceof List<?> stages) {
            return stages.stream().allMatch(stage -> stage instanceof Document document && allowsStage(document));
        }
        if (update.keySet().stream().anyMatch(key -> !key.startsWith("$"))) {
            return allows(update);
        }
        for (Map.Entry<String, Object> operator : update.entrySet()) {
            if (!(operator.getValue() instanceof Map<?, ?> changes)) {
                continue;
            }
            for (Map.Entry<?, ?> change : changes.entrySet()) {
                if (!allowsChange(operator.getKey(), String.valueOf(change.getKey()), change.getValue())) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether one operator's change of {@code key} keeps the record inside the scope. */
    private boolean allowsChange(String operator, String key, Object value) {
        String field = rule.field();
        if (touchesLink(key)) {
            // the key may move only to another key inside the scope; removing or computing it is refused
            return ASSIGNING.contains(operator) && key.equals(rule.linkField()) && isLinkedKey(value);
        }
        if (!touches(key)) {
            return true;
        }
        if (ASSIGNING.contains(operator) && !key.startsWith(field + ".")) {
            return isReadable(key, value) && allows(probe(valueAt(key, value)));
        }
        if (ADDING.contains(operator) && key.equals(field) && rule.many()) {
            return rule.anyOf() || asIds(each(value)).stream().allMatch(this::isAllowed);
        }
        return false;
    }

    /** Whether a stage of a pipeline update leaves the customer field alone; any stage that may change it is refused. */
    private boolean allowsStage(Document stage) {
        for (Map.Entry<String, Object> entry : stage.entrySet()) {
            String name = entry.getKey();
            if (ASSIGNING_STAGES.contains(name) && entry.getValue() instanceof Map<?, ?> fields) {
                if (fields.keySet().stream().map(String::valueOf).anyMatch(this::touchesEither)) {
                    return false;
                }
            } else if ("$unset".equals(name)) {
                List<?> fields = entry.getValue() instanceof List<?> list ? list : List.of(entry.getValue());
                if (fields.stream().map(String::valueOf).anyMatch(this::touchesEither)) {
                    return false;
                }
            } else {
                return false;
            }
        }
        return true;
    }

    /**
     * The customer an upsert stores when it inserts, as a record to check with {@link #allows(Object)}: the value its
     * update assigns, else the equality its query names on the field (MongoDB builds the new record from both).
     *
     * @param query  the upsert's query, scoped or not
     * @param update the update document with its values in their stored form
     * @return null when neither names the field, so whether the upsert may insert cannot be told from them
     */
    public Document insertedRecord(Document query, Document update) {
        Document own = ownInsertedRecord(query, update);
        if (!hasLink() || own == UNREADABLE) {
            return own;
        }
        return withKey(own, insertedKey(query, update));
    }

    /** {@link #insertedRecord} on the record's own customer field alone. */
    private Document ownInsertedRecord(Document query, Document update) {
        String field = rule.field();
        for (Map.Entry<String, Object> operator : update.entrySet()) {
            if (!(operator.getValue() instanceof Map<?, ?> changes)) {
                continue;
            }
            for (Map.Entry<?, ?> change : changes.entrySet()) {
                String key = String.valueOf(change.getKey());
                if (!touches(key) || key.startsWith(field + ".")) {
                    continue;
                }
                if (ASSIGNING.contains(operator.getKey())) {
                    return isReadable(key, change.getValue()) ? probe(valueAt(key, change.getValue())) : UNREADABLE;
                }
                if (ADDING.contains(operator.getKey())) {
                    return probe(each(change.getValue()));
                }
            }
        }
        Equality equality = equalityOn(query, field);
        return equality == null ? null : probe(equality.value());
    }

    /**
     * The customer a query's equality on the field names, as a record to check with {@link #allows(Object)}; null when
     * the query names none (at its top or in an {@code $and} part).
     */
    public Document queriedRecord(Document query) {
        Equality equality = equalityOn(query, rule.field());
        Document own = equality == null ? null : probe(equality.value());
        if (!hasLink()) {
            return own;
        }
        return withKey(own, equalityOn(query, rule.linkField()));
    }

    /**
     * The link key an upsert stores when it inserts: the value its update assigns to the link field, else the
     * equality its query names on it; null when neither names it.
     */
    private Equality insertedKey(Document query, Document update) {
        String linkField = rule.linkField();
        for (Map.Entry<String, Object> operator : update.entrySet()) {
            if (ASSIGNING.contains(operator.getKey()) && operator.getValue() instanceof Map<?, ?> changes
                    && changes.containsKey(linkField)) {
                return new Equality(changes.get(linkField));
            }
        }
        return equalityOn(query, linkField);
    }

    /**
     * {@code own} with the link key added at the link field, as one record for {@link #allows(Object)}; {@code own}
     * itself when no key is named, and null when neither names anything.
     */
    private Document withKey(Document own, Equality key) {
        if (key == null) {
            return own;
        }
        Document record = own == null ? new Document() : own;
        put(record, rule.linkField(), key.value());
        return record;
    }

    /** An equality a query names on a field, whose value may be null. */
    private record Equality(Object value) {
    }

    /** The equality on {@code field} at the top of {@code query} or in one of its {@code $and} parts; null for none. */
    private static Equality equalityOn(Document query, String field) {
        if (query.containsKey(field)) {
            Object condition = query.get(field);
            if (!(condition instanceof Map<?, ?> map) || map.keySet().stream().noneMatch(key -> String.valueOf(key).startsWith("$"))) {
                return new Equality(condition);
            }
            if (map.containsKey("$eq")) {
                return new Equality(map.get("$eq"));
            }
        }
        if (query.get(AND) instanceof List<?> parts) {
            for (Object part : parts) {
                Equality found = part instanceof Document document ? equalityOn(document, field) : null;
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Whether an update key names the customer field, a field above it, or a part of it. */
    private boolean touches(String key) {
        return touches(key, rule.field());
    }

    /** Whether an update key names the link field, a field above it, or a part of it. */
    private boolean touchesLink(String key) {
        return hasLink() && touches(key, rule.linkField());
    }

    /** Whether an update key touches the customer field or the link field. */
    private boolean touchesEither(String key) {
        return touches(key) || touchesLink(key);
    }

    private static boolean touches(String key, String field) {
        return key.equals(field) || field.startsWith(key + ".") || key.startsWith(field + ".");
    }

    /** Whether {@code value} is a link key whose link records belong to one of the allowed customers. */
    private boolean isLinkedKey(Object value) {
        return value != null && linkedKeys().contains(value.toString());
    }

    /** Whether the customer field can be read from {@code value} assigned at {@code key}: a parent must be a document. */
    private boolean isReadable(String key, Object value) {
        return key.equals(rule.field()) || value == null || value instanceof Map<?, ?>;
    }

    /** The customer field's value inside {@code value}, assigned at {@code key} (the field itself or a parent). */
    private Object valueAt(String key, Object value) {
        String field = rule.field();
        if (key.equals(field)) {
            return value;
        }
        String below = field.substring(key.length() + 1);
        return value instanceof Map<?, ?> map ? readDocument(new Document(castMap(map)), below) : null;
    }

    /** A record holding only {@code value} at the customer field, for {@link #allows(Object)}. */
    private Document probe(Object value) {
        return probe(rule.field(), value);
    }

    /** A record holding only {@code value} at {@code path}. */
    private static Document probe(String path, Object value) {
        Document root = new Document();
        put(root, path, value);
        return root;
    }

    /** Stores {@code value} at {@code path} in {@code root}, adding the documents above it that are missing. */
    private static void put(Document root, String path, Object value) {
        Document current = root;
        String[] parts = path.split("\\.");
        for (int i = 0; i < parts.length - 1; i++) {
            Document next = current.get(parts[i]) instanceof Document existing ? existing : new Document();
            current.put(parts[i], next);
            current = next;
        }
        current.put(parts[parts.length - 1], value);
    }

    /** The values of an {@code $addToSet} / {@code $push}: one value or the list under {@code $each}. */
    private static List<?> each(Object value) {
        if (value instanceof Map<?, ?> map && map.get("$each") instanceof Collection<?> values) {
            return new ArrayList<>(values);
        }
        return Collections.singletonList(value);
    }

    /** The values as ids; a null stays null, so it is never taken for an allowed customer. */
    private static List<String> asIds(Collection<?> values) {
        return values.stream().map(value -> value == null ? null : value.toString()).toList();
    }

    private boolean isAllowed(String id) {
        return id != null && allowed.contains(id);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    /** Whether {@code entity}, about to be written, is inside the scope. */
    public boolean allows(Object entity) {
        if (entity == UNREADABLE) {
            return false;
        }
        if (hasLink()) {
            Object key = read(entity, rule.linkField());
            if (key != null) {
                // every customer the record would reach must be inside: its key's and, when it names one, its own
                return isLinkedKey(key) && isOwnInsideWhenNamed(entity);
            }
        }
        return allowsOwn(entity);
    }

    /** Whether the record's own customer is inside the scope, or the record names none. */
    private boolean isOwnInsideWhenNamed(Object entity) {
        return read(entity, rule.field()) == null || allowsOwn(entity);
    }

    /** {@link #allows(Object)} on the record's own customer field alone. */
    private boolean allowsOwn(Object entity) {
        Object value = read(entity, rule.field());
        if (rule.many()) {
            if (!(value instanceof Collection<?> ids) || ids.isEmpty()) {
                return false;
            }
            List<String> named = asIds(ids);
            return rule.anyOf() ? named.stream().anyMatch(this::isAllowed) : named.stream().allMatch(this::isAllowed);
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

    /**
     * Whether {@code entity} is a record without a customer of a collection that names an owner: such a record may be
     * handed on by its owner (reassigned or unassigned) while it stays without a customer.
     */
    public boolean isUnlinkedOwned(Object entity) {
        return hasOwnerException() && read(entity, rule.field()) == null;
    }

    /** Whether an update document replaces the record's fields (a versioned save) rather than naming operators. */
    public boolean isReplacement(Document update) {
        return !update.isEmpty() && update.keySet().stream().noneMatch(key -> key.startsWith("$"));
    }

    /** The criteria of a record without a customer. */
    public CriteriaDefinition unlinkedCriteria() {
        return Criteria.where(rule.field()).is(null);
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
