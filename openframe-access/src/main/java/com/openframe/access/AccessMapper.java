package com.openframe.access;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.Role;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import com.openframe.security.access.PrincipalType;
import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Turns stored documents into an {@link Access}; no I/O, so the reactive resolver can share it. */
@Slf4j
@UtilityClass
public class AccessMapper {

    /** The role id of {@link #noAccess}; never a built-in id, never a document id. */
    static final String NO_ROLE = "NONE";

    /** A person or Mingo for one; without an assignment, today's Owner or Admin with every customer. */
    public static Access.WithRole forUser(PrincipalType type, User user, RoleLookup roles) {
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new AccessRefusedException("user is not active: " + user.getId());
        }
        AccessAssignment assignment = user.getAccess();
        if (assignment == null) {
            return legacy(type, user);
        }
        return withRole(type, user.getTenantId(), assignment, roles);
    }

    /** An API key: its own access or its owner's, never Owner and never wider than the owner. */
    public static Access.WithRole forApiKey(ApiKey key, User owner, RoleLookup roles) {
        if (!key.isActive()) {
            throw new AccessRefusedException("API key is disabled or expired: " + key.getKeyId());
        }
        Access.WithRole ownerAccess = forUser(PrincipalType.STAFF, owner, roles);
        AccessAssignment assignment = key.getAccess();
        Access.WithRole keyAccess = assignment == null
                ? asKey(ownerAccess.roleId(), ownerAccess.levels(), ownerAccess.scope())
                : withRole(PrincipalType.API_KEY, key.getTenantId(), keyAssignment(assignment), roles);
        if (!isWithin(keyAccess, ownerAccess)) {
            throw new AccessRefusedException("API key is wider than its owner: " + key.getKeyId());
        }
        return keyAccess;
    }

    /** The levels a role sets; unknown stored areas are skipped. */
    public static AccessLevels levelsOf(String tenantId, String roleId, RoleLookup roles) {
        return BuiltInRole.byId(roleId)
                .map(builtIn -> builtInLevels(tenantId, builtIn, roles))
                .orElseGet(() -> customLevels(tenantId, roleId, roles));
    }

    /** A built-in role's template, with the tenant's edits over it for Technician and Read-only. */
    private static AccessLevels builtInLevels(String tenantId, BuiltInRole builtIn, RoleLookup roles) {
        AccessLevels template = builtIn.getTemplateLevels();
        if (builtIn.isLocked()) {
            return template;
        }
        return roles.overrideOf(tenantId, builtIn.getId())
                .map(stored -> parse(stored.getLevels(), template))
                .orElse(template);
    }

    /**
     * A custom role's stored levels; none when the role is gone, so the person keeps signing in but can do
     * nothing (403) instead of being signed out in a loop (401).
     */
    private static AccessLevels customLevels(String tenantId, String roleId, RoleLookup roles) {
        return roles.byId(tenantId, roleId)
                .map(custom -> parse(custom.getLevels(), AccessLevels.none()))
                .orElseGet(() -> missingRoleLevels(tenantId, roleId));
    }

    private static AccessLevels missingRoleLevels(String tenantId, String roleId) {
        log.error("Role {} of tenant {} does not exist; its holders get no access", roleId, tenantId);
        return AccessLevels.none();
    }

    /** Stored area and level names laid over {@code base}. */
    public static AccessLevels parse(Map<String, String> stored, AccessLevels base) {
        if (stored == null) {
            return base;
        }
        Map<Area, Level> levels = new EnumMap<>(Area.class);
        levels.putAll(base.asMap());
        stored.forEach((areaName, levelName) -> putKnownLevel(levels, areaName, levelName));
        return AccessLevels.of(levels);
    }

    /** Adds one stored level when this lib knows it. */
    private static void putKnownLevel(Map<Area, Level> levels, String areaName, String levelName) {
        Optional<Map.Entry<Area, Level>> known = knownLevel(areaName, levelName);
        known.ifPresentOrElse(entry -> levels.put(entry.getKey(), entry.getValue()),
                () -> log.debug("Skipping stored level {}={} unknown to this lib", areaName, levelName));
    }

    /**
     * The area and level a stored pair names, if this lib knows both. A level above what the area has reads as
     * the highest it has below (a Manage on Audit log, stored before the area stopped at View, reads as View); one
     * with nothing below it but None (View on Unattended access) is skipped.
     */
    private static Optional<Map.Entry<Area, Level>> knownLevel(String areaName, String levelName) {
        return enumOf(Area.class, areaName).flatMap(area -> enumOf(Level.class, levelName)
                .filter(level -> area.canSet(level) || area.atMost(level) != Level.NONE)
                .map(level -> Map.entry(area, area.atMost(level))));
    }

    /** The customers an assignment names. */
    public static CustomerScope scopeOf(ScopeAssignment scope) {
        if (isAllCustomers(scope)) {
            return CustomerScope.allCustomers();
        }
        return CustomerScope.of(new HashSet<>(scope.getOrganizationIds()));
    }

    /** Nothing stored, no type, or {@code ALL}: every customer. */
    private static boolean isAllCustomers(ScopeAssignment scope) {
        return scope == null || scope.getType() == null || scope.getType() == ScopeType.ALL;
    }

    /**
     * Without an assignment, exactly what the {@code roles} field grants today: Owner, Admin, or nothing (today
     * the gateway refuses a person with neither).
     */
    private static Access.WithRole legacy(PrincipalType type, User user) {
        List<UserRole> stored = user.getRoles() == null ? List.of() : user.getRoles();
        if (stored.contains(UserRole.OWNER)) {
            return builtIn(type, BuiltInRole.OWNER);
        }
        if (stored.contains(UserRole.ADMIN)) {
            return builtIn(type, BuiltInRole.ADMIN);
        }
        log.warn("User {} has neither an assignment nor a legacy role; no access", user.getId());
        return noAccess(type);
    }

    private static Access.WithRole builtIn(PrincipalType type, BuiltInRole role) {
        return new Access.WithRole(type, role.getId(), role.getTemplateLevels(), CustomerScope.allCustomers());
    }

    /** Signed in, nothing granted: no levels and no customers. */
    static Access.WithRole noAccess(PrincipalType type) {
        return new Access.WithRole(type, NO_ROLE, AccessLevels.none(), CustomerScope.of(Set.of()));
    }

    private static Access.WithRole withRole(PrincipalType type, String tenantId, AccessAssignment assignment,
                                            RoleLookup roles) {
        String roleId = assignment.getRoleId();
        if (!StringUtils.hasText(roleId)) {
            log.error("An assignment in tenant {} names no role; no access", tenantId);
            return noAccess(type);
        }
        AccessLevels levels = levelsOf(tenantId, roleId, roles);
        boolean locked = BuiltInRole.byId(roleId).map(BuiltInRole::isLocked).orElse(false);
        CustomerScope scope = locked ? CustomerScope.allCustomers() : scopeOf(assignment.getScope());
        return new Access.WithRole(type, roleId, withinScope(levels, scope), scope);
    }

    /**
     * The levels a scope allows (decision 2): Monitoring works only with every customer, since Fleet has no customer
     * below the tenant and its policies, queries and labels cover every device; a person limited to some customers
     * holds no Monitoring level, whatever the role sets.
     */
    public static AccessLevels withinScope(AccessLevels levels, CustomerScope scope) {
        return scope.all() ? levels : levels.with(Area.MONITORING, Level.NONE);
    }

    /** A key is never Owner: a key holding it, stored or inherited, gets Admin. */
    private static AccessAssignment keyAssignment(AccessAssignment assignment) {
        if (!BuiltInRole.OWNER.getId().equals(assignment.getRoleId())) {
            return assignment;
        }
        return AccessAssignment.builder().roleId(BuiltInRole.ADMIN.getId()).scope(assignment.getScope()).build();
    }

    private static Access.WithRole asKey(String ownerRoleId, AccessLevels levels, CustomerScope scope) {
        if (BuiltInRole.OWNER.getId().equals(ownerRoleId)) {
            return new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.ADMIN.getId(),
                    BuiltInRole.ADMIN.getTemplateLevels(), CustomerScope.allCustomers());
        }
        return new Access.WithRole(PrincipalType.API_KEY, ownerRoleId, levels, scope);
    }

    private static boolean isWithin(Access.WithRole key, Access.WithRole owner) {
        return key.levels().isWithin(owner.levels()) && key.scope().isWithin(owner.scope());
    }

    private static <E extends Enum<E>> Optional<E> enumOf(Class<E> type, String name) {
        if (name == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Enum.valueOf(type, name));
        } catch (IllegalArgumentException unknown) {
            return Optional.empty();
        }
    }
}
