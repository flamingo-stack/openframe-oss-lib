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

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;

/**
 * Turns stored documents into an {@link Access}, with no I/O of its own: the blocking resolver and the gateway's
 * reactive one share it.
 */
@Slf4j
@UtilityClass
public class AccessMapper {

    /**
     * A person, or Mingo acting for one. A person without an assignment keeps today's access: Owner or Admin
     * from the legacy roles, every customer.
     *
     * @throws AccessRefusedException for a person who is not active or a role that does not exist
     */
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

    /**
     * An API key: its own role and customers, or its owner's when it has none, never Owner (a key of the Owner
     * gets Admin) and never wider than its owner.
     *
     * @throws AccessRefusedException for a disabled or expired key, an inactive owner, or a key wider than its owner
     */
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

    /**
     * The levels a role sets. A stored role's unknown areas and levels are skipped; an edited built-in keeps the
     * code default for an area it has never seen.
     */
    public static AccessLevels levelsOf(String tenantId, String roleId, RoleLookup roles) {
        return BuiltInRole.byId(roleId)
                .map(builtIn -> builtInLevels(tenantId, builtIn, roles))
                .orElseGet(() -> customLevels(tenantId, roleId, roles));
    }

    /** A locked role's code levels, or an editable one's template with the tenant's edits laid over it. */
    private static AccessLevels builtInLevels(String tenantId, BuiltInRole builtIn, RoleLookup roles) {
        AccessLevels template = builtIn.getTemplateLevels();
        if (builtIn.isLocked()) {
            return template;
        }
        return roles.overrideOf(tenantId, builtIn.getId())
                .map(stored -> parse(stored.getLevels(), template))
                .orElse(template);
    }

    /** A custom role's stored levels; a role that doesn't exist is refused. */
    private static AccessLevels customLevels(String tenantId, String roleId, RoleLookup roles) {
        Role custom = roles.byId(tenantId, roleId)
                .orElseThrow(() -> new AccessRefusedException("role does not exist: " + roleId));
        return parse(custom.getLevels(), AccessLevels.none());
    }

    /** Stored area and level names over {@code base}; an unknown name or a level the area lacks is skipped. */
    public static AccessLevels parse(Map<String, String> stored, AccessLevels base) {
        if (stored == null) {
            return base;
        }
        Map<Area, Level> levels = new EnumMap<>(Area.class);
        levels.putAll(base.asMap());
        stored.forEach((areaName, levelName) -> putKnownLevel(levels, areaName, levelName));
        return AccessLevels.of(levels);
    }

    /** Puts a stored area and level into {@code levels} when this lib knows both; otherwise skips it. */
    private static void putKnownLevel(Map<Area, Level> levels, String areaName, String levelName) {
        Optional<Map.Entry<Area, Level>> known = knownLevel(areaName, levelName);
        known.ifPresentOrElse(entry -> levels.put(entry.getKey(), entry.getValue()),
                () -> log.debug("Skipping stored level {}={} unknown to this lib", areaName, levelName));
    }

    /** The area and level a stored pair names, when this lib knows both and the area has that level. */
    private static Optional<Map.Entry<Area, Level>> knownLevel(String areaName, String levelName) {
        return enumOf(Area.class, areaName).flatMap(area -> enumOf(Level.class, levelName)
                .filter(area::canSet)
                .map(level -> Map.entry(area, level)));
    }

    /** All customers for none stored or {@code ALL}, otherwise the listed organizations. */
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

    private static Access.WithRole legacy(PrincipalType type, User user) {
        BuiltInRole role = user.getRoles().contains(UserRole.OWNER) ? BuiltInRole.OWNER : BuiltInRole.ADMIN;
        return new Access.WithRole(type, role.getId(), role.getTemplateLevels(), CustomerScope.allCustomers());
    }

    private static Access.WithRole withRole(PrincipalType type, String tenantId, AccessAssignment assignment,
                                            RoleLookup roles) {
        String roleId = assignment.getRoleId();
        AccessLevels levels = levelsOf(tenantId, roleId, roles);
        boolean locked = BuiltInRole.byId(roleId).map(BuiltInRole::isLocked).orElse(false);
        CustomerScope scope = locked ? CustomerScope.allCustomers() : scopeOf(assignment.getScope());
        return new Access.WithRole(type, roleId, levels, scope);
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
