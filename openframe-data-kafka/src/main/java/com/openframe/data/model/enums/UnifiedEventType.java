package com.openframe.data.model.enums;

import lombok.Getter;

@Getter
public enum UnifiedEventType {
    // Authentication events
    LOGIN(Severity.INFO, "User logged in"),
    LOGOUT(Severity.INFO, "User logged out"),
    LOGIN_FAILED(Severity.WARNING, "Failed login attempt"),
    PASSWORD_CHANGED(Severity.INFO, "User password changed"),
    SESSION_EXPIRED(Severity.INFO, "User session expired"),

    // Device management events
    DEVICE_ONLINE(Severity.INFO, "Device is online"),
    DEVICE_OFFLINE(Severity.INFO, "Device is offline"),
    DEVICE_REGISTERED(Severity.INFO, "Device registered"),
    DEVICE_UPDATED(Severity.INFO, "Device details updated"),
    DEVICE_DELETED(Severity.INFO, "Device deleted"),

    // User management events
    USER_CREATED(Severity.INFO, "User account created"),
    USER_UPDATED(Severity.INFO, "User account updated"),
    USER_DELETED(Severity.INFO, "User account deleted"),
    USER_ROLE_CHANGED(Severity.INFO, "User roles changed"),

    // Script and automation events
    SCRIPT_EXECUTION_STARTED(Severity.INFO, "Script execution started"),
    SCRIPT_EXECUTED(Severity.INFO, "Script executed"),
    SCRIPT_FAILED(Severity.ERROR, "Script execution failed"),
    SCRIPT_CREATED(Severity.INFO, "Script created"),
    SCRIPT_UPDATED(Severity.INFO, "Script updated"),

    //Task events
    TASK_EXECUTION_STARTED(Severity.INFO, "Task execution started"),
    TASK_CREATED(Severity.INFO, "Task created"),
    TASK_EXECUTED(Severity.INFO, "Task executed"),
    TASK_FAILED(Severity.ERROR, "Task execution failed"),
    TASK_UPDATED(Severity.INFO, "Task updated"),

    COMMAND_RUN_STARTED(Severity.INFO, "Command run started"),
    COMMAND_RUN_FINISHED(Severity.INFO, "Command run finished"),

    // Policy and compliance events
    POLICY_APPLIED(Severity.INFO, "Policy applied"),
    POLICY_VIOLATION(Severity.WARNING, "Policy violation detected"),
    COMPLIANCE_CHECK(Severity.INFO, "Compliance check performed"),

    // File and data events
    FILE_TRANSFER(Severity.INFO, "File transfer completed"),
    FILE_UPLOADED(Severity.INFO, "File uploaded"),
    FILE_DOWNLOADED(Severity.INFO, "File downloaded"),
    FILE_DELETED(Severity.INFO, "File deleted"),
    FILE_OPERATION(Severity.INFO, "File operation performed"),
    FILE_BATCH_UPLOAD(Severity.INFO, "Batch file upload started"),

    // Remote access events
    REMOTE_SESSION_START(Severity.INFO, "Remote session started"),
    REMOTE_SESSION_END(Severity.INFO, "Remote session ended"),
    REMOTE_SESSION_FAILED(Severity.INFO, "Remote session failed"),
    REMOTE_RECORDING_COMPLETED(Severity.INFO, "Remote session recording completed"),
    REMOTE_SESSION_EVENT(Severity.INFO, "Remote session event"),
    REMOTE_SESSION_STATS_UPDATED(Severity.INFO, "Remote session stats updated"),
    REMOTE_SESSION_DELETED(Severity.INFO, "Remote session deleted"),
    REMOTE_CLIPBOARD_COPIED(Severity.INFO, "Clipboard copied from the remote device"),
    REMOTE_CLIPBOARD_PASTED(Severity.INFO, "Clipboard pasted to the remote device"),

    // Monitoring and alerting events
    ALERT_TRIGGERED(Severity.INFO, "Alert triggered"),
    ALERT_RESOLVED(Severity.INFO, "Alert resolved"),
    MONITORING_CHECK_CREATED(Severity.INFO, "Monitoring check created"),
    MONITORING_CHECK_FAILED(Severity.ERROR, "Monitoring check failed"),

