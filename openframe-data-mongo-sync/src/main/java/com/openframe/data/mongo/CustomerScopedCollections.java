package com.openframe.data.mongo;

import com.openframe.data.document.CustomerScoped;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.mapping.context.MappingContext;
import org.springframework.data.mongodb.core.mapping.MongoPersistentEntity;
import org.springframework.data.mongodb.core.mapping.MongoPersistentProperty;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which collections are {@link CustomerScoped}, looked up by entity type or, for a query that names only a
 * collection or reads into a projection, by collection name.
 */
final class CustomerScopedCollections {

    private final MappingContext<? extends MongoPersistentEntity<?>, MongoPersistentProperty> mappingContext;
    private final Map<Class<?>, Optional<CustomerScoped>> byType = new ConcurrentHashMap<>();
    private volatile Map<String, CustomerScoped> byCollection = Map.of();
    private volatile int knownEntities = -1;

    CustomerScopedCollections(MappingContext<? extends MongoPersistentEntity<?>, MongoPersistentProperty> context) {
        this.mappingContext = context;
    }

    /** The rule of {@code type}'s collection, or of {@code collection} when the type carries none. */
    Optional<CustomerScoped> ruleFor(Class<?> type, String collection) {
        Optional<CustomerScoped> declared = type == null ? Optional.empty() : ofType(type);
        if (declared.isPresent() || collection == null) {
            return declared;
        }
        return Optional.ofNullable(collections().get(collection));
    }

    private Optional<CustomerScoped> ofType(Class<?> type) {
        return byType.computeIfAbsent(type,
                key -> Optional.ofNullable(AnnotatedElementUtils.findMergedAnnotation(key, CustomerScoped.class)));
    }

    /** Collection name to rule, rebuilt when the mapping context has learnt new entities. */
    private Map<String, CustomerScoped> collections() {
        int size = mappingContext.getPersistentEntities().size();
        if (size != knownEntities) {
            Map<String, CustomerScoped> rules = new ConcurrentHashMap<>();
            for (MongoPersistentEntity<?> entity : mappingContext.getPersistentEntities()) {
                ofType(entity.getType()).ifPresent(rule -> rules.put(entity.getCollection(), rule));
            }
            byCollection = rules;
            knownEntities = size;
        }
        return byCollection;
    }
}
