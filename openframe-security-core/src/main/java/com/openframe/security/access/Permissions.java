package com.openframe.security.access;

/**
 * Every permission as a compile-time constant, so annotations can name it:
 * {@code @RequiresPermission(Permissions.DEVICES_MANAGE)}.
 *
 * <p>Each constant is {@link Area#permission(Level)} spelled out; {@code PermissionCatalogueTest} fails the build when
 * the two drift apart. {@code _MANAGE} implies {@code _VIEW} through {@link AccessRoleHierarchy}, so an
 * operation that reads names only the View permission. Each constant is the authority for its area at that
 * level, e.g. {@code DEVICES_MANAGE} = Manage on {@link Area#DEVICES}.
 */
public final class Permissions {

    public static final String DEVICES_VIEW = "DEVICES_VIEW";
    public static final String DEVICES_MANAGE = "DEVICES_MANAGE";
    public static final String REMOTE_SESSIONS_VIEW = "REMOTE_SESSIONS_VIEW";
    public static final String REMOTE_SESSIONS_MANAGE = "REMOTE_SESSIONS_MANAGE";
    public static final String UNATTENDED_ACCESS_MANAGE = "UNATTENDED_ACCESS_MANAGE";
    public static final String SOFTWARE_VIEW = "SOFTWARE_VIEW";
    public static final String SOFTWARE_MANAGE = "SOFTWARE_MANAGE";
    public static final String INCIDENTS_VIEW = "INCIDENTS_VIEW";
    public static final String INCIDENTS_MANAGE = "INCIDENTS_MANAGE";

    public static final String SCRIPT_LIBRARY_VIEW = "SCRIPT_LIBRARY_VIEW";
    public static final String SCRIPT_LIBRARY_MANAGE = "SCRIPT_LIBRARY_MANAGE";
    public static final String SCRIPT_RUNS_VIEW = "SCRIPT_RUNS_VIEW";
    public static final String SCRIPT_RUNS_MANAGE = "SCRIPT_RUNS_MANAGE";
    public static final String MONITORING_VIEW = "MONITORING_VIEW";
    public static final String MONITORING_MANAGE = "MONITORING_MANAGE";

    public static final String TICKETS_VIEW = "TICKETS_VIEW";
    public static final String TICKETS_MANAGE = "TICKETS_MANAGE";
    public static final String TIME_ENTRIES_VIEW = "TIME_ENTRIES_VIEW";
    public static final String TIME_ENTRIES_MANAGE = "TIME_ENTRIES_MANAGE";
    public static final String TIME_APPROVAL_MANAGE = "TIME_APPROVAL_MANAGE";
    public static final String KNOWLEDGE_BASE_VIEW = "KNOWLEDGE_BASE_VIEW";
    public static final String KNOWLEDGE_BASE_MANAGE = "KNOWLEDGE_BASE_MANAGE";

    public static final String CUSTOMERS_VIEW = "CUSTOMERS_VIEW";
    public static final String CUSTOMERS_MANAGE = "CUSTOMERS_MANAGE";
    public static final String CLOUD_TENANTS_VIEW = "CLOUD_TENANTS_VIEW";
    public static final String CLOUD_TENANTS_MANAGE = "CLOUD_TENANTS_MANAGE";
    public static final String USERS_AND_ROLES_VIEW = "USERS_AND_ROLES_VIEW";
    public static final String USERS_AND_ROLES_MANAGE = "USERS_AND_ROLES_MANAGE";
    public static final String API_KEYS_VIEW = "API_KEYS_VIEW";
    public static final String API_KEYS_MANAGE = "API_KEYS_MANAGE";
    public static final String SETTINGS_VIEW = "SETTINGS_VIEW";
    public static final String SETTINGS_MANAGE = "SETTINGS_MANAGE";
    public static final String AUDIT_LOG_VIEW = "AUDIT_LOG_VIEW";
    public static final String AUDIT_LOG_MANAGE = "AUDIT_LOG_MANAGE";
    public static final String BILLING_VIEW = "BILLING_VIEW";
    public static final String BILLING_MANAGE = "BILLING_MANAGE";

    public static final String MINGO_VIEW = "MINGO_VIEW";
    public static final String MINGO_MANAGE = "MINGO_MANAGE";

    /**
     * Held by the Owner only: transferring ownership. Admin has every area at Manage but not this. Named apart
     * from the legacy {@code OWNER} role claim, so no token issued today passes it.
     */
    public static final String OWNERSHIP_TRANSFER = "OWNERSHIP_TRANSFER";

    private Permissions() {
    }
}