    // System events
    SYSTEM_STARTUP(Severity.INFO, "System startup"),
    SYSTEM_SHUTDOWN(Severity.WARNING, "System shutdown"),
    SYSTEM_START(Severity.INFO, "System started"),
    SYSTEM_MONITORING(Severity.INFO, "System monitoring"),
    SYSTEM_STATUS(Severity.INFO, "System status update"),
    SYSTEM_ERROR(Severity.ERROR, "System error"),

    // Group events (device groups, teams, sites, etc.)
    GROUP_CREATED(Severity.INFO, "Group created"),
    GROUP_UPDATED(Severity.INFO, "Group updated"),
    GROUP_DELETED(Severity.INFO, "Group deleted"),

    // Device events
    DEVICE_HEARTBEAT(Severity.INFO, "Device heartbeat received"),
    DEVICE_SESSIONS_UPDATED(Severity.INFO, "Device sessions updated"),
    DEVICE_SYSINFO_UPDATED(Severity.INFO, "Device system information updated"),
    DEVICE_OOB_ACTIVATION_REQUESTED(Severity.INFO, "Out-of-band activation requested"),
    DEVICE_DIAGNOSTIC(Severity.INFO, "Device diagnostic message"),
    DEVICE_DISCOVERY(Severity.INFO, "Device discovery"),

    // User group events
    USER_GROUP_CREATED(Severity.INFO, "User group created"),
    USER_GROUP_CHANGED(Severity.INFO, "User group changed"),
    USER_GROUP_DELETED(Severity.INFO, "User group deleted"),

    // UI & session events
    USER_UI_CUSTOM_EVENT(Severity.INFO, "User interface custom event"),
    USER_LOGIN_TOKEN_ADDED(Severity.INFO, "User login token added"),
    USER_LOGIN_TOKEN_CHANGED(Severity.INFO, "User login token changed"),
    USER_SESSION_ENDED(Severity.INFO, "User session ended"),
    SESSION_COUNT_UPDATED(Severity.INFO, "Session count updated"),

    // Configuration and settings events
    CONFIGURATION_UPDATED(Severity.INFO, "Configuration updated"),
    CONFIGURATION_CREATED(Severity.INFO, "Configuration created"),
    CONFIGURATION_DELETED(Severity.INFO, "Configuration deleted"),

    // Profile management events
    PROFILE_CREATED(Severity.INFO, "Profile created"),
    PROFILE_UPDATED(Severity.INFO, "Profile updated"),
    PROFILE_DELETED(Severity.INFO, "Profile deleted"),
    PROFILE_APPLIED(Severity.INFO, "Profile applied"),

    // Pack management events
    PACK_CREATED(Severity.INFO, "Pack created"),
    PACK_UPDATED(Severity.INFO, "Pack updated"),
    PACK_DELETED(Severity.INFO, "Pack deleted"),
    PACK_APPLIED(Severity.INFO, "Pack applied"),

    // Query events
    QUERY_CREATED(Severity.INFO, "Query created"),
    QUERY_UPDATED(Severity.INFO, "Query updated"),
    QUERY_DELETED(Severity.INFO, "Query deleted"),
    QUERY_EXECUTED(Severity.INFO, "Query executed"),

    // Software management events
    SOFTWARE_INSTALLED(Severity.INFO, "Software installed"),
    SOFTWARE_UNINSTALLED(Severity.INFO, "Software uninstalled"),
    SOFTWARE_CREATED(Severity.INFO, "Software created"),
    SOFTWARE_UPDATED(Severity.INFO, "Software updated"),
    SOFTWARE_DELETED(Severity.INFO, "Software deleted"),
    SOFTWARE_INSTALLATION_CANCELED(Severity.INFO, "Software installation canceled"),

    // OS update events
    OS_UPDATE_INSTALLED(Severity.INFO, "OS update installed"),
    OS_UPDATE_INSTALL_FAILED(Severity.ERROR, "OS update installation failed"),
    OS_UPDATE_UNINSTALLED(Severity.INFO, "OS update uninstalled"),
    OS_UPDATE_UNINSTALL_FAILED(Severity.ERROR, "OS update uninstallation failed"),

