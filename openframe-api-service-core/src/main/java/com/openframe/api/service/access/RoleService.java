package com.openframe.api.service.access;

import com.openframe.access.AccessCacheInvalidation;
import com.openframe.access.AccessMapper;
import com.openframe.api.dto.access.CreateRoleCommand;
import com.openframe.api.dto.access.RoleHolders;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.dto.access.UpdateRoleCommand;
import com.openframe.api.exception.LevelDependencyException;
import com.openframe.api.exception.RoleConflictException;
import com.openframe.api.exception.RoleNotFoundException;
import com.openframe.audit.AuditCall;
import com.openframe.audit.Audited;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.access.Role;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.user.InvitationStatus;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.access.RoleHolderCount;
import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.InvitationRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.LevelDependencies;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.ROLE_CREATE;
import static com.openframe.data.document.audit.AuditAction.ROLE_DELETE;
import static com.openframe.data.document.audit.AuditAction.ROLE_UPDATE;

/**
 * The tenant's roles (design doc #55, section 3): Owner and Admin locked in code, Technician and Read-only from
 * their code template until the tenant edits them, and up to 50 custom roles. Who may change what is decided by
 * the {@code grantRules} bean on the operation; this service checks the role itself (name, limit, dependencies,
 * version, holders).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoleService {

    /** Custom roles per tenant (design doc #55, section 3). */
    public static final int MAX_CUSTOM_ROLES = 50;

    /** The names shown for the built-in roles; a custom role cannot take one of them. */
    private static final Map<BuiltInRole, String> BUILT_IN_NAMES = new EnumMap<>(Map.of(
            BuiltInRole.OWNER, "Owner",
            BuiltInRole.ADMIN, "Admin",
            BuiltInRole.TECHNICIAN, "Technician",
            BuiltInRole.READ_ONLY, "Read-only"));

    /** The descriptions shown for the built-in roles. */
    private static final Map<BuiltInRole, String> BUILT_IN_DESCRIPTIONS = new EnumMap<>(Map.of(
            BuiltInRole.OWNER, "Everything, including billing and transferring ownership",
            BuiltInRole.ADMIN, "Everything except transferring ownership",
            BuiltInRole.TECHNICIAN, "Day-to-day work on devices, scripts, tickets and Mingo",
            BuiltInRole.READ_ONLY, "Sees everything, changes nothing"));

    /** The roles offered while the roles flag is off: today's two. */
    private static final List<BuiltInRole> ROLES_WHEN_OFF = List.of(BuiltInRole.OWNER, BuiltInRole.ADMIN);

    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final InvitationRepository invitationRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final StoredRoles storedRoles;
    private final TenantIdProvider tenantIdProvider;
    private final RolesFeature rolesFeature;
    private final AuditedMethodRunner auditedMethodRunner;
    private final ObjectProvider<AccessCacheInvalidation> cacheInvalidation;
    private final ObjectProvider<RoleChangeListener> roleChangeListeners;

    /**
     * The roles of the tenant: the four built-in ones, then the custom ones by name. With the roles flag off,
     * only Owner and Admin.
     */
    public List<RoleView> listRoles() {
        if (!rolesFeature.isEnabled()) {
            return ROLES_WHEN_OFF.stream().map(this::builtInView).toList();
        }
        String tenantId = tenantIdProvider.getTenantId();
        List<RoleView> roles = new ArrayList<>();
        for (BuiltInRole builtIn : BuiltInRole.values()) {
            roles.add(builtInView(builtIn));
        }
        roleRepository.findByTenantIdOrderByNameAsc(tenantId).stream()
                .filter(RoleService::isCustom)
                .map(this::customView)
                .forEach(roles::add);
        return roles;
    }

    /**
     * One role by id.
     *
     * @throws RoleNotFoundException for an unknown id, or a role below Admin while the roles flag is off
     */
    public RoleView requireRole(String roleId) {
        return findOffered(roleId).orElseThrow(() -> new RoleNotFoundException(roleId));
    }

    /** One role by id; empty for an unknown id, or a role below Admin while the roles flag is off. */
    private Optional<RoleView> findOffered(String roleId) {
        if (!StringUtils.hasText(roleId)) {
            return Optional.empty();
        }
        Optional<BuiltInRole> builtIn = BuiltInRole.byId(roleId);
        if (builtIn.isPresent()) {
            return builtIn.filter(this::isOffered).map(this::builtInView);
        }
        if (!rolesFeature.isEnabled()) {
            return Optional.empty();
        }
        return storedRoles.byId(tenantIdProvider.getTenantId(), roleId).map(this::customView);
    }

    /**
     * The roles people, invitations and keys hold, by id, whatever the roles flag, so a row always names its
     * role; an id with no role (deleted, or no role at all) is left out. One read of the stored roles at most.
     */
    public Map<String, RoleView> describeRoles(Collection<String> roleIds) {
        Map<String, RoleView> roles = new HashMap<>();
        for (String roleId : roleIds) {
            BuiltInRole.byId(roleId).map(this::builtInView).ifPresent(view -> roles.put(roleId, view));
        }
        Set<String> customIds = roleIds.stream()
                .filter(StringUtils::hasText)
                .filter(roleId -> !roles.containsKey(roleId))
                .filter(roleId -> !MemberAssignment.NO_ROLE.equals(roleId))
                .collect(Collectors.toSet());
        if (!customIds.isEmpty()) {
            roleRepository.findByTenantIdOrderByNameAsc(tenantIdProvider.getTenantId()).stream()
                    .filter(RoleService::isCustom)
                    .filter(role -> customIds.contains(role.getId()))
                    .forEach(role -> roles.put(role.getId(), customView(role)));
        }
        return roles;
    }

    /**
     * The levels a role id sets, whatever the roles flag: a built-in role's (with the tenant's edits), a custom
     * role's, or none for a role that no longer exists.
     */
    public AccessLevels levelsOf(String roleId) {
        if (!StringUtils.hasText(roleId)) {
            return AccessLevels.none();
        }
        return AccessMapper.levelsOf(tenantIdProvider.getTenantId(), roleId, storedRoles);
    }

    /** Who holds a role: active people, open invitations and API keys. */
    public RoleHolders holdersOf(String roleId) {
        return holdersOf(List.of(roleId)).get(roleId);
    }

    /**
     * Who holds each of the roles, in three grouped counts whatever the number of roles; every id asked for has
     * an entry, zero when nobody holds it.
     */
    public Map<String, RoleHolders> holdersOf(Collection<String> roleIds) {
        String tenantId = tenantIdProvider.getTenantId();
        Map<String, Long> users = byRole(userRepository.countHoldersByRole(tenantId, roleIds,
                UserStatus.ACTIVE.name()));
        Map<String, Long> invitations = byRole(invitationRepository.countHoldersByRole(tenantId, roleIds,
                InvitationStatus.PENDING.name()));
        Map<String, Long> apiKeys = byRole(apiKeyRepository.countHoldersByRole(tenantId, roleIds));
        Map<String, RoleHolders> holders = new HashMap<>();
        for (String roleId : roleIds) {
            holders.put(roleId, new RoleHolders(users.getOrDefault(roleId, 0L),
                    invitations.getOrDefault(roleId, 0L), apiKeys.getOrDefault(roleId, 0L)));
        }
        return holders;
    }

    private static Map<String, Long> byRole(List<RoleHolderCount> counts) {
        return counts.stream().collect(Collectors.toMap(RoleHolderCount::getRoleId, RoleHolderCount::getCount));
    }

    /**
     * A new custom role.
     *
     * @throws RoleConflictException     when roles are off, the name is taken or the tenant has 50 custom roles
     * @throws LevelDependencyException when a level lacks the level it needs
     */
    @Audited(action = ROLE_CREATE, targetId = "#result.id", targetName = "#command.name()")
    public RoleView createRole(CreateRoleCommand command) {
        requireEnabled();
        String tenantId = tenantIdProvider.getTenantId();
        String name = requireName(command.name());
        requireNameFree(tenantId, name);
        if (roleRepository.countByTenantIdAndOverridesIsNull(tenantId) >= MAX_CUSTOM_ROLES) {
            throw RoleConflictException.limit(MAX_CUSTOM_ROLES);
        }
        String template = requireTemplate(command.template());
        AccessLevels levels = requireValid(command.levels() != null ? command.levels() : templateLevels(template));
        Role role = Role.builder()
                .tenantId(tenantId)
                .name(name)
                .description(descriptionOf(command.description()))
                .template(template)
                .levels(stored(levels))
                .build();
        return customView(save(role, name));
    }

    /**
     * Edits a custom role, or Technician or Read-only (stored as the tenant's override on the first edit).
     * People holding the role get the new levels on their next request.
     *
     * @throws RoleConflictException     when roles are off, the role is locked, the name is taken or the version
     *                                   is stale
     * @throws LevelDependencyException when a level lacks the level it needs
     */
    public RoleView updateRole(UpdateRoleCommand command) {
        requireEnabled();
        RoleView before = requireRole(command.id());
        AuditCall auditCall = AuditCall.of(ROLE_UPDATE, command.id())
                .withCompare(false)
                .withTargetNameOf(_ -> before.name())
                .withChangesFromResult(after -> changes(before, (RoleView) after));
        RoleView updated = auditedMethodRunner.run(auditCall, () -> applyUpdate(before, command));
        roleChanged(updated.id());
        return updated;
    }

    /**
     * Deletes a custom role nobody holds (PM, comment #204: no move-to dialog).
     *
     * @throws RoleConflictException when roles are off, the role is built-in, or someone holds it
     */
    @Audited(action = ROLE_DELETE, targetId = "#roleId")
    public void deleteRole(String roleId) {
        requireEnabled();
        if (BuiltInRole.byId(roleId).isPresent()) {
            throw RoleConflictException.locked("A built-in role cannot be deleted");
        }
        String tenantId = tenantIdProvider.getTenantId();
        Role role = storedRoles.byId(tenantId, roleId).orElseThrow(() -> new RoleNotFoundException(roleId));
        RoleHolders holders = holdersOf(role.getId());
        if (!holders.isEmpty()) {
            throw RoleConflictException.inUse(holders.users(), holders.invitations(), holders.apiKeys());
        }
        roleRepository.deleteByTenantIdAndId(tenantId, role.getId());
        log.info("Deleted role {} of tenant {}", role.getId(), tenantId);
        roleChanged(role.getId());
    }

    private RoleView applyUpdate(RoleView before, UpdateRoleCommand command) {
        if (before.locked()) {
            throw RoleConflictException.locked("Owner and Admin cannot be edited");
        }
        return before.builtIn() ? updateBuiltIn(before, command) : updateCustom(command);
    }

    /** Technician or Read-only: only the levels change; the first edit stores the override. */
    private RoleView updateBuiltIn(RoleView before, UpdateRoleCommand command) {
        if (isRenamed(before, command)) {
            throw RoleConflictException.locked("A built-in role keeps its name and description");
        }
        String tenantId = tenantIdProvider.getTenantId();
        Optional<Role> stored = storedRoles.overrideOf(tenantId, before.id());
        requireVersion(stored.map(Role::getVersion).orElse(null), command.version());
        if (command.levels() == null) {
            return before;
        }
        Role role = stored.orElseGet(() -> Role.builder()
                .tenantId(tenantId)
                .name(before.name())
                .template(before.id())
                .overrides(before.id())
                .build());
        role.setLevels(stored(requireValid(command.levels())));
        save(role, before.name());
        return BuiltInRole.byId(before.id()).map(this::builtInView).orElse(before);
    }

    private RoleView updateCustom(UpdateRoleCommand command) {
        String tenantId = tenantIdProvider.getTenantId();
        Role role = storedRoles.byId(tenantId, command.id())
                .orElseThrow(() -> new RoleNotFoundException(command.id()));
        requireVersion(role.getVersion(), command.version());
        if (command.name() != null) {
            String name = requireName(command.name());
            if (!name.equalsIgnoreCase(role.getName())) {
                requireNameFree(tenantId, name);
            }
            role.setName(name);
        }
        if (command.description() != null) {
            role.setDescription(descriptionOf(command.description()));
        }
        if (command.levels() != null) {
            role.setLevels(stored(requireValid(command.levels())));
        }
        return customView(save(role, role.getName()));
    }

    /** Evicts every cached access of the tenant and tells the listeners (API keys now wider than their owner). */
    private void roleChanged(String roleId) {
        String tenantId = tenantIdProvider.getTenantId();
        cacheInvalidation.ifAvailable(invalidation -> invalidation.tenantChanged(tenantId));
        roleChangeListeners.orderedStream().forEach(listener -> listener.roleChanged(tenantId, roleId));
    }

    private Role save(Role role, String name) {
        try {
            return roleRepository.save(role);
        } catch (OptimisticLockingFailureException stale) {
            throw RoleConflictException.versionConflict();
        } catch (DuplicateKeyException taken) {
            throw RoleConflictException.nameTaken(name);
        }
    }

    private void requireEnabled() {
        if (!rolesFeature.isEnabled()) {
            throw RoleConflictException.notEnabled();
        }
    }

    private boolean isOffered(BuiltInRole role) {
        return rolesFeature.isEnabled() || ROLES_WHEN_OFF.contains(role);
    }

    private static String requireName(String name) {
        if (!StringUtils.hasText(name)) {
            throw new IllegalArgumentException("A role needs a name");
        }
        return name.trim();
    }

    /** The name is neither a built-in role's nor another stored role's, ignoring case. */
    private void requireNameFree(String tenantId, String name) {
        Predicate<String> sameName = name::equalsIgnoreCase;
        boolean builtInName = BUILT_IN_NAMES.values().stream().anyMatch(sameName);
        boolean taken = builtInName || roleRepository.existsByTenantIdAndName(tenantId, name);
        if (taken) {
            throw RoleConflictException.nameTaken(name);
        }
    }

    /** A built-in role other than Owner, or null. */
    private static String requireTemplate(String template) {
        if (!StringUtils.hasText(template)) {
            return null;
        }
        BuiltInRole role = BuiltInRole.byId(template)
                .filter(builtIn -> builtIn != BuiltInRole.OWNER)
                .orElseThrow(() -> new IllegalArgumentException("A template is Admin, Technician or Read-only"));
        return role.getId();
    }

    private AccessLevels templateLevels(String template) {
        if (template == null) {
            return AccessLevels.none();
        }
        return AccessMapper.levelsOf(tenantIdProvider.getTenantId(), template, storedRoles);
    }

    /** The levels, when every dependency is met. */
    private static AccessLevels requireValid(AccessLevels levels) {
        List<LevelDependencies.Dependency> unmet = LevelDependencies.unmet(levels);
        if (!unmet.isEmpty()) {
            throw new LevelDependencyException(unmet);
        }
        return levels;
    }

    private static void requireVersion(Long stored, Long sent) {
        if (!Objects.equals(stored, sent)) {
            throw RoleConflictException.versionConflict();
        }
    }

    private static boolean isRenamed(RoleView before, UpdateRoleCommand command) {
        boolean renamed = command.name() != null && !command.name().trim().equals(before.name());
        boolean redescribed = command.description() != null && !command.description().equals(before.description());
        return renamed || redescribed;
    }

    private static String descriptionOf(String description) {
        return StringUtils.hasText(description) ? description.trim() : null;
    }

    /** Every area by name, None included: an edited built-in keeps its edits and takes code defaults only for new areas. */
    private static Map<String, String> stored(AccessLevels levels) {
        Map<String, String> stored = new LinkedHashMap<>();
        for (Area area : Area.values()) {
            stored.put(area.name(), levels.level(area).name());
        }
        return stored;
    }

    private static boolean isCustom(Role role) {
        return role.getOverrides() == null;
    }

    private RoleView builtInView(BuiltInRole role) {
        boolean templateOnly = role.isLocked() || !rolesFeature.isEnabled();
        Optional<Role> stored = templateOnly
                ? Optional.empty()
                : storedRoles.overrideOf(tenantIdProvider.getTenantId(), role.getId());
        return RoleView.builder()
                .id(role.getId())
                .name(BUILT_IN_NAMES.get(role))
                .description(BUILT_IN_DESCRIPTIONS.get(role))
                .builtIn(true)
                .locked(role.isLocked())
                .levels(stored.map(override -> AccessMapper.parse(override.getLevels(), role.getTemplateLevels()))
                        .orElse(role.getTemplateLevels()))
                .version(stored.map(Role::getVersion).orElse(null))
                .updatedAt(stored.map(Role::getUpdatedAt).orElse(null))
                .build();
    }

    private RoleView customView(Role role) {
        return RoleView.builder()
                .id(role.getId())
                .name(role.getName())
                .description(role.getDescription())
                .builtIn(false)
                .locked(false)
                .template(role.getTemplate())
                .levels(AccessMapper.parse(role.getLevels(), AccessLevels.none()))
                .version(role.getVersion())
                .updatedAt(role.getUpdatedAt())
                .build();
    }

    /** What an edit changed, for the audit event. */
    private static Map<String, AuditChange> changes(RoleView before, RoleView after) {
        Map<String, AuditChange> changes = new LinkedHashMap<>();
        if (after == null) {
            return changes;
        }
        putIfChanged(changes, "name", before.name(), after.name());
        putIfChanged(changes, "description", before.description(), after.description());
        putIfChanged(changes, "levels", levelNames(before.levels()), levelNames(after.levels()));
        return changes;
    }

    private static void putIfChanged(Map<String, AuditChange> changes, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            changes.put(field, new AuditChange(before, after));
        }
    }

    /** {@code DEVICES=MANAGE}, one per area above None. */
    private static List<String> levelNames(AccessLevels levels) {
        return levels.asMap().entrySet().stream()
                .map(entry -> entry.getKey().name() + "=" + entry.getValue().name())
                .toList();
    }
}
