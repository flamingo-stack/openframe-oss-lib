package com.openframe.data.mongo;

import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import com.openframe.data.service.TenantIdProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.ExecutableAggregationOperation;
import org.springframework.data.mongodb.core.ExecutableFindOperation;
import org.springframework.data.mongodb.core.ExecutableRemoveOperation;
import org.springframework.data.mongodb.core.ExecutableUpdateOperation;
import org.springframework.data.mongodb.core.FindAndReplaceOptions;
import org.springframework.data.mongodb.core.DocumentCallbackHandler;
import org.springframework.data.mongodb.core.mapping.MongoPersistentEntity;
import org.springframework.data.mongodb.core.query.NearQuery;
import org.springframework.data.domain.Window;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.mongodb.core.ReplaceOptions;
import org.springframework.data.util.Pair;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.query.BasicQuery;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.CriteriaDefinition;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;

import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperationContext;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.aggregation.TypedAggregation;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The Mongo template of tenant-side services: adds the pod's {@code tenantId} to every query of a
 * {@link TenantScoped} collection and, when a {@link CustomerScopeProvider} limits the caller to some customers, the
 * customer filter to every read, update, delete and aggregation of a {@link CustomerScoped} collection, and refuses a
 * write of a record outside those customers (design doc #55, section 5).
 */
@CustomerScopeBypass("the template that applies the customer filter: its raw calls are the overrides that scope them")
@Slf4j
public class TenantAwareMongoTemplate extends MongoTemplate {

    private final TenantIdProvider tenantIdProvider;

    /** The collections that carry a customer, read from the mapping context. */
    private final CustomerScopedCollections customerCollections;

    /** The caller's customers; looked up on every call, so a bean defined later is still found. */
    private Supplier<CustomerScopeProvider> customerScopeProvider = () -> CustomerScopeProvider.UNRESTRICTED;

    public TenantAwareMongoTemplate(MongoDatabaseFactory mongoDbFactory,
                                     MongoConverter mongoConverter,
                                     TenantIdProvider tenantIdProvider) {
        super(mongoDbFactory, mongoConverter);
        this.tenantIdProvider = tenantIdProvider;
        this.customerCollections = new CustomerScopedCollections(getConverter().getMappingContext());
    }

    /**
     * Where the caller's customers come from; without it no customer filter is applied.
     *
     * @param provider looked up on every call; may return null for no restriction
     */
    public void setCustomerScopeProvider(Supplier<CustomerScopeProvider> provider) {
        this.customerScopeProvider = provider;
    }

    /** Current pod's tenantId — use in composite keys and aggregation match stages. */
    public String tenantId() {
        return tenantIdProvider.getTenantId();
    }

    /** Call this from aggregation pipelines: mongoTemplate.tenantCriteria() */
    public Criteria tenantCriteria() {
        return Criteria.where("tenantId").is(tenantIdProvider.getTenantId());
    }

    /**
     * Override the fluent query entry point used by Spring Data MongoDB 4.x derived queries.
     * AbstractMongoQuery stores the result of operations.query(type) at construction time and
     * uses find.matching(query).all() for execution — bypassing find(Query, Class, String).
     * By wrapping the returned ExecutableFind, we ensure tenantId is injected into every query.
     */
    @Override
    @SuppressWarnings("unchecked")
    public <T> ExecutableFindOperation.ExecutableFind<T> query(Class<T> domainType) {
        ExecutableFindOperation.ExecutableFind<T> delegate = super.query(domainType);
        if (domainType == null || !(TenantScoped.class.isAssignableFrom(domainType)
                || customerCollections.ruleFor(domainType, null).isPresent())) {
            return delegate;
        }
        return (ExecutableFindOperation.ExecutableFind<T>) Proxy.newProxyInstance(
                delegate.getClass().getClassLoader(),
                getInterfaces(delegate.getClass()),
                new TenantScopedFindHandler<>(delegate, this, domainType)
        );
    }

    private static Class<?>[] getInterfaces(Class<?> clazz) {
        // Collect all interfaces the delegate implements for the proxy
        java.util.Set<Class<?>> interfaces = new java.util.LinkedHashSet<>();
        Class<?> current = clazz;
        while (current != null) {
            for (Class<?> iface : current.getInterfaces()) {
                interfaces.add(iface);
            }
            current = current.getSuperclass();
        }
        if (interfaces.isEmpty()) {
            interfaces.add(ExecutableFindOperation.ExecutableFind.class);
        }
        return interfaces.toArray(new Class[0]);
    }

    /**
     * Scopes a fluent find. {@code matching(Query)} gets the tenant and the customer filter, as before;
     * {@code matching(Criteria)} (a default method that would otherwise call the unwrapped delegate) and a terminal
     * call with no {@code matching} at all get the customer filter, and a geo {@code near} is refused, for a caller
     * limited to some customers. With no restriction those two paths run exactly as before.
     */
    private static class TenantScopedFindHandler<T> implements InvocationHandler {

        /** The calls that build the find instead of running it. */
        private static final Set<String> BUILDERS = Set.of("matching", "as", "inCollection", "distinct", "near");

        private final Object delegate;
        private final TenantAwareMongoTemplate template;
        private final Class<?> domainType;

        TenantScopedFindHandler(Object delegate, TenantAwareMongoTemplate template, Class<?> domainType) {
            this.delegate = delegate;
            this.template = template;
            this.domainType = domainType;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if ("matching".equals(name) && args != null && args.length == 1) {
                if (args[0] instanceof Query query) {
                    if (TenantScoped.class.isAssignableFrom(domainType)
                            && !query.getQueryObject().containsKey("tenantId")) {
                        query.addCriteria(Criteria.where("tenantId").is(template.tenantId()));
                    }
                    return method.invoke(delegate, template.customerScope(query, domainType, null));
                }
                if (args[0] instanceof CriteriaDefinition criteria && template.isLimited(domainType, null)) {
                    Method byQuery = method.getDeclaringClass().getMethod("matching", Query.class);
                    return byQuery.invoke(delegate, template.customerScope(Query.query(criteria), domainType, null));
                }
            }
            if ("near".equals(name) && template.isLimited(domainType, null)) {
                throw template.outsideScope(template.getCollectionName(domainType));
            }
            if (method.getDeclaringClass() != Object.class && !BUILDERS.contains(name)
                    && template.isLimited(domainType, null)) {
                Object scoped = ExecutableFindOperation.FindWithQuery.class.getMethod("matching", Query.class)
                        .invoke(delegate, template.customerScope(new Query(), domainType, null));
                return method.invoke(scoped, args);
            }
            Object result = method.invoke(delegate, args);
            // Wrap as() and inCollection() results so matching() on them is also intercepted
            if (result != null && ("as".equals(name) || "inCollection".equals(name))) {
                result = Proxy.newProxyInstance(
                        result.getClass().getClassLoader(),
                        getInterfaces(result.getClass()),
                        new TenantScopedFindHandler<>(result, template, domainType)
                );
            }
            return result;
        }
    }

    /**
     * Scopes a fluent remove for a caller limited to some customers: {@code matching} in either form and a terminal
     * call with no {@code matching} get the write filter, since {@code findAndRemove} runs past every overridable
     * method of the template.
     */
    private static final class ScopedRemoveHandler implements InvocationHandler {

        private final Object delegate;
        private final TenantAwareMongoTemplate template;
        private final Class<?> domainType;
        private final String collectionName;

        ScopedRemoveHandler(Object delegate, TenantAwareMongoTemplate template, Class<?> domainType,
                            String collectionName) {
            this.delegate = delegate;
            this.template = template;
            this.domainType = domainType;
            this.collectionName = collectionName;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if ("inCollection".equals(name) && args != null && args.length == 1) {
                Object next = method.invoke(delegate, args);
                return Proxy.newProxyInstance(method.getReturnType().getClassLoader(),
                        new Class<?>[]{method.getReturnType()},
                        new ScopedRemoveHandler(next, template, domainType, (String) args[0]));
            }
            if (method.getDeclaringClass() == Object.class || !template.isLimited(domainType, collectionName)) {
                return method.invoke(delegate, args);
            }
            Method byQuery = ExecutableRemoveOperation.RemoveWithQuery.class.getMethod("matching", Query.class);
            if ("matching".equals(name) && args != null && args.length == 1) {
                Query query = args[0] instanceof Query given ? given : Query.query((CriteriaDefinition) args[0]);
                return byQuery.invoke(delegate, template.writeScope(query, domainType, collectionName));
            }
            Object scoped = byQuery.invoke(delegate, template.writeScope(new Query(), domainType, collectionName));
            return method.invoke(scoped, args);
        }
    }

    /** {@code query} with the pod's tenant and, where the collection carries a customer, the caller's customers. */
    protected Query scope(Query query, Class<?> entityClass) {
        return customerScope(tenantScope(query, entityClass), entityClass, null);
    }

    /** {@link #scope(Query, Class)} for a call that names its collection, which may be a projection's source. */
    protected Query scope(Query query, Class<?> entityClass, String collectionName) {
        return customerScope(tenantScope(query, entityClass), entityClass, collectionName);
    }

    /** Adds the pod's {@code tenantId} to a query of a {@link TenantScoped} collection. */
    private Query tenantScope(Query query, Class<?> entityClass) {
        if (entityClass != null
                && TenantScoped.class.isAssignableFrom(entityClass)
                && !query.getQueryObject().containsKey("tenantId")) {
            query.addCriteria(Criteria.where("tenantId").is(tenantIdProvider.getTenantId()));
        }
        return query;
    }

    /**
     * {@code query} limited to the caller's customers when the collection carries a customer and the caller is
     * limited; otherwise {@code query} itself.
     */
    protected Query customerScope(Query query, Class<?> entityClass, String collectionName) {
        return customerFilter(entityClass, collectionName).map(filter -> filter.apply(query)).orElse(query);
    }

    /**
     * {@code query} with the pod's tenant and, for a caller limited to some customers, the records they may change
     * or remove: a tenant default of an {@link CustomerScoped#unlinkedReadOnly()} collection is left out.
     */
    protected Query writeScope(Query query, Class<?> entityClass, String collectionName) {
        Query tenant = tenantScope(query, entityClass);
        return customerFilter(entityClass, collectionName).map(filter -> filter.applyForWrite(tenant)).orElse(tenant);
    }

    /** Whether the collection carries a customer and the current caller is limited to some customers. */
    private boolean isLimited(Class<?> entityClass, String collectionName) {
        return customerFilter(entityClass, collectionName).isPresent();
    }

    /** The provider's refusal for {@code collection}. */
    private RuntimeException outsideScope(String collection) {
        return customerScopeProvider.get().outsideScope(collection);
    }

    /** The customer filter for this collection and caller, if both call for one. */
    private Optional<CustomerScopeFilter> customerFilter(Class<?> entityClass, String collectionName) {
        CustomerScopeProvider provider = customerScopeProvider.get();
        if (provider == null || provider == CustomerScopeProvider.UNRESTRICTED) {
            // no customer filter in this service or mode: no rule lookup either, so nothing changes off enforce
            return Optional.empty();
        }
        return customerCollections.ruleFor(entityClass, collectionName)
                .flatMap(rule -> callerFilter(rule, collectionOf(entityClass, collectionName)));
    }

    /** The filter of {@code rule} for the current caller; empty when the caller is not limited. */
    private Optional<CustomerScopeFilter> callerFilter(CustomerScoped rule, String collection) {
        return currentRestriction(collection).map(allowed -> filterFor(rule, allowed));
    }

    /** The filter of {@code rule} for {@code allowed}, whose link keys are read only when it is used. */
    private CustomerScopeFilter filterFor(CustomerScoped rule, Set<String> allowed) {
        return new CustomerScopeFilter(rule, allowed, currentCallerId(), () -> linkedKeys(rule, allowed));
    }

    /**
     * The {@link CustomerScoped#linkField()} keys of the link records that belong to one of {@code allowed}: one
     * distinct read of {@link CustomerScoped#linkCollection()}, limited to the pod's tenant and to the link
     * collection's own customer filter. Fails closed (no key) when the rule names no link or the link collection is
     * not a single-customer {@link CustomerScoped} collection without a link of its own.
     */
    private Set<String> linkedKeys(CustomerScoped rule, Set<String> allowed) {
        if (!needsLinkLookup(rule, allowed)) {
            return Set.of();
        }
        String linkCollection = rule.linkCollection();
        Optional<Class<?>> linkType = customerCollections.typeOf(linkCollection);
        Optional<CustomerScoped> linkRule = linkType
                .flatMap(type -> customerCollections.ruleFor(type, linkCollection))
                .filter(TenantAwareMongoTemplate::isSingleCustomerLinkRule);
        if (linkRule.isEmpty()) {
            log.error("Customer-scoped link collection {} is not a single-customer CustomerScoped collection; "
                    + "no record is let in through its keys", linkCollection);
            return Set.of();
        }
        Class<?> type = linkType.orElseThrow();
        Document ofAllowed = new CustomerScopeFilter(linkRule.orElseThrow(), allowed).criteria();
        List<String> keys = super.findDistinct(new BasicQuery(withTenant(ofAllowed, type)), rule.linkField(),
                linkCollection, type, String.class);
        return keys.stream().filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
    }

    /** Whether {@code rule} lets records in through a link and the caller has a customer to look the keys up for. */
    private static boolean needsLinkLookup(CustomerScoped rule, Set<String> allowed) {
        boolean namesLink = !rule.linkField().isEmpty() && !rule.linkCollection().isEmpty();
        return namesLink && !allowed.isEmpty();
    }

    /** Whether a link collection's rule is one customer per record and has no link of its own. */
    private static boolean isSingleCustomerLinkRule(CustomerScoped linkRule) {
        return !linkRule.many() && linkRule.linkField().isEmpty();
    }

    /** {@code criteria} limited to the pod's tenant when {@code type} is {@link TenantScoped}. */
    private Document withTenant(Document criteria, Class<?> type) {
        if (!TenantScoped.class.isAssignableFrom(type)) {
            return criteria;
        }
        Document tenant = new Document("tenantId", tenantIdProvider.getTenantId());
        return new Document("$and", List.of(tenant, criteria));
    }

    /** The collection a call names, or its entity's; null when neither tells. */
    private String collectionOf(Class<?> entityClass, String collectionName) {
        if (collectionName != null || entityClass == null) {
            return collectionName;
        }
        try {
            return getCollectionName(entityClass);
        } catch (RuntimeException notAnEntity) {
            return null;
        }
    }

    /**
     * Whether the current caller is limited to some customers, for a repository that must leave a collection without
     * a customer (a join, a count over assignments) out of a scoped answer.
     */
    public boolean limitsCustomers() {
        return currentRestriction(null).isPresent();
    }

    /** The caller's customers for a call on {@code collection}; empty when the caller is not limited. */
    private Optional<Set<String>> currentRestriction(String collection) {
        CustomerScopeProvider provider = customerScopeProvider.get();
        return provider == null ? Optional.empty() : provider.restriction(collection);
    }

    /** The caller's user id, for the owner exception of {@link CustomerScoped#ownerField()}; null when unknown. */
    private String currentCallerId() {
        CustomerScopeProvider provider = customerScopeProvider.get();
        return provider == null ? null : provider.callerId().orElse(null);
    }

    /** Refuses to write {@code entity} when it belongs to a customer outside the caller's scope. */
    private void requireWritable(Object entity, String collectionName) {
        if (entity == null) {
            return;
        }
        Optional<CustomerScopeFilter> filter = customerFilter(entity.getClass(), collectionName);
        if (filter.isEmpty()) {
            return;
        }
        filter.get().fillEmptyWithScope(entity);
        if (!filter.get().allows(writtenForm(filter.get(), entity))) {
            throw customerScopeProvider.get().outsideScope(collectionName);
        }
    }

    /**
     * What a write check reads from {@code entity}: for a rule with a {@link CustomerScoped#linkField()}, the record as
     * it is stored, so a customer field that is filled at read time and never stored ({@code @Transient}) is not taken
     * for a customer the record names; otherwise the entity itself, as before.
     */
    Object writtenForm(CustomerScopeFilter filter, Object entity) {
        if (!filter.hasLink() || entity instanceof Document) {
            return entity;
        }
        Document stored = new Document();
        getConverter().write(entity, stored);
        return stored;
    }

    private void requireWritable(Collection<?> entities, String collectionName) {
        entities.forEach(entity -> requireWritable(entity, collectionName));
    }

    private String collectionOf(Object entity) {
        return getCollectionName(entity.getClass());
    }

    @Override
    public <T> List<T> find(Query query, Class<T> entityClass) {
        return super.find(scope(query, entityClass), entityClass);
    }

    @Override
    public <T> List<T> find(Query query, Class<T> entityClass, String collectionName) {
        return super.find(scope(query, entityClass, collectionName), entityClass, collectionName);
    }

    @Override
    public <T> T findOne(Query query, Class<T> entityClass) {
        return super.findOne(scope(query, entityClass), entityClass);
    }

    @Override
    public <T> T findOne(Query query, Class<T> entityClass, String collectionName) {
        return super.findOne(scope(query, entityClass, collectionName), entityClass, collectionName);
    }

    @Override
    public long count(Query query, Class<?> entityClass) {
        return super.count(scope(query, entityClass), entityClass);
    }

    @Override
    public long count(Query query, Class<?> entityClass, String collectionName) {
        return super.count(scope(query, entityClass, collectionName), entityClass, collectionName);
    }

    @Override
    public boolean exists(Query query, Class<?> entityClass) {
        return super.exists(scope(query, entityClass), entityClass);
    }

    @Override
    public boolean exists(Query query, Class<?> entityClass, String collectionName) {
        return super.exists(scope(query, entityClass, collectionName), entityClass, collectionName);
    }

    @Override
    public <T> Stream<T> stream(Query query, Class<T> entityClass) {
        return super.stream(scope(query, entityClass), entityClass);
    }

    @Override
    public <T> Stream<T> stream(Query query, Class<T> entityClass, String collectionName) {
        return super.stream(scope(query, entityClass, collectionName), entityClass, collectionName);
    }

    @Override
    public UpdateResult updateFirst(Query query, UpdateDefinition update, Class<?> entityClass) {
        return super.updateFirst(writeScope(query, entityClass, null), update, entityClass);
    }

    @Override
    public UpdateResult updateFirst(Query query, UpdateDefinition update, Class<?> entityClass, String collectionName) {
        return super.updateFirst(writeScope(query, entityClass, collectionName), update, entityClass, collectionName);
    }

    @Override
    public UpdateResult updateMulti(Query query, UpdateDefinition update, Class<?> entityClass) {
        return super.updateMulti(writeScope(query, entityClass, null), update, entityClass);
    }

    @Override
    public UpdateResult updateMulti(Query query, UpdateDefinition update, Class<?> entityClass, String collectionName) {
        return super.updateMulti(writeScope(query, entityClass, collectionName), update, entityClass, collectionName);
    }

    @Override
    public UpdateResult upsert(Query query, UpdateDefinition update, Class<?> entityClass) {
        return super.upsert(tenantScope(query, entityClass), update, entityClass);
    }

    @Override
    public UpdateResult upsert(Query query, UpdateDefinition update, Class<?> entityClass, String collectionName) {
        return super.upsert(tenantScope(query, entityClass), update, entityClass, collectionName);
    }

    @Override
    public DeleteResult remove(Query query, Class<?> entityClass) {
        return super.remove(writeScope(query, entityClass, null), entityClass);
    }

    @Override
    public DeleteResult remove(Query query, Class<?> entityClass, String collectionName) {
        return super.remove(writeScope(query, entityClass, collectionName), entityClass, collectionName);
    }

    @Override
    public <T> T findAndModify(Query query, UpdateDefinition update, FindAndModifyOptions options, Class<T> entityClass) {
        return findAndModify(query, update, options, entityClass, getCollectionName(entityClass));
    }

    /** Every findAndModify overload ends here: the write filter, the update check and, for an upsert, the insert check. */
    @Override
    public <T> T findAndModify(Query query, UpdateDefinition update, FindAndModifyOptions options, Class<T> entityClass, String collectionName) {
        Query scoped = scopedUpdate(tenantScope(query, entityClass), update, options != null && options.isUpsert(),
                entityClass, collectionName);
        return super.findAndModify(scoped, update, options, entityClass, collectionName);
    }

    @Override
    public <T> T findAndRemove(Query query, Class<T> entityClass) {
        return super.findAndRemove(writeScope(query, entityClass, null), entityClass);
    }

    @Override
    public <T> T findAndRemove(Query query, Class<T> entityClass, String collectionName) {
        return super.findAndRemove(writeScope(query, entityClass, collectionName), entityClass, collectionName);
    }

    /** A replacement must stay inside the caller's customers and may only replace a record they may change. */
    @Override
    public <S, T> T findAndReplace(Query query, S replacement, FindAndReplaceOptions options, Class<S> entityType,
                                   String collectionName, Class<T> resultType) {
        requireWritable(replacement, collectionName);
        return super.findAndReplace(writeScope(query, entityType, collectionName), replacement, options, entityType,
                collectionName, resultType);
    }

    /** As {@link #findAndReplace}; the fluent {@code replaceWith(...).replaceFirst()} ends here too. */
    @Override
    protected <S, T> UpdateResult replace(Query query, Class<S> entityType, T replacement, ReplaceOptions options,
                                          String collectionName) {
        requireWritable(replacement, collectionName);
        return super.replace(writeScope(query, entityType, collectionName), entityType, replacement, options,
                collectionName);
    }

    /**
     * Every update ends here (the template's overloads, the fluent update, a versioned save): for a caller limited
     * to some customers, the query matches only records they may change, the update may not move a record to a
     * customer outside their scope, and an upsert may not insert one there.
     */
    @Override
    protected UpdateResult doUpdate(String collectionName, Query query, UpdateDefinition update, Class<?> entityClass,
                                    boolean upsert, boolean multi) {
        Query scoped = scopedUpdate(query, update, upsert, entityClass, collectionName);
        return super.doUpdate(collectionName, scoped, update, entityClass, upsert, multi);
    }

    /**
     * Every delete ends here, {@code remove(entity)} included (it builds its own by-id query): for a caller limited
     * to some customers it removes only records they may change.
     */
    @Override
    protected <T> DeleteResult doRemove(String collectionName, Query query, Class<T> entityClass, boolean multi) {
        Optional<CustomerScopeFilter> filter = customerFilter(entityClass, collectionName);
        Query scoped = filter.map(customer -> customer.applyForWrite(query)).orElse(query);
        return super.doRemove(collectionName, scoped, entityClass, multi);
    }

    /** The fluent remove: its {@code findAndRemove} reaches the collection without passing any other override. */
    @Override
    @SuppressWarnings("unchecked")
    public <T> ExecutableRemoveOperation.ExecutableRemove<T> remove(Class<T> domainType) {
        ExecutableRemoveOperation.ExecutableRemove<T> delegate = super.remove(domainType);
        if (domainType == null || customerCollections.ruleFor(domainType, null).isEmpty()) {
            return delegate;
        }
        return (ExecutableRemoveOperation.ExecutableRemove<T>) Proxy.newProxyInstance(
                ExecutableRemoveOperation.class.getClassLoader(),
                new Class<?>[]{ExecutableRemoveOperation.ExecutableRemove.class},
                new ScopedRemoveHandler(delegate, this, domainType, null));
    }

    /**
     * The fluent update: its plain updates and replaces end in {@link #doUpdate} and {@link #replace}, which scope
     * them; its find-and-modify and find-and-replace run past every overridable method, so a caller limited to some
     * customers is refused them (no code uses them; the template's own {@code findAndModify} is scoped).
     */
    @Override
    @SuppressWarnings("unchecked")
    public <T> ExecutableUpdateOperation.ExecutableUpdate<T> update(Class<T> domainType) {
        ExecutableUpdateOperation.ExecutableUpdate<T> delegate = super.update(domainType);
        if (domainType == null || customerCollections.ruleFor(domainType, null).isEmpty()) {
            return delegate;
        }
        return (ExecutableUpdateOperation.ExecutableUpdate<T>) Proxy.newProxyInstance(
                ExecutableUpdateOperation.class.getClassLoader(),
                new Class<?>[]{ExecutableUpdateOperation.ExecutableUpdate.class},
                new ScopedUpdateHandler(delegate, this, domainType, null));
    }

    /**
     * The query an update runs with, for a caller limited to some customers: it matches only records they may change.
     * Refuses an update that would take a record out of their customers ({@code $set} of another customer, a list of
     * customers grown outside the scope, the field removed or renamed) and an upsert that would insert a record
     * outside them. An upsert whose query names the customer keeps that query as it is (the named customer already
     * keeps the match inside the scope, and MongoDB cannot insert when the field is matched twice); one whose customer
     * cannot be told from its query or update may only update a record already inside the scope. With no restriction
     * the query comes back unchanged.
     */
    private Query scopedUpdate(Query query, UpdateDefinition update, boolean upsert, Class<?> entityClass,
                               String collectionName) {
        Optional<CustomerScopeFilter> found = customerFilter(entityClass, collectionName);
        if (found.isEmpty()) {
            return query;
        }
        CustomerScopeFilter filter = found.get();
        Document changes = storedForm(update.getUpdateObject());
        if (!filter.allowsUpdate(changes)) {
            if (upsert || !filter.isReplacement(changes) || !filter.isUnlinkedOwned(changes)) {
                throw outsideScope(collectionName);
            }
            // a versioned save handing on an owner's record without a customer: only such a stored record matches
            return filter.applyForWrite(query).addCriteria(filter.unlinkedCriteria());
        }
        if (!upsert) {
            return filter.applyForWrite(query);
        }
        Document queried = filter.queriedRecord(query.getQueryObject());
        if (queried != null) {
            if (!filter.allows(queried)) {
                throw outsideScope(collectionName);
            }
            return query;
        }
        Query scoped = filter.applyForWrite(query);
        Document inserted = filter.insertedRecord(query.getQueryObject(), changes);
        boolean insertAllowed = inserted != null
                ? filter.allows(inserted)
                : existsUnscoped(scoped, entityClass, collectionName);
        if (!insertAllowed) {
            throw outsideScope(collectionName);
        }
        return scoped;
    }

    /**
     * {@code update} with its values converted as they are stored (an embedded object becomes a document), so the
     * customer field can be read from them.
     */
    private Document storedForm(Document update) {
        Document stored = new Document();
        update.forEach((operator, changes) -> {
            if (changes instanceof Map<?, ?> fields) {
                Document converted = new Document();
                fields.forEach((field, value) -> converted.put(String.valueOf(field), toStored(value)));
                stored.put(operator, converted);
            } else {
                stored.put(operator, toStored(changes));
            }
        });
        return stored;
    }

    private Object toStored(Object value) {
        try {
            return value == null ? null : getConverter().convertToMongoType(value);
        } catch (RuntimeException notConvertible) {
            return value;
        }
    }

    /** {@code exists} past the overrides, for a query that already carries the filter it needs. */
    private boolean existsUnscoped(Query query, Class<?> entityClass, String collectionName) {
        return entityClass == null ? super.exists(query, collectionName)
                : super.exists(query, entityClass, collectionName);
    }

    /**
     * The other findDistinct overloads delegate here, and distinct runs against the
     * collection directly rather than through find(), so it needs its own scoping.
     */
    @Override
    public <T> List<T> findDistinct(Query query, String field, String collectionName,
                                    Class<?> entityClass, Class<T> resultClass) {
        return super.findDistinct(scope(query, entityClass, collectionName), field, collectionName, entityClass,
                resultClass);
    }
    @Override
    public <T> T findById(Object id, Class<T> entityClass) {
        return findById(id, entityClass, getCollectionName(entityClass));
    }

    /** A by-id read of a customer's record outside the caller's scope finds nothing, as for any other query. */
    @Override
    public <T> T findById(Object id, Class<T> entityClass, String collectionName) {
        if (customerFilter(entityClass, collectionName).isEmpty()) {
            return super.findById(id, entityClass, collectionName);
        }
        return findOne(new Query(Criteria.where("_id").is(id)), entityClass, collectionName);
    }

    @Override
    public <T> List<T> findAll(Class<T> entityClass) {
        return findAll(entityClass, getCollectionName(entityClass));
    }

    /** Runs as a find, so the customer filter applies (the plain findAll bypasses every query hook). */
    @Override
    public <T> List<T> findAll(Class<T> entityClass, String collectionName) {
        if (customerFilter(entityClass, collectionName).isEmpty()) {
            return super.findAll(entityClass, collectionName);
        }
        return find(new Query(), entityClass, collectionName);
    }

    @Override
    public long count(Query query, String collectionName) {
        return super.count(customerScope(query, null, collectionName), collectionName);
    }

    @Override
    public UpdateResult updateFirst(Query query, UpdateDefinition update, String collectionName) {
        return super.updateFirst(writeScope(query, null, collectionName), update, collectionName);
    }

    @Override
    public UpdateResult updateMulti(Query query, UpdateDefinition update, String collectionName) {
        return super.updateMulti(writeScope(query, null, collectionName), update, collectionName);
    }

    @Override
    public UpdateResult upsert(Query query, UpdateDefinition update, String collectionName) {
        return super.upsert(query, update, collectionName);
    }

    @Override
    public DeleteResult remove(Query query, String collectionName) {
        return super.remove(writeScope(query, null, collectionName), collectionName);
    }

    @Override
    public <T> List<T> findAllAndRemove(Query query, Class<T> entityClass, String collectionName) {
        return super.findAllAndRemove(writeScope(query, entityClass, collectionName), entityClass, collectionName);
    }

    /** Reads as a count of the caller's records when they are limited; the estimate would count every customer's. */
    @Override
    public long estimatedCount(String collectionName) {
        if (isLimited(null, collectionName)) {
            return count(new Query(), collectionName);
        }
        return super.estimatedCount(collectionName);
    }

    @Override
    public long exactCount(Query query, Class<?> entityClass, String collectionName) {
        return super.exactCount(scope(query, entityClass, collectionName), entityClass, collectionName);
    }

    @Override
    public <T> Window<T> scroll(Query query, Class<T> entityType, String collectionName) {
        return super.scroll(scope(query, entityType, collectionName), entityType, collectionName);
    }

    @Override
    public void executeQuery(Query query, String collectionName, DocumentCallbackHandler handler) {
        super.executeQuery(customerScope(query, null, collectionName), collectionName, handler);
    }

    /** A geo query keeps its own filter, out of the customer filter's reach: refused for a limited caller. */
    @Override
    public <T> GeoResults<T> geoNear(NearQuery near, Class<?> domainType, String collectionName, Class<T> returnType) {
        if (isLimited(domainType, collectionName)) {
            throw outsideScope(collectionName);
        }
        return super.geoNear(near, domainType, collectionName, returnType);
    }

    /**
     * Besides checking the new state, a save by id of a caller limited to some customers may not replace a stored
     * record they may not change (another customer's, or a tenant default): the replace would match by id alone.
     * One exception to the new-state check: where the collection names an owner ({@link CustomerScoped#ownerField()}),
     * the owner of a stored record without a customer may hand it on (a ticket reassigned or unassigned, say) as long
     * as it stays without a customer.
     */
    @Override
    public <T> T save(T objectToSave, String collectionName) {
        requireSavable(objectToSave, collectionName);
        return super.save(objectToSave, collectionName);
    }

    /** Refuses a save that writes outside the caller's customers or replaces a record they may not change. */
    private void requireSavable(Object entity, String collectionName) {
        Optional<CustomerScopeFilter> found = entity == null ? Optional.empty()
                : customerFilter(entity.getClass(), collectionName);
        if (found.isEmpty()) {
            return;
        }
        CustomerScopeFilter filter = found.get();
        filter.fillEmptyWithScope(entity);
        Object id = idOf(entity);
        Class<?> type = entity.getClass();
        boolean stored = id != null && existsUnscoped(byId(id), type, collectionName);
        if (stored && !existsUnscoped(filter.applyForWrite(byId(id)), type, collectionName)) {
            throw outsideScope(collectionName);
        }
        if (filter.allows(writtenForm(filter, entity))) {
            return;
        }
        boolean ownUnlinkedHandedOn = stored && filter.isUnlinkedOwned(entity)
                && existsUnscoped(filter.applyForWrite(byId(id)).addCriteria(filter.unlinkedCriteria()), type,
                collectionName);
        if (!ownUnlinkedHandedOn) {
            throw outsideScope(collectionName);
        }
    }

    private static Query byId(Object id) {
        return Query.query(Criteria.where("_id").is(id));
    }

    /** The id of an entity or raw document about to be saved; null for a new one without an id. */
    private Object idOf(Object entity) {
        if (entity instanceof Document document) {
            return document.get("_id");
        }
        MongoPersistentEntity<?> persistent = getConverter().getMappingContext().getPersistentEntity(entity.getClass());
        return persistent == null ? null : persistent.getIdentifierAccessor(entity).getIdentifier();
    }

    @Override
    public <T> T insert(T objectToSave, String collectionName) {
        requireWritable(objectToSave, collectionName);
        return super.insert(objectToSave, collectionName);
    }

    @Override
    public <T> Collection<T> insert(Collection<? extends T> batchToSave, Class<?> entityClass) {
        requireWritable(batchToSave, getCollectionName(entityClass));
        return super.insert(batchToSave, entityClass);
    }

    @Override
    public <T> Collection<T> insert(Collection<? extends T> batchToSave, String collectionName) {
        requireWritable(batchToSave, collectionName);
        return super.insert(batchToSave, collectionName);
    }

    @Override
    public <T> Collection<T> insertAll(Collection<? extends T> objectsToSave) {
        objectsToSave.forEach(entity -> requireWritable(entity, collectionOf(entity)));
        return super.insertAll(objectsToSave);
    }

    /**
     * Tenant scoping of an aggregation stays the caller's job (see below), but the customer filter is put first in
     * the pipeline, so counts, facets and statistics are computed inside the caller's customers. This overload and
     * the protected one below are where every aggregation of the template ends.
     */
    @Override
    public <O> AggregationResults<O> aggregate(Aggregation aggregation, String collectionName, Class<O> outputType) {
        return super.aggregate(customerScope(aggregation, collectionName), collectionName, outputType);
    }

    @Override
    protected <O> AggregationResults<O> aggregate(Aggregation aggregation, String collectionName, Class<O> outputType,
                                                  AggregationOperationContext context) {
        return super.aggregate(customerScope(aggregation, collectionName), collectionName, outputType, context);
    }

    /** {@code aggregation} with the caller's customers as its first stage when the collection carries a customer. */
    private Aggregation customerScope(Aggregation aggregation, String collectionName) {
        Class<?> inputType = aggregation instanceof TypedAggregation<?> typed ? typed.getInputType() : null;
        return customerFilter(inputType, collectionName)
                .map(filter -> filter.apply(aggregation))
                .orElse(aggregation);
    }

    @Override
    protected <O> Stream<O> aggregateStream(Aggregation aggregation, String collectionName, Class<O> outputType,
                                            AggregationOperationContext context) {
        return super.aggregateStream(customerScope(aggregation, collectionName), collectionName, outputType, context);
    }

    /**
     * A bulk on a customer-linked collection, for a caller limited to some customers: every query in it carries the
     * customer filter and every record it inserts or replaces must be inside the caller's customers.
     */
    @Override
    public BulkOperations bulkOps(BulkOperations.BulkMode mode, String collectionName) {
        return scopedBulk(super.bulkOps(mode, collectionName), null, collectionName);
    }

    @Override
    public BulkOperations bulkOps(BulkOperations.BulkMode mode, Class<?> entityType) {
        return scopedBulk(super.bulkOps(mode, entityType), entityType, getCollectionName(entityType));
    }

    @Override
    public BulkOperations bulkOps(BulkOperations.BulkMode mode, Class<?> entityType, String collectionName) {
        return scopedBulk(super.bulkOps(mode, entityType, collectionName), entityType, collectionName);
    }

    /**
     * The raw driver collection cannot carry the customer filter, so a caller limited to some customers is refused
     * it on a customer-linked collection; system work and callers with every customer get it as before.
     */
    @Override
    public MongoCollection<Document> getCollection(String collectionName) {
        if (customerFilter(null, collectionName).isPresent()) {
            throw customerScopeProvider.get().outsideScope(collectionName);
        }
        return super.getCollection(collectionName);
    }

    /** The fluent aggregation: its pipeline gets the customer filter as its first stage, as {@code aggregate} does. */
    @Override
    @SuppressWarnings("unchecked")
    public <T> ExecutableAggregationOperation.ExecutableAggregation<T> aggregateAndReturn(Class<T> domainType) {
        ExecutableAggregationOperation.ExecutableAggregation<T> delegate = super.aggregateAndReturn(domainType);
        return (ExecutableAggregationOperation.ExecutableAggregation<T>) Proxy.newProxyInstance(
                delegate.getClass().getClassLoader(), getInterfaces(delegate.getClass()),
                new ScopedAggregationHandler(delegate, this, domainType, null));
    }

    private BulkOperations scopedBulk(BulkOperations delegate, Class<?> entityType, String collectionName) {
        if (Proxy.isProxyClass(delegate.getClass())
                && Proxy.getInvocationHandler(delegate) instanceof ScopedBulkHandler) {
            return delegate;
        }
        Optional<CustomerScopeFilter> filter = customerFilter(entityType, collectionName);
        if (filter.isEmpty()) {
            return delegate;
        }
        return (BulkOperations) Proxy.newProxyInstance(BulkOperations.class.getClassLoader(),
                new Class<?>[]{BulkOperations.class},
                new ScopedBulkHandler(delegate, filter.get(), this, entityType, collectionName));
    }

    /** Puts the customer filter on every query of a bulk and checks every record it writes. */
    private static final class ScopedBulkHandler implements InvocationHandler {
        private final BulkOperations delegate;
        private final CustomerScopeFilter filter;
        private final TenantAwareMongoTemplate template;
        private final Class<?> entityType;
        private final String collectionName;

        ScopedBulkHandler(BulkOperations delegate, CustomerScopeFilter filter, TenantAwareMongoTemplate template,
                          Class<?> entityType, String collectionName) {
            this.delegate = delegate;
            this.filter = filter;
            this.template = template;
            this.entityType = entityType;
            this.collectionName = collectionName;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            Object[] scoped = args == null ? null : args.clone();
            String name = method.getName();
            if (scoped != null && scoped.length > 0) {
                if ("insert".equals(name)) {
                    requireWritable(scoped[0]);
                } else if ("replaceOne".equals(name)) {
                    scoped[0] = scopeQueries(scoped[0]);
                    requireWritable(scoped[1]);
                } else if (isUpdate(scoped)) {
                    scopeUpdates(scoped, "upsert".equals(name));
                } else {
                    scoped[0] = scopeQueries(scoped[0]);
                }
            }
            Object result = method.invoke(delegate, scoped);
            return result == delegate ? proxy : result;
        }

        /** Whether a bulk call's arguments are {@code (query, update)} or a list of such pairs. */
        private static boolean isUpdate(Object[] args) {
            if (args.length == 2 && args[0] instanceof Query && args[1] instanceof UpdateDefinition) {
                return true;
            }
            return args[0] instanceof List<?> items && !items.isEmpty()
                    && items.stream().allMatch(item -> item instanceof Pair<?, ?> pair
                    && pair.getFirst() instanceof Query && pair.getSecond() instanceof UpdateDefinition);
        }

        /** Scopes and checks each update of a bulk call, as the template does for a single one. */
        private void scopeUpdates(Object[] args, boolean upsert) {
            if (args[0] instanceof Query query) {
                args[0] = template.scopedUpdate(query, (UpdateDefinition) args[1], upsert, entityType, collectionName);
                return;
            }
            List<Object> scoped = new ArrayList<>();
            for (Object item : (List<?>) args[0]) {
                Pair<?, ?> pair = (Pair<?, ?>) item;
                UpdateDefinition update = (UpdateDefinition) pair.getSecond();
                scoped.add(Pair.of(template.scopedUpdate((Query) pair.getFirst(), update, upsert, entityType,
                        collectionName), update));
            }
            args[0] = scoped;
        }

        /** A query, a (query, update) pair or a list of either, with the write filter on every query. */
        private Object scopeQueries(Object arg) {
            if (arg instanceof Query query) {
                return filter.applyForWrite(query);
            }
            if (arg instanceof Pair<?, ?> pair && pair.getFirst() instanceof Query query) {
                return Pair.of(filter.applyForWrite(query), pair.getSecond());
            }
            if (arg instanceof List<?> items) {
                List<Object> scoped = new ArrayList<>(items.size());
                items.forEach(item -> scoped.add(scopeQueries(item)));
                return scoped;
            }
            return arg;
        }

        /** Refuses a record, or any record of a list, outside the caller's customers. */
        private void requireWritable(Object records) {
            List<?> items = records instanceof List<?> list ? list : List.of(records);
            for (Object item : items) {
                filter.fillEmptyWithScope(item);
                if (!filter.allows(template.writtenForm(filter, item))) {
                    throw template.customerScopeProvider.get().outsideScope(collectionName);
                }
            }
        }
    }

    /** Follows a fluent update through its steps and refuses its unscoped find-and-modify terminals to a limited caller. */
    private static final class ScopedUpdateHandler implements InvocationHandler {

        /** The terminals that reach the collection without passing {@code doUpdate} or {@code replace}. */
        private static final Set<String> UNSCOPED_TERMINALS = Set.of("findAndModify", "findAndModifyValue",
                "findAndReplace", "findAndReplaceValue");

        private final Object delegate;
        private final TenantAwareMongoTemplate template;
        private final Class<?> domainType;
        private final String collectionName;

        ScopedUpdateHandler(Object delegate, TenantAwareMongoTemplate template, Class<?> domainType,
                            String collectionName) {
            this.delegate = delegate;
            this.template = template;
            this.domainType = domainType;
            this.collectionName = collectionName;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if (UNSCOPED_TERMINALS.contains(name) && template.isLimited(domainType, collectionName)) {
                throw template.outsideScope(collectionName != null ? collectionName
                        : template.getCollectionName(domainType));
            }
            Object result = method.invoke(delegate, args);
            Class<?> step = method.getReturnType();
            if (result == null || !step.isInterface()
                    || !step.getName().startsWith(ExecutableUpdateOperation.class.getName())) {
                return result;
            }
            String collection = "inCollection".equals(name) ? (String) args[0] : collectionName;
            return Proxy.newProxyInstance(step.getClassLoader(), new Class<?>[]{step},
                    new ScopedUpdateHandler(result, template, domainType, collection));
        }
    }

    /** Remembers the collection of a fluent aggregation and scopes its pipeline when it is set. */
    private static final class ScopedAggregationHandler implements InvocationHandler {
        private final Object delegate;
        private final TenantAwareMongoTemplate template;
        private final Class<?> domainType;
        private final String collectionName;

        ScopedAggregationHandler(Object delegate, TenantAwareMongoTemplate template, Class<?> domainType,
                                 String collectionName) {
            this.delegate = delegate;
            this.template = template;
            this.domainType = domainType;
            this.collectionName = collectionName;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if ("inCollection".equals(method.getName()) && args != null && args.length == 1) {
                Object next = method.invoke(delegate, args);
                return Proxy.newProxyInstance(next.getClass().getClassLoader(), getInterfaces(next.getClass()),
                        new ScopedAggregationHandler(next, template, domainType, (String) args[0]));
            }
            if ("by".equals(method.getName()) && args != null && args.length == 1
                    && args[0] instanceof Aggregation aggregation) {
                return method.invoke(delegate, template.customerScope(aggregation, collectionOf(aggregation)));
            }
            return method.invoke(delegate, args);
        }

        /** The collection the aggregation reads: the one named, the typed input's, or the result type's if mapped. */
        private String collectionOf(Aggregation aggregation) {
            if (collectionName != null) {
                return collectionName;
            }
            if (aggregation instanceof TypedAggregation<?> typed) {
                return template.getCollectionName(typed.getInputType());
            }
            try {
                return template.getCollectionName(domainType);
            } catch (RuntimeException notAnEntity) {
                return null;
            }
        }
    }

    // aggregate() adds no tenantId — callers must add the tenantId $match explicitly
}