    // Disk encryption events
    DISK_ENCRYPTION_ENABLED(Severity.INFO, "Disk encryption enabled"),
    DISK_ENCRYPTION_DISABLED(Severity.INFO, "Disk encryption disabled"),
    DISK_ENCRYPTION_KEY_READ(Severity.WARNING, "Disk encryption key read"),
    DISK_ENCRYPTION_KEY_ESCROWED(Severity.INFO, "Disk encryption key escrowed"),

    // MDM events
    MDM_ENROLLED(Severity.INFO, "Device enrolled to MDM"),
    MDM_UNENROLLED(Severity.INFO, "Device unenrolled from MDM"),
    MDM_ENABLED(Severity.INFO, "MDM enabled"),
    MDM_DISABLED(Severity.INFO, "MDM disabled"),

    // Automation events
    AUTOMATION_ENABLED(Severity.INFO, "Automation enabled"),
    AUTOMATION_DISABLED(Severity.INFO, "Automation disabled"),
    AUTOMATION_UPDATED(Severity.INFO, "Automation updated"),

    // Host security events
    HOST_LOCK_REQUESTED(Severity.WARNING, "Host lock requested"),
    HOST_LOCKED(Severity.WARNING, "Host locked"),
    HOST_LOCK_FAILED(Severity.ERROR, "Host lock failed"),
    HOST_UNLOCKED(Severity.INFO, "Host unlocked"),
    HOST_UNLOCK_FAILED(Severity.ERROR, "Host unlock failed"),
    HOST_WIPE_REQUESTED(Severity.CRITICAL, "Host wipe requested"),
    HOST_WIPED(Severity.CRITICAL, "Host wiped"),
    HOST_WIPE_FAILED(Severity.ERROR, "Host wipe failed"),

    // Batch operations
    BATCH_OPERATION_STARTED(Severity.INFO, "Batch operation started"),
    BATCH_OPERATION_COMPLETED(Severity.INFO, "Batch operation completed"),
    BATCH_OPERATION_CANCELED(Severity.INFO, "Batch operation canceled"),

    // Integration events
    INTEGRATION_ADDED(Severity.INFO, "Integration added"),
    INTEGRATION_UPDATED(Severity.INFO, "Integration updated"),
    INTEGRATION_DELETED(Severity.INFO, "Integration deleted"),

    // Microsoft 365 directory audit events
    M365_USER_MANAGEMENT(Severity.INFO, "Microsoft 365 user management"),
    M365_GROUP_MANAGEMENT(Severity.INFO, "Microsoft 365 group management"),
    M365_APPLICATION_MANAGEMENT(Severity.INFO, "Microsoft 365 application management"),
    M365_ROLE_MANAGEMENT(Severity.WARNING, "Microsoft 365 role management"),
    M365_POLICY(Severity.INFO, "Microsoft 365 policy change"),
    M365_DIRECTORY_MANAGEMENT(Severity.INFO, "Microsoft 365 directory management"),
    M365_AUDIT_FAILURE(Severity.WARNING, "Microsoft 365 failed directory operation"),
    M365_AUDIT_OTHER(Severity.INFO, "Microsoft 365 directory audit event"),

    // Google Workspace directory audit events
    GWS_USER_MANAGEMENT(Severity.INFO, "Google Workspace user management"),
    GWS_GROUP_MANAGEMENT(Severity.INFO, "Google Workspace group management"),
    GWS_SECURITY_SETTINGS(Severity.WARNING, "Google Workspace security settings change"),
    GWS_DOMAIN_SETTINGS(Severity.INFO, "Google Workspace domain settings change"),
    GWS_DELEGATED_ADMIN(Severity.WARNING, "Google Workspace delegated admin change"),
    GWS_AUDIT_FAILURE(Severity.WARNING, "Google Workspace failed directory operation"),
    GWS_AUDIT_OTHER(Severity.INFO, "Google Workspace directory audit event"),

