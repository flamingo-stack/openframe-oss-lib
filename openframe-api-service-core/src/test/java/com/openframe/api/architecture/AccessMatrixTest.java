package com.openframe.api.architecture;

import java.util.Optional;
import com.openframe.data.document.apikey.ApiKey;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.graphql.relay.NodeType;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.User;
import com.openframe.data.document.access.AccessPreset;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.dto.user.DeleteUserInput;
import com.openframe.api.dto.Role;
import com.openframe.api.dto.invitation.CreateInvitationRequest;
import com.openframe.api.dto.access.SetUserAccessInput;
import com.openframe.api.dto.access.SetDefaultAccessInput;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.security.GrantRules;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.openframe.api.config.SecurityConfig;
import com.openframe.api.security.ApiKeyAccess;
import com.openframe.api.security.NodeAccess;
import com.openframe.api.security.StoredAssignableItems;
import com.openframe.api.service.user.InvitationService;
import com.openframe.api.security.TagAccess;
import com.openframe.api.security.TimeEntryAccess;
import com.openframe.api.security.UserAccess;
import com.openframe.api.service.TimeEntryService;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessExempt;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.AccessSecurityConfiguration;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.DeviceOnly;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.Level;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.access.PublicOperation;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.access.StaffOnly;
import com.openframe.security.access.StaffOrDevice;
import com.openframe.security.access.architecture.AccessArchitectureRules;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.mockito.Mockito;
import org.springframework.aop.Advisor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.objenesis.ObjenesisStd;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The role by operation matrix (design doc #55, section 5): every GraphQL root operation and REST endpoint of this
 * module, called through the real method-security interceptors, by today's tokens (mode off) and by each built-in
 * role and a device resolved as the converter does in enforce. The expected answer comes from the catalogue: the
 * role's levels against the permission the operation declares. The call never reaches the method body: an
 * interceptor placed after method security records that the check passed and stops there.
 */
@SpringJUnitConfig(AccessMatrixTest.Config.class)
class AccessMatrixTest {

    /** The id every String argument gets: a raw id, so per-type checks fall back to their unknown-type rule. */
    private static final String ID = "raw-id";

    /** The caller's user id; never {@link #ID}, so "is it me" checks answer no. */
    private static final String CALLER = "user-1";

    /**
     * What each raw {@code @PreAuthorize} expression requires with the arguments this test passes (raw ids, no
     * object of the caller's own), as the catalogue model; a new expression fails the matrix until it is listed.
     */
    private static final Map<String, Predicate<Caller>> EXPRESSIONS = Map.ofEntries(
            Map.entry("@nodeAccess.canView(#id, authentication)", Caller::isStaff),
            Map.entry("@nodeAccess.canViewAll(#ids, authentication)", Caller::isStaff),
            Map.entry("@nodeAccess.canViewItem(#itemId, authentication)", caller -> caller.has(Area.TICKETS, Level.VIEW)
                    && caller.has(Area.KNOWLEDGE_BASE, Level.VIEW) && caller.has(Area.INCIDENTS, Level.VIEW)),
            Map.entry("@nodeAccess.canManageItem(#itemId, authentication)", caller -> caller.has(Area.TICKETS, Level.MANAGE)
                    && caller.has(Area.KNOWLEDGE_BASE, Level.MANAGE) && caller.has(Area.INCIDENTS, Level.MANAGE)),
            Map.entry("@tagAccess.canView(#entityType, authentication)", caller -> caller.has(Area.DEVICES, Level.VIEW)),
            Map.entry("@tagAccess.canManage(#entityType, authentication)", Caller::isStaff),
            Map.entry("@tagAccess.canManageTag(#id, authentication)", Caller::isStaff),
            Map.entry("@userAccess.canChange(#input.id, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@userAccess.canChange(#id, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@apiKeyAccess.canUse(#keyId, authentication)", caller -> caller.has(Area.API_KEYS, Level.VIEW)),
            Map.entry("@timeEntryAccess.canCreate(#input.userId, authentication)", Caller::isOwnerOrAdmin),
            Map.entry("@timeEntryAccess.canChange(#input.id, #input.userId, authentication)", Caller::isOwnerOrAdmin),
            Map.entry("@timeEntryAccess.canChange(#id, authentication)", Caller::isOwnerOrAdmin),
            Map.entry("@grantRules.canPickGrants(authentication)", caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)
                    || caller.has(Area.API_KEYS, Level.VIEW)),
            Map.entry("@grantRules.canDefineRole(#input.levelsToCheck(), authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@grantRules.canEditRole(#input.id, #input.levelsToCheck(), authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@grantRules.canDeleteRole(#input.id, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@grantRules.canSetAccess(#input, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@grantRules.canSetDefault(#input.preset, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@grantRules.canInvite(#input.access, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@grantRules.canRemoveUser(#input.id, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@grantRules.canRemoveUserById(#id, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@grantRules.canInviteOverRest(#request.roles, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@grantRules.canGrantKey(#request.roleId(), #request.customers(), authentication)",
                    caller -> caller.has(Area.API_KEYS, Level.VIEW)),
            Map.entry("@grantRules.canResendInvitation(#id, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)),
            Map.entry("@grantRules.canResendInvitation(#input.id, authentication)",
                    caller -> caller.has(Area.USERS_AND_ROLES, Level.MANAGE)));

    /**
     * Inputs a grant rule reads, filled in: another active Admin of the tenant (never the caller) is given Admin
     * with every customer, so only the permission decides, as for the raw ids every other operation gets.
     */
    private static final Map<Class<?>, Object> SAMPLES = Map.of(
            SetUserAccessInput.class, SetUserAccessInput.builder()
                    .userId(new RelayIdCodec().encode(NodeType.USER, ID)).roleId(BuiltInRole.ADMIN.getId()).build(),
            SetDefaultAccessInput.class, new SetDefaultAccessInput(AccessPreset.ADMIN_ALL_CUSTOMERS),
            DeleteUserInput.class, new DeleteUserInput(new RelayIdCodec().encode(NodeType.USER, ID)),
            CreateInvitationRequest.class, CreateInvitationRequest.builder().email("new@example.com")
                    .roles(List.of(Role.ADMIN)).build());

    @Configuration
    @EnableMethodSecurity
    @Import({AccessSecurityConfiguration.class, NodeAccess.class, TagAccess.class, UserAccess.class,
            TimeEntryAccess.class, ApiKeyAccess.class, GrantRules.class})
    static class Config {

        @Bean
        RelayIdCodec relayIdCodec() {
            return new RelayIdCodec();
        }

        /** Every key id asked for is the caller's own: a key operation works on one's own keys only. */
        @Bean
        ApiKeyRepository apiKeyRepository() {
            ApiKeyRepository keys = mock(ApiKeyRepository.class);
            when(keys.findByIdAndUserId(anyString(), anyString())).thenReturn(Optional.of(new ApiKey()));
            return keys;
        }

        /** No tag is stored: a tag operation on a raw id falls back to its unknown-tag rule. */
        @Bean
        TagRepository tagRepository() {
            return mock(TagRepository.class, invocation -> invocation.getMethod().getReturnType() == Optional.class
                    ? Optional.empty() : null);
        }

        @Bean
        TimeEntryService timeEntryService() {
            return mock(TimeEntryService.class);
        }

        /** The grant rules' data: the Admin role, and every id another active Admin of the tenant. */
        @Bean
        RoleService roleService() {
            RoleService roles = mock(RoleService.class);
            when(roles.requireRole(BuiltInRole.ADMIN.getId())).thenReturn(RoleView.builder()
                    .id(BuiltInRole.ADMIN.getId()).levels(BuiltInRole.ADMIN.getTemplateLevels()).build());
            return roles;
        }

        @Bean
        UserAccessService userAccessService() {
            UserAccessService users = mock(UserAccessService.class);
            when(users.requirePerson(anyString())).thenAnswer(call -> User.builder().id(call.getArgument(0))
                    .tenantId("tenant-1").status(UserStatus.ACTIVE).roles(List.of(UserRole.ADMIN)).build());
            return users;
        }

        @Bean
        AccessSettingsService accessSettingsService() {
            return mock(AccessSettingsService.class);
        }

        @Bean
        GraphQLAccessMapper graphQLAccessMapper(RelayIdCodec relayIdCodec) {
            return new GraphQLAccessMapper(relayIdCodec);
        }

        @Bean
        RolesFeature rolesFeature() {
            return mock(RolesFeature.class);
        }

        /** No stored invitation: the resend rule answers on the permission alone, as for the raw ids. */
        @Bean
        InvitationService invitationService() {
            return mock(InvitationService.class);
        }

        @Bean
        StoredAssignableItems storedAssignableItems() {
            return mock(StoredAssignableItems.class);
        }
    }

    @Autowired
    private ApplicationContext context;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theMatrixSeesTheModulesOperations() {
        assertThat(operations()).hasSizeGreaterThan(250);
    }

    @TestFactory
    Stream<DynamicTest> modeOff_todaysTokensGetTodaysAnswers() {
        return Stream.of(
                        legacy("admin token", List.of("ADMIN"), op -> !op.requires(Permissions.OWNERSHIP_TRANSFER)
                                && !op.isDeviceOnly()),
                        legacy("owner token", List.of("ADMIN", "OWNER"), op -> !op.isDeviceOnly()),
                        legacy("device token", List.of("AGENT"), op -> op.isPublic() || op.admitsDevices()),
                        legacy("token without roles", List.of(), Operation::isPublic))
                .flatMap(this::row);
    }

    @TestFactory
    Stream<DynamicTest> enforce_builtInRolesAndDevicesGetTheirCatalogueAnswers() {
        List<Row> rows = new ArrayList<>();
        for (BuiltInRole role : BuiltInRole.values()) {
            Caller caller = Caller.of(Access.staff(role));
            rows.add(new Row(role.name(), () -> resolved(Access.staff(role)), caller::expects));
        }
        Access device = Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of("org-a")));
        Caller deviceCaller = Caller.of(device);
        rows.add(new Row("DEVICE", () -> resolved(device), deviceCaller::expects));
        return rows.stream().flatMap(this::row);
    }

    private Stream<DynamicTest> row(Row row) {
        return operations().stream().map(op -> DynamicTest.dynamicTest(row.name() + " -> " + op, () -> {
            SecurityContextHolder.getContext().setAuthentication(row.authentication().get());
            assertThat(call(op)).as("%s on %s", row.name(), op).isEqualTo(row.expected().test(op));
        }));
    }

    /** Calls the operation through a proxy with the real method-security advisors; true when the check passed. */
    private boolean call(Operation op) throws Exception {
        ProxyFactory factory = new ProxyFactory(new ObjenesisStd().newInstance(op.type()));
        factory.setProxyTargetClass(true);
        List<Advisor> advisors = new ArrayList<>(context.getBeansOfType(Advisor.class).values());
        advisors.sort(AnnotationAwareOrderComparator.INSTANCE);
        advisors.forEach(factory::addAdvisor);
        factory.addAdvice((MethodInterceptor) invocation -> {
            throw new Reached();
        });
        Object proxy = factory.getProxy(getClass().getClassLoader());
        try {
            op.method().invoke(proxy, arguments(op.method()));
            throw new AssertionError(op + " returned without reaching the stop");
        } catch (InvocationTargetException thrown) {
            if (thrown.getCause() instanceof Reached) {
                return true;
            }
            if (thrown.getCause() instanceof AuthorizationDeniedException) {
                return false;
            }
            throw thrown;
        }
    }

    private static Object[] arguments(Method method) {
        return Stream.of(method.getParameterTypes()).map(AccessMatrixTest::argument).toArray();
    }

    private static Object argument(Class<?> type) {
        if (SAMPLES.containsKey(type)) {
            return SAMPLES.get(type);
        }
        if (type == String.class) {
            return ID;
        }
        if (type == boolean.class || type == Boolean.class) {
            return false;
        }
        if (type == int.class || type == Integer.class) {
            return 0;
        }
        if (type == long.class || type == Long.class) {
            return 0L;
        }
        if (type.isAssignableFrom(List.class)) {
            return List.of(ID);
        }
        if (type.isAssignableFrom(Set.class)) {
            return Set.of(ID);
        }
        if (type.isEnum()) {
            return type.getEnumConstants()[0];
        }
        if (type.isPrimitive() || type.isArray()) {
            return null;
        }
        try {
            return Mockito.mock(type);
        } catch (RuntimeException notMockable) {
            return null;
        }
    }

    /** Every root GraphQL operation and REST endpoint of this module. */
    private static List<Operation> operations() {
        List<Operation> operations = new ArrayList<>();
        AccessArchitectureRules.productionClasses(SecurityConfig.class, "com.openframe").stream()
                .filter(javaClass -> !javaClass.isNestedClass() && !javaClass.isInterface())
                .map(javaClass -> javaClass.reflect())
                .forEach(type -> {
                    for (Method method : type.getDeclaredMethods()) {
                        if (isOperation(method)) {
                            operations.add(new Operation(type, method));
                        }
                    }
                });
        operations.sort(Comparator.comparing(Operation::toString));
        return operations;
    }

    private static boolean isOperation(Method method) {
        return Modifier.isPublic(method.getModifiers()) && (method.isAnnotationPresent(DgsQuery.class)
                || method.isAnnotationPresent(DgsMutation.class)
                || AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class));
    }

    private static Row legacy(String name, List<String> roles, Predicate<Operation> expected) {
        return new Row(name, () -> legacyToken(roles), expected);
    }

    /** A token as the converter authenticates it with the mode off: the {@code roles} claim as bare authorities. */
    private static Authentication legacyToken(List<String> roles) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(CALLER).claim("userId", CALLER)
                .claim("roles", roles).build();
        return new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(roles.toArray(String[]::new)));
    }

    /** The same token in enforce: the access resolved for the person or device, as the converter builds it. */
    private static Authentication resolved(Access access) {
        return new AccessJwtAuthentication((JwtAuthenticationToken) legacyToken(List.of("ADMIN", "OWNER")), access);
    }

    /** Thrown by the interceptor after method security: the check passed. */
    private static final class Reached extends RuntimeException {
        private Reached() {
            super(null, null, false, false);
        }
    }

    private record Row(String name, java.util.function.Supplier<Authentication> authentication,
                       Predicate<Operation> expected) {
    }

    /** One operation and the access it declares: on the method, else on its class. */
    private record Operation(Class<?> type, Method method) {

        boolean requires(String permission) {
            RequiresPermission required = declared(RequiresPermission.class);
            return required != null && permission.equals(required.value());
        }

        boolean isDeviceOnly() {
            return declared(DeviceOnly.class) != null;
        }

        boolean isPublic() {
            return declared(PublicOperation.class) != null;
        }

        boolean admitsDevices() {
            return isDeviceOnly() || declared(StaffOrDevice.class) != null;
        }

        /** The access annotation of {@code kind} that applies: the method's, or the class's when the method has none. */
        <A extends java.lang.annotation.Annotation> A declared(Class<A> kind) {
            if (hasAccess(method)) {
                return method.getAnnotation(kind);
            }
            return type.getAnnotation(kind);
        }

        private static boolean hasAccess(java.lang.reflect.AnnotatedElement element) {
            return AnnotatedElementUtils.hasAnnotation(element, PreAuthorize.class);
        }

        @Override
        public String toString() {
            return type.getSimpleName() + "." + method.getName();
        }
    }

    /** The catalogue model of one caller: its type and its role's levels, without Spring's role hierarchy. */
    private record Caller(Access access) {

        static Caller of(Access access) {
            return new Caller(access);
        }

        boolean has(Area area, Level level) {
            return access.has(area, level);
        }

        boolean isStaff() {
            return access.type() == PrincipalType.STAFF || access.type() == PrincipalType.MINGO;
        }

        /** The Owner or an Admin: the {@code ADMIN} legacy role the converter derives from the resolved role. */
        boolean isOwnerOrAdmin() {
            return LegacyRoles.of(access).contains(LegacyRoles.ADMIN);
        }

        boolean isDevice() {
            return access.type() == PrincipalType.DEVICE;
        }

        /** The expected answer for the operation, from what it declares. */
        boolean expects(Operation op) {
            RequiresPermission required = op.declared(RequiresPermission.class);
            if (required != null) {
                return holds(required.value());
            }
            if (op.declared(StaffOnly.class) != null) {
                return isStaff();
            }
            if (op.declared(StaffOrDevice.class) != null) {
                return isStaff() || isDevice();
            }
            if (op.declared(DeviceOnly.class) != null) {
                return isDevice();
            }
            if (op.declared(AccessExempt.class) != null) {
                return isStaff() || access.type() == PrincipalType.API_KEY;
            }
            if (op.declared(PublicOperation.class) != null) {
                return true;
            }
            PreAuthorize expression = op.declared(PreAuthorize.class);
            assertThat(expression).as("%s declares an access", op).isNotNull();
            Predicate<Caller> model = EXPRESSIONS.get(expression.value());
            assertThat(model).as("the matrix lists the expression of %s: %s", op, expression.value()).isNotNull();
            return model.test(this);
        }

        private boolean holds(String permission) {
            if (Permissions.OWNERSHIP_TRANSFER.equals(permission)) {
                return access.authorities().contains(Permissions.OWNERSHIP_TRANSFER);
            }
            for (Area area : Area.values()) {
                for (Level level : area.allowedLevels()) {
                    if (level != Level.NONE && area.permission(level).equals(permission)) {
                        return access.has(area, level);
                    }
                }
            }
            throw new AssertionError("not a catalogue permission: " + permission);
        }
    }
}
