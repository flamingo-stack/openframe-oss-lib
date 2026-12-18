package com.openframe.data.mongo;

import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import com.openframe.data.service.TenantIdProvider;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.ExecutableFindOperation;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MongoConverter;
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
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The Mongo template of tenant-side services: adds the pod's {@code tenantId} to every query of a
 * {@link TenantScoped} collection and, when a {@link CustomerScopeProvider} limits the caller to some customers, the
 * customer filter to every read, update, delete and aggregation of a {@link CustomerScoped} collection, and refuses a
 * write of a record outside those customers (design doc #55, section 5).
 */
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

    private static class TenantScopedFindHandler<T> implements InvocationHandler {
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
            // Intercept matching(Query) to inject tenantId
            if ("matching".equals(method.getName()) && args != null && args.length == 1
                    && args[0] instanceof Query query) {
                if (TenantScoped.class.isAssignableFrom(domainType)
                        && !query.getQueryObject().containsKey("tenantId")) {
                    query.addCriteria(Criteria.where("tenantId").is(template.tenantId()));
                }
                return method.invoke(delegate, template.customerScope(query, domainType, null));
            }
            Object result = method.invoke(delegate, args);
            // Wrap as() and inCollection() results so matching() on them is also intercepted
            if (result != null && ("as".equals(method.getName()) || "inCollection".equals(method.getName()))) {
                result = Proxy.newProxyInstance(
                        result.getClass().getClassLoader(),
                        getInterfaces(result.getClass()),
                        new TenantScopedFindHandler<>(result, template, domainType)
                );
            }
            return result;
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

    /** The customer filter for this collection and caller, if both call for one. */
    private Optional<CustomerScopeFilter> customerFilter(Class<?> entityClass, String collectionName) {
        Optional<CustomerScoped> rule = customerCollections.ruleFor(entityClass, collectionName);
        if (rule.isEmpty()) {
            return Optional.empty();
        }
        return currentRestriction().map(allowed -> new CustomerScopeFilter(rule.get(), allowed, currentCallerId()));
    }

    /** The caller's customers; empty when the caller is not limited. */
    private Optional<Set<String>> currentRestriction() {
        CustomerScopeProvider provider = customerScopeProvider.get();
        return provider == null ? Optional.empty() : provider.restriction();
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
        if (!filter.get().allows(entity)) {
            throw customerScopeProvider.get().outsideScope(collectionName);
        }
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
        return super.updateFirst(scope(query, entityClass), update, entityClass);
    }

    @Override
    public UpdateResult updateFirst(Query query, UpdateDefinition update, Class<?> entityClass, String collectionName) {
        return super.updateFirst(scope(query, entityClass, collectionName), update, entityClass, collectionName);
    }

    @Override
    public UpdateResult updateMulti(Query query, UpdateDefinition update, Class<?> entityClass) {
        return super.updateMulti(scope(query, entityClass), update, entityClass);
    }

    @Override
    public UpdateResult updateMulti(Query query, UpdateDefinition update, Class<?> entityClass, String collectionName) {
        return super.updateMulti(scope(query, entityClass, collectionName), update, entityClass, collectionName);
    }

    @Override
    public UpdateResult upsert(Query query, UpdateDefinition update, Class<?> entityClass) {
        return super.upsert(scope(query, entityClass), update, entityClass);
    }

    @Override
    public UpdateResult upsert(Query query, UpdateDefinition update, Class<?> entityClass, String collectionName) {
        return super.upsert(scope(query, entityClass, collectionName), update, entityClass, collectionName);
    }

    @Override
    public DeleteResult remove(Query query, Class<?> entityClass) {
        return super.remove(scope(query, entityClass), entityClass);
    }

    @Override
    public DeleteResult remove(Query query, Class<?> entityClass, String collectionName) {
        return super.remove(scope(query, entityClass, collectionName), entityClass, collectionName);
    }

    @Override
    public <T> T findAndModify(Query query, UpdateDefinition update, FindAndModifyOptions options, Class<T> entityClass) {
        return super.findAndModify(scope(query, entityClass), update, options, entityClass);
    }

    @Override
    public <T> T findAndModify(Query query, UpdateDefinition update, FindAndModifyOptions options, Class<T> entityClass, String collectionName) {
        return super.findAndModify(scope(query, entityClass, collectionName), update, options, entityClass, collectionName);
    }

    @Override
    public <T> T findAndRemove(Query query, Class<T> entityClass) {
        return super.findAndRemove(scope(query, entityClass), entityClass);
    }

    @Override
    public <T> T findAndRemove(Query query, Class<T> entityClass, String collectionName) {
        return super.findAndRemove(scope(query, entityClass, collectionName), entityClass, collectionName);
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
        return super.updateFirst(customerScope(query, null, collectionName), update, collectionName);
    }

    @Override
    public UpdateResult updateMulti(Query query, UpdateDefinition update, String collectionName) {
        return super.updateMulti(customerScope(query, null, collectionName), update, collectionName);
    }

    @Override
    public UpdateResult upsert(Query query, UpdateDefinition update, String collectionName) {
        return super.upsert(customerScope(query, null, collectionName), update, collectionName);
    }

    @Override
    public DeleteResult remove(Query query, String collectionName) {
        return super.remove(customerScope(query, null, collectionName), collectionName);
    }

    @Override
    public <T> List<T> findAllAndRemove(Query query, Class<T> entityClass, String collectionName) {
        return super.findAllAndRemove(scope(query, entityClass, collectionName), entityClass, collectionName);
    }

    @Override
    public <T> T save(T objectToSave, String collectionName) {
        requireWritable(objectToSave, collectionName);
        return super.save(objectToSave, collectionName);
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

    // aggregate() adds no tenantId — callers must add the tenantId $match explicitly
}
