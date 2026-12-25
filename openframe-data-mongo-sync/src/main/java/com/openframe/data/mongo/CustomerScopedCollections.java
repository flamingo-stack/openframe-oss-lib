package com.openframe.data.mongo;

import com.openframe.data.document.CustomerScoped;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;
import org.springframework.data.mapping.context.MappingContext;
import org.springframework.data.mongodb.core.mapping.MongoPersistentEntity;
import org.springframework.data.mongodb.core.mapping.MongoPersistentProperty;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which collections are {@link CustomerScoped}, looked up by entity type or, for a query that names only a
 * collection or reads into a projection, by collection name. The {@link CustomerScoped} classes on the classpath are
 * registered with the mapping context once, on the first lookup by name, so a by-name call on a collection whose
 * entity no repository or query has touched yet is still filtered.
 */
@Slf4j
final class CustomerScopedCollections {

    /** Where the {@link CustomerScoped} entities live, in this library and in the services built on it. */
    private static final String ENTITY_PACKAGE = "com.openframe";

    private final MappingContext<? extends MongoPersistentEntity<?>, MongoPersistentProperty> mappingContext;
    private final Map<Class<?>, Optional<CustomerScoped>> byType = new ConcurrentHashMap<>();
    private volatile Map<String, CustomerScoped> byCollection = Map.of();
    private volatile Map<String, Class<?>> typeByCollection = Map.of();
    private volatile int knownEntities = -1;

    /** Whether the classpath has been scanned for {@link CustomerScoped} entities. */
    private volatile boolean scanned;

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

    /** The entity type stored in {@code collection} when it is {@link CustomerScoped}; empty otherwise. */
    Optional<Class<?>> typeOf(String collection) {
        collections();
        return Optional.ofNullable(typeByCollection.get(collection));
    }

    private Optional<CustomerScoped> ofType(Class<?> type) {
        return byType.computeIfAbsent(type,
                key -> Optional.ofNullable(AnnotatedElementUtils.findMergedAnnotation(key, CustomerScoped.class)));
    }

    /** Collection name to rule, rebuilt when the mapping context has learnt new entities. */
    private Map<String, CustomerScoped> collections() {
        registerScopedEntities();
        int size = mappingContext.getPersistentEntities().size();
        if (size != knownEntities) {
            Map<String, CustomerScoped> rules = new ConcurrentHashMap<>();
            Map<String, Class<?>> types = new ConcurrentHashMap<>();
            for (MongoPersistentEntity<?> entity : mappingContext.getPersistentEntities()) {
                ofType(entity.getType()).ifPresent(rule -> register(rules, types, entity, rule));
            }
            typeByCollection = types;
            byCollection = rules;
            knownEntities = size;
        }
        return byCollection;
    }

    /** Records {@code entity}'s collection with its rule and its type. */
    private static void register(Map<String, CustomerScoped> rules, Map<String, Class<?>> types,
                                 MongoPersistentEntity<?> entity, CustomerScoped rule) {
        rules.put(entity.getCollection(), rule);
        types.put(entity.getCollection(), entity.getType());
    }

    /** Adds every {@link CustomerScoped} class on the classpath to the mapping context, once. */
    private void registerScopedEntities() {
        if (scanned) {
            return;
        }
        synchronized (this) {
            if (scanned) {
                return;
            }
            for (BeanDefinition candidate : scopedEntityScanner().findCandidateComponents(ENTITY_PACKAGE)) {
                register(candidate.getBeanClassName());
            }
            scanned = true;
        }
    }

    /** Finds the classes carrying {@link CustomerScoped}, nested and inherited ones included. */
    private static ClassPathScanningCandidateComponentProvider scopedEntityScanner() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return definition.getMetadata().isIndependent() && definition.getMetadata().isConcrete();
            }
        };
        scanner.addIncludeFilter(new AnnotationTypeFilter(CustomerScoped.class));
        return scanner;
    }

    private void register(String className) {
        try {
            Class<?> type = ClassUtils.forName(className, CustomerScopedCollections.class.getClassLoader());
            mappingContext.getPersistentEntity(type);
        } catch (ClassNotFoundException | LinkageError | RuntimeException unloadable) {
            log.warn("Customer-scoped entity {} could not be registered: {}", className, unloadable.getMessage());
        }
    }
}