    IDENTITY_PROFILE_CREATED(Severity.INFO, "Profile created"),
    IDENTITY_ACCOUNT_LINKED(Severity.INFO, "Account linked"),
    IDENTITY_ACCOUNT_UNLINKED(Severity.INFO, "Account unlinked"),
    IDENTITY_CONTACT_ADDED(Severity.INFO, "Contact added"),
    IDENTITY_PROFILE_UPDATED(Severity.INFO, "Profile updated"),
    IDENTITY_CONTACT_REMOVED(Severity.INFO, "Contact removed"),
    IDENTITY_ACCOUNT_MARKED_AS_PERSON(Severity.INFO, "Account marked as a person"),
    IDENTITY_PROFILE_MARKED_NOT_A_PERSON(Severity.INFO, "Profile marked not a person"),
    IDENTITY_POSSIBLE_DUPLICATE_DISMISSED(Severity.INFO, "Possible duplicate dismissed"),
    IDENTITY_PROFILES_JOINED(Severity.INFO, "Profiles joined"),
    IDENTITY_DEVICE_PRIMARY_USER_SET(Severity.INFO, "Primary user of a device set"),
    IDENTITY_DEVICE_PRIMARY_USER_CLEARED(Severity.INFO, "Primary user of a device cleared"),
    IDENTITY_DEVICE_SPARE_SET(Severity.INFO, "Device marked as spare"),
    IDENTITY_DEVICE_SHARED_SET(Severity.INFO, "Device marked as shared"),
    IDENTITY_CLIENT_ACCOUNT_INVITED(Severity.INFO, "Person invited to sign in"),
    IDENTITY_CLIENT_INVITE_RESENT(Severity.INFO, "Invite sent again"),
    IDENTITY_CLIENT_INVITE_REVOKED(Severity.INFO, "Invite taken back"),
    IDENTITY_CLIENT_ACCOUNT_ACTIVATED(Severity.INFO, "Client account set up"),
    IDENTITY_CLIENT_ACCOUNT_CREATED_BY_SIGN_UP(Severity.INFO, "Client account created by sign-up"),
    IDENTITY_CLIENT_ACCESS_SUSPENDED(Severity.INFO, "Client access suspended"),
    IDENTITY_CLIENT_ACCESS_RESTORED(Severity.INFO, "Client access restored"),
    IDENTITY_CLIENT_ACCOUNT_LOCKED(Severity.WARNING, "Client account locked"),
    IDENTITY_CLIENT_ACCOUNT_UNLOCKED(Severity.INFO, "Client account unlocked"),
    IDENTITY_CLIENT_PASSWORD_RESET_SENT(Severity.INFO, "Password reset sent"),
    IDENTITY_CLIENT_PASSWORD_CHANGED(Severity.INFO, "Client password changed"),
    IDENTITY_SECOND_FACTOR_SET_UP(Severity.INFO, "Authenticator app set up"),
    IDENTITY_SECOND_FACTOR_RESET(Severity.INFO, "Authenticator app reset"),
    IDENTITY_RECOVERY_CODES_RENEWED(Severity.INFO, "Recovery codes renewed"),
    IDENTITY_CLIENT_SESSION_ENDED(Severity.INFO, "Client session ended"),
    IDENTITY_CLIENT_SIGNED_OUT_EVERYWHERE(Severity.INFO, "Client signed out everywhere"),
    IDENTITY_SIGN_IN_SETTING_CHANGED(Severity.INFO, "Sign-in rule changed"),
    IDENTITY_SECOND_FACTOR_TURNED_OFF(Severity.WARNING, "Second step turned off"),
    IDENTITY_CLIENT_ACCOUNT_DELETED(Severity.INFO, "Client account removed"),
    IDENTITY_CLIENT_SETUP_REMINDER_SENT(Severity.INFO, "Setup reminder sent"),

    // Unknown events
    UNKNOWN(Severity.WARNING, "Unknown event");

    private final Severity severity;
    private final String summary;

    UnifiedEventType(Severity severity, String summary) {
        this.severity = severity;
        this.summary = summary;
    }
}