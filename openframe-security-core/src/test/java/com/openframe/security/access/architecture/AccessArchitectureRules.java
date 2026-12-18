package com.openframe.security.access.architecture;

import com.openframe.security.access.Area;
import com.openframe.security.access.Level;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructorCall;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.domain.properties.HasAnnotations;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.EvaluationResult;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PostAuthorize;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The access rules of design doc #55 (section 5) as ArchUnit rules, shared with every service through the
 * {@code openframe-security-core} test-jar. A service checks its own classes:
 * <pre>
 * class AccessArchitectureTest {
 *     &#64;Test
 *     void everyOperationDeclaresItsAccess() {
 *         AccessArchitectureRules.OPERATIONS_DECLARE_ACCESS.check(
 *                 AccessArchitectureRules.productionClasses(SomeServiceClass.class, "com.openframe"));
 *     }
 * }
 * </pre>
 * A rule a service cannot meet yet runs through {@link #report(ArchRule, JavaClasses)}, which logs the violations
 * without failing the build.
 */
@Slf4j
@UtilityClass
public class AccessArchitectureRules {

    /** DGS root operations; each carries {@code @DgsData(parentType = "Query")} and the like. */
    private static final Set<String> DGS_ROOTS = Set.of("com.netflix.graphql.dgs.DgsQuery",
            "com.netflix.graphql.dgs.DgsMutation", "com.netflix.graphql.dgs.DgsSubscription");

    /** A DGS data fetcher, root or field. */
    private static final String DGS_DATA = "com.netflix.graphql.dgs.DgsData";

    /** Two {@code @DgsData} on one method compile to their container. */
    private static final String DGS_DATA_LIST = "com.netflix.graphql.dgs.DgsData$List";

    /** Spring for GraphQL root operations. */
    private static final Set<String> SCHEMA_ROOTS = Set.of(
            "org.springframework.graphql.data.method.annotation.QueryMapping",
            "org.springframework.graphql.data.method.annotation.MutationMapping",
            "org.springframework.graphql.data.method.annotation.SubscriptionMapping");

    /** A Spring for GraphQL data fetcher, root or field. */
    private static final String SCHEMA_MAPPING = "org.springframework.graphql.data.method.annotation.SchemaMapping";

    /** A Spring for GraphQL batched field. */
    private static final String BATCH_MAPPING = "org.springframework.graphql.data.method.annotation.BatchMapping";

    /** The GraphQL root types: a data fetcher on any other type resolves a field of an object already read. */
    private static final Set<String> ROOT_TYPES = Set.of("Query", "Mutation", "Subscription");

    /** Spring MVC and WebFlux operations: {@code @GetMapping} and the rest carry {@code @RequestMapping}. */
    private static final String REQUEST_MAPPING = "org.springframework.web.bind.annotation.RequestMapping";

    /** The exception no service throws for an access decision: a refusal is {@code AuthorizationDeniedException}. */
    private static final String FORBIDDEN_EXCEPTION = "com.openframe.core.exception.ForbiddenException";

    /** The packages that may read a principal's legacy roles: the security modules themselves. */
    private static final String[] SECURITY_PACKAGES = {
            "com.openframe.security..", "com.openframe.gatewayauth..", "com.openframe.access.."};

    /** The authorities an expression names, in {@code hasAuthority('X')} and {@code hasAnyAuthority('X', 'Y')}. */
    private static final Pattern AUTHORITY_CALL = Pattern.compile("hasAnyAuthority\\(([^)]*)\\)|hasAuthority\\(([^)]*)\\)");

    /** A quoted literal inside an authority call. */
    private static final Pattern QUOTED = Pattern.compile("'([^']*)'");

    /** The Mongo operations types whose raw paths the customer filter cannot see through. */
    private static final Set<String> MONGO_OPERATIONS = Set.of(
            "org.springframework.data.mongodb.core.MongoOperations",
            "org.springframework.data.mongodb.core.MongoTemplate",
            "com.openframe.data.mongo.TenantAwareMongoTemplate");

    /**
     * The raw paths: the driver collection and database, collection callbacks, bulks, fluent aggregations, cursor
     * windows and the collection-wide estimate.
     */
    private static final Set<String> RAW_MONGO_METHODS = Set.of("getCollection", "execute", "bulkOps",
            "aggregateAndReturn", "getDb", "getMongoDatabaseFactory", "scroll", "estimatedCount");

    /** {@code remove(entity)}: a delete by the entity's id, named so every one stays a reviewed decision. */
    private static final String REMOVE = "remove";

    /** The database factory, whose database is the driver's own. */
    private static final String MONGO_DATABASE_FACTORY = "org.springframework.data.mongodb.MongoDatabaseFactory";

    /** The fluent operations whose {@code matching(Criteria)} default method runs past the template's query hook. */
    private static final Set<String> FLUENT_QUERY_STEPS = Set.of(
            "org.springframework.data.mongodb.core.ExecutableFindOperation$FindWithQuery",
            "org.springframework.data.mongodb.core.ExecutableFindOperation$FindWithProjection",
            "org.springframework.data.mongodb.core.ExecutableFindOperation$FindWithCollection",
            "org.springframework.data.mongodb.core.ExecutableFindOperation$ExecutableFind",
            "org.springframework.data.mongodb.core.ExecutableFindOperation$TerminatingDistinct",
            "org.springframework.data.mongodb.core.ExecutableUpdateOperation$UpdateWithQuery",
            "org.springframework.data.mongodb.core.ExecutableUpdateOperation$ExecutableUpdate",
            "org.springframework.data.mongodb.core.ExecutableRemoveOperation$RemoveWithQuery",
            "org.springframework.data.mongodb.core.ExecutableRemoveOperation$ExecutableRemove");

    /** The criteria type of {@code matching(Criteria)}. */
    private static final String CRITERIA_DEFINITION = "org.springframework.data.mongodb.core.query.CriteriaDefinition";

    /** The named exemption a class carries to use a raw path ({@code com.openframe.data.mongo}). */
    private static final String CUSTOMER_SCOPE_BYPASS = "com.openframe.data.mongo.CustomerScopeBypass";

    /** Role checks: no expression compares role names (decision 15). */
    private static final Pattern ROLE_CHECK = Pattern.compile("hasRole\\(|hasAnyRole\\(|'(ADMIN|OWNER|AGENT)'");

    /**
     * Every GraphQL root operation and REST operation declares its access: a {@code @PreAuthorize}, directly or
     * through {@code @RequiresPermission}, {@code @StaffOnly}, {@code @StaffOrDevice}, {@code @DeviceOnly},
     * {@code @AccessExempt} or {@code @PublicOperation}, on the method or on its class.
     */
    public static final ArchRule OPERATIONS_DECLARE_ACCESS = methods()
            .that(areOperations())
            .should(declareAccess())
            .because("every operation names the permission it needs, an exemption or a public reason (design doc #55, section 5)")
            .allowEmptyShould(true);

    /**
     * No GraphQL field resolver carries an access check, on the method or through its class. A field of an object
     * that a DataLoader returned is resolved on the loader's thread, where the request's security context is not
     * propagated yet (design doc #55, section 5, async work): a check there refuses everyone. The root operation
     * that returned the object has already decided.
     */
    public static final ArchRule FIELD_RESOLVERS_DECLARE_NO_ACCESS = methods()
            .that(areFieldResolvers())
            .should(declareNoAccess())
            .because("a field resolver can run off the request thread, without the security context; the root operation decides")
            .allowEmptyShould(true);

    /** No annotation names an authority outside the catalogue and the principal types. */
    public static final ArchRule ONLY_CATALOGUE_AUTHORITIES = classes()
            .should(nameOnlyCatalogueAuthorities())
            .because("authorities come from the catalogue (Permissions) or the principal types, nothing else")
            .allowEmptyShould(true);

    /** No expression checks a role name or uses {@code hasRole}. */
    public static final ArchRule NO_ROLE_NAMES_IN_EXPRESSIONS = classes()
            .should(notCheckRoleNames())
            .because("an operation checks a catalogue permission, never ADMIN, OWNER or AGENT (decision 15)")
            .allowEmptyShould(true);

    /**
     * No raw {@code @PreAuthorize} or {@code @PostAuthorize} names a catalogue permission as a string literal: a
     * permission is required with {@code @RequiresPermission(Permissions.X)} or checked by an authorization bean
     * through the {@code Permissions} constants, so renaming a permission cannot leave an expression behind.
     * Principal types ({@code STAFF}, {@code DEVICE}, ...) may still be named.
     */
    public static final ArchRule NO_PERMISSION_LITERALS_IN_EXPRESSIONS = classes()
            .should(notNamePermissionsInExpressions())
            .because("a permission is named through Permissions constants only (@RequiresPermission or a bean)")
            .allowEmptyShould(true);

    /** Only the security modules read a principal's legacy roles. */
    public static final ArchRule NO_PRINCIPAL_ROLES_OUTSIDE_SECURITY = noClasses()
            .that().resideOutsideOfPackages(SECURITY_PACKAGES)
            .should().callMethod(AuthPrincipal.class, "getRoles")
            .because("access is read through HasAccess and checked by annotations, never from the roles claim")
            .allowEmptyShould(true);

    /** No code throws {@code ForbiddenException}: a refusal is an annotation's {@code AuthorizationDeniedException}. */
    public static final ArchRule NO_FORBIDDEN_EXCEPTION = noClasses()
            .that().resideOutsideOfPackages(SECURITY_PACKAGES)
            .should().callConstructorWhere(constructorOf(FORBIDDEN_EXCEPTION))
            .because("an access decision is declared on the operation, not thrown from service code (decision 15)")
            .allowEmptyShould(true);

    /**
     * No class reaches Mongo through a raw path (the driver collection or database, a collection callback, a bulk, a
     * fluent aggregation, a scroll, an estimated count, {@code remove(entity)}, a fluent {@code matching(Criteria)})
     * without a named {@code @CustomerScopeBypass}: the customer filter of a caller limited to some customers cannot
     * see through some of them, and every such path stays a reviewed decision (design doc #55, section 5).
     */
    public static final ArchRule RAW_MONGO_NEEDS_A_NAMED_EXEMPTION = noClasses()
            .that().areNotAnnotatedWith(CUSTOMER_SCOPE_BYPASS)
            .should().callMethodWhere(rawMongoCall())
            .because("the customer filter cannot see through a raw Mongo path; name why it is safe with "
                    + "@CustomerScopeBypass")
            .allowEmptyShould(true);

    /** A call to one of the raw Mongo paths. */
    private static DescribedPredicate<JavaMethodCall> rawMongoCall() {
        return DescribedPredicate.describe("a raw Mongo path (" + String.join(", ", RAW_MONGO_METHODS)
                        + ", remove(entity), getMongoDatabase, matching(Criteria))",
                AccessArchitectureRules::isRawMongoCall);
    }

    private static boolean isRawMongoCall(JavaMethodCall call) {
        String owner = call.getTargetOwner().getName();
        String name = call.getName();
        List<String> parameters = call.getTarget().getRawParameterTypes().stream().map(JavaClass::getName).toList();
        if (MONGO_OPERATIONS.contains(owner)) {
            return RAW_MONGO_METHODS.contains(name)
                    || REMOVE.equals(name) && !parameters.isEmpty() && "java.lang.Object".equals(parameters.getFirst());
        }
        if (MONGO_DATABASE_FACTORY.equals(owner)) {
            return "getMongoDatabase".equals(name);
        }
        return FLUENT_QUERY_STEPS.contains(owner) && "matching".equals(name)
                && parameters.equals(List.of(CRITERIA_DEFINITION));
    }

    /**
     * The production classes of the module that holds {@code anchor}, in {@code packages}: only that module's own
     * output, never a dependency's classes in the same packages, whether they come as a jar or, inside a reactor
     * build, as a classes directory.
     */
    public static JavaClasses productionClasses(Class<?> anchor, String... packages) {
        String root = anchor.getProtectionDomain().getCodeSource().getLocation().toString();
        String rootInJar = "jar:" + root;
        return new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .withImportOption(location -> isWithin(location.asURI().toString(), root, rootInJar))
                .importPackages(packages);
    }

    /** Whether a class file location is inside the module's classes directory or jar. */
    private static boolean isWithin(String location, String root, String rootInJar) {
        return location.startsWith(root) || location.startsWith(rootInJar);
    }

    /**
     * Report mode: logs every violation of {@code rule} in {@code classes} and returns them, without failing; for a
     * rule a module cannot meet yet.
     */
    public static List<String> report(ArchRule rule, JavaClasses classes) {
        EvaluationResult result = rule.evaluate(classes);
        List<String> violations = result.getFailureReport().getDetails();
        violations.forEach(violation -> log.warn("Access rule (report only): {}", violation));
        return violations;
    }

    /** Every authority an annotation may name: the catalogue permissions and the principal types. */
    public static Set<String> knownAuthorities() {
        Set<String> known = new LinkedHashSet<>(catalogue());
        for (PrincipalType type : PrincipalType.values()) {
            known.add(type.authority());
        }
        return known;
    }

    /** The catalogue: every area at every level it has, plus ownership transfer. */
    private static Set<String> catalogue() {
        Set<String> permissions = new LinkedHashSet<>();
        for (Area area : Area.values()) {
            for (Level level : area.allowedLevels()) {
                if (level != Level.NONE) {
                    permissions.add(area.permission(level));
                }
            }
        }
        permissions.add(Permissions.OWNERSHIP_TRANSFER);
        return permissions;
    }

    /** GraphQL root operations and REST operations, whatever the framework. */
    private static DescribedPredicate<JavaMethod> areOperations() {
        return new DescribedPredicate<>("are GraphQL root or REST operations") {
            @Override
            public boolean test(JavaMethod method) {
                return isGraphQlRoot(method) || method.isMetaAnnotatedWith(REQUEST_MAPPING);
            }
        };
    }

    /** GraphQL data fetchers on a type other than a root type. */
    private static DescribedPredicate<JavaMethod> areFieldResolvers() {
        return new DescribedPredicate<>("are GraphQL field resolvers") {
            @Override
            public boolean test(JavaMethod method) {
                return !isGraphQlRoot(method) && isGraphQlDataFetcher(method);
            }
        };
    }

    /** A root operation: {@code @DgsQuery} and the like, or {@code @DgsData} / {@code @SchemaMapping} on a root type. */
    private static boolean isGraphQlRoot(JavaMethod method) {
        boolean namedRoot = method.getAnnotations().stream()
                .map(annotation -> annotation.getRawType().getName())
                .anyMatch(name -> DGS_ROOTS.contains(name) || SCHEMA_ROOTS.contains(name));
        return namedRoot || parentTypes(method).stream().anyMatch(ROOT_TYPES::contains);
    }

    /** Any GraphQL data fetcher, root or field. */
    private static boolean isGraphQlDataFetcher(JavaMethod method) {
        return method.isMetaAnnotatedWith(DGS_DATA) || method.isMetaAnnotatedWith(DGS_DATA_LIST)
                || method.isMetaAnnotatedWith(SCHEMA_MAPPING) || method.isMetaAnnotatedWith(BATCH_MAPPING);
    }

    /** The parent types of a method's direct {@code @DgsData} annotations and {@code @SchemaMapping}. */
    private static Set<String> parentTypes(JavaMethod method) {
        Set<String> types = new LinkedHashSet<>();
        method.tryGetAnnotationOfType(DGS_DATA).ifPresent(annotation -> types.add(attribute(annotation, "parentType")));
        method.tryGetAnnotationOfType(DGS_DATA_LIST).flatMap(list -> list.get("value"))
                .filter(JavaAnnotation[].class::isInstance)
                .map(JavaAnnotation[].class::cast)
                .ifPresent(each -> Arrays.stream(each).forEach(annotation -> types.add(attribute(annotation, "parentType"))));
        method.tryGetAnnotationOfType(SCHEMA_MAPPING).ifPresent(annotation -> types.add(attribute(annotation, "typeName")));
        return types;
    }

    /** An annotation attribute as a string; empty when absent. */
    private static String attribute(JavaAnnotation<?> annotation, String name) {
        return annotation.get(name).map(String::valueOf).orElse("");
    }

    /** A {@code @PreAuthorize} on the method or its class, direct or through one of our annotations. */
    private static ArchCondition<JavaMethod> declareAccess() {
        return new ArchCondition<>("declare their access") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                boolean declared = method.isMetaAnnotatedWith(PreAuthorize.class)
                        || method.getOwner().isMetaAnnotatedWith(PreAuthorize.class);
                String message = method.getFullName() + " declares no access (@RequiresPermission, @StaffOnly, "
                        + "@StaffOrDevice, @DeviceOnly, @AccessExempt, @PublicOperation or @PreAuthorize)";
                events.add(new SimpleConditionEvent(method, declared, message));
            }
        };
    }

    /** No {@code @PreAuthorize} on the method or its class, direct or through one of our annotations. */
    private static ArchCondition<JavaMethod> declareNoAccess() {
        return new ArchCondition<>("declare no access of their own") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                boolean declared = method.isMetaAnnotatedWith(PreAuthorize.class)
                        || method.getOwner().isMetaAnnotatedWith(PreAuthorize.class);
                String message = method.getFullName() + " is a field resolver with an access check"
                        + (method.isMetaAnnotatedWith(PreAuthorize.class) ? "" : " from its class")
                        + "; put the check on the root operations instead";
                events.add(new SimpleConditionEvent(method, !declared, message));
            }
        };
    }

    /** Every {@code @RequiresPermission} value and every authority in a {@code @PreAuthorize} is known. */
    private static ArchCondition<JavaClass> nameOnlyCatalogueAuthorities() {
        Set<String> catalogue = catalogue();
        Set<String> known = knownAuthorities();
        return new ArchCondition<>("name only catalogue authorities") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (HasAnnotations<?> element : annotatedElements(javaClass)) {
                    requiredPermission(element)
                            .filter(permission -> !catalogue.contains(permission))
                            .ifPresent(permission -> events.add(SimpleConditionEvent.violated(element,
                                    describe(element) + " requires " + permission + ", which is not in the catalogue")));
                    expressions(element).stream()
                            .flatMap(expression -> authoritiesIn(expression).stream())
                            .filter(authority -> !known.contains(authority))
                            .forEach(authority -> events.add(SimpleConditionEvent.violated(element,
                                    describe(element) + " names " + authority + ", which is not in the catalogue")));
                }
            }
        };
    }

    /** No {@code @PreAuthorize} on the class or its methods checks a role name. */
    private static ArchCondition<JavaClass> notCheckRoleNames() {
        return new ArchCondition<>("not check role names in expressions") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (HasAnnotations<?> element : annotatedElements(javaClass)) {
                    expressions(element).stream()
                            .filter(expression -> ROLE_CHECK.matcher(expression).find())
                            .forEach(expression -> events.add(SimpleConditionEvent.violated(element,
                                    describe(element) + " checks a role name: " + expression)));
                }
            }
        };
    }

    /** No {@code @PreAuthorize} or {@code @PostAuthorize} on the class or its methods names a catalogue permission. */
    private static ArchCondition<JavaClass> notNamePermissionsInExpressions() {
        Set<String> catalogue = catalogue();
        return new ArchCondition<>("not name catalogue permissions in expressions") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (HasAnnotations<?> element : annotatedElements(javaClass)) {
                    expressions(element).stream()
                            .flatMap(expression -> authoritiesIn(expression).stream())
                            .filter(catalogue::contains)
                            .forEach(permission -> events.add(SimpleConditionEvent.violated(element,
                                    describe(element) + " names " + permission + " as a literal; use "
                                            + "@RequiresPermission(Permissions." + permission + ") or a bean")));
                }
            }
        };
    }

    /** The class and each of its methods. */
    private static List<HasAnnotations<?>> annotatedElements(JavaClass javaClass) {
        List<HasAnnotations<?>> elements = new ArrayList<>();
        elements.add(javaClass);
        elements.addAll(javaClass.getMethods());
        return elements;
    }

    /** The value of a direct {@code @RequiresPermission}. */
    private static Optional<String> requiredPermission(HasAnnotations<?> element) {
        return element.tryGetAnnotationOfType(RequiresPermission.class.getName())
                .flatMap(annotation -> annotation.get("value"))
                .map(String::valueOf);
    }

    /** The expressions of a direct {@code @PreAuthorize} and {@code @PostAuthorize}. */
    private static List<String> expressions(HasAnnotations<?> element) {
        return Stream.of(PreAuthorize.class, PostAuthorize.class)
                .map(kind -> element.tryGetAnnotationOfType(kind.getName()))
                .flatMap(Optional::stream)
                .map(annotation -> annotation.get("value"))
                .flatMap(Optional::stream)
                .map(String::valueOf)
                .toList();
    }

    /** The literal authorities an expression checks; template placeholders such as {@code {value}} are skipped. */
    static Set<String> authoritiesIn(String expression) {
        Set<String> authorities = new LinkedHashSet<>();
        Matcher call = AUTHORITY_CALL.matcher(expression);
        while (call.find()) {
            String arguments = call.group(1) != null ? call.group(1) : call.group(2);
            Matcher quoted = QUOTED.matcher(arguments);
            while (quoted.find()) {
                String authority = quoted.group(1);
                if (!isPlaceholder(authority)) {
                    authorities.add(authority);
                }
            }
        }
        return authorities;
    }

    /** An annotation template placeholder, e.g. {@code {value}}. */
    private static boolean isPlaceholder(String authority) {
        return authority.startsWith("{") && authority.endsWith("}");
    }

    /** The element's full name for a violation message. */
    private static String describe(HasAnnotations<?> element) {
        if (element instanceof JavaMethod method) {
            return method.getFullName();
        }
        if (element instanceof JavaClass javaClass) {
            return javaClass.getName();
        }
        return element.toString();
    }

    /**
     * A call to a constructor of the class named {@code className}, other than a subclass constructor calling its
     * super constructor: a subclass is judged where it is thrown, not where it is declared.
     */
    private static DescribedPredicate<JavaConstructorCall> constructorOf(String className) {
        return new DescribedPredicate<>("a constructor of " + className) {
            @Override
            public boolean test(JavaConstructorCall call) {
                boolean targetsClass = call.getTargetOwner().getName().equals(className);
                boolean fromSubclassConstructor = call.getOrigin().isConstructor()
                        && call.getOriginOwner().isAssignableTo(className);
                return targetsClass && !fromSubclassConstructor;
            }
        };
    }
}
