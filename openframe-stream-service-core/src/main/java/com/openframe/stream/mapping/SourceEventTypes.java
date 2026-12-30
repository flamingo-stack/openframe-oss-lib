package com.openframe.stream.mapping;

/**
 * Constants for source event types from integrated tools.
 * Organized by tool and event category for better maintainability.
 */
public interface SourceEventTypes {

    /**
     * OpenFrame native RMM event types.
     */
    interface Rmm {

        String CMD_RUN_FINISHED = "cmd_run.finished";
        String SCRIPT_RUN_FINISHED = "script_run.finished";
        String SCRIPT_RUN_FAILED = "script_run.failed";
        String OS_UPDATE_INSTALLED = "os_update.installed";
        String OS_UPDATE_INSTALL_FAILED = "os_update.install_failed";
        String OS_UPDATE_UNINSTALLED = "os_update.uninstalled";
        String OS_UPDATE_UNINSTALL_FAILED = "os_update.uninstall_failed";
    }

    /**
     * MeshCentral event types
     */
    interface MeshCentral {
        
        // Server events
        String SERVER_STARTED = "server.started";
        String SERVER_STOPPED = "server.stopped";
        
        // User events
        String USER_LOGIN = "user.login";
        String USER_LOGOUT = "user.logout";
        String USER_PASSCHANGE = "user.passchange";
        String USER_ACCOUNTCREATE = "user.accountcreate";
        String USER_ACCOUNTREMOVE = "user.accountremove";
        String USER_ACCOUNTCHANGE = "user.accountchange";
        String USER_LOGIN_TOKEN_CHANGED = "user.loginTokenChanged";
        String USER_LOGIN_TOKEN_ADDED = "user.loginTokenAdded";
        String USER_UI_CUSTOM_EVENT = "user.uicustomevent";
        String USER_END_SESSION = "user.endsession";
        String AUTH_FAIL = "authfail";
        String TWO_FACTOR_RESPONSE = "2fadev.2faresponse";

        // Mesh/Group events
        String MESH_DELETE = "mesh.deletemesh";
        String MESH_CHANGE = "mesh.meshchange";
        String MESH_CREATE = "mesh.createmesh";
        
        // Node/Device events
        String NODE_ADD = "node.addnode";
        String NODE_CHANGE = "node.changenode";
        String NODE_REMOVE = "node.removenode";
        String NODE_DEVICE_SESSIONS = "node.devicesessions";
        String NODE_SYSINFO_HASH = "node.sysinfohash";
        String NODE_AMT_ACTIVATE = "node.amtactivate";
        String NODE_DIAGNOSTIC = "node.diagnostic";
        String NODE_AGENT_LOG = "node.agentlog";
        String NODE_BATCH_UPLOAD = "node.batchupload";
        String NODE_SESSION_COMPRESSION = "node.sessioncompression";
        String NODE_RUN_COMMANDS = "node.runcommands";
        String NODE_TURN_ON = "node.turnon";
        String NODE_TURN_OFF = "node.turnoff";
        String NODE_MESH_CHANGE = "node.nodemeshchange";
        String NODE_DEVICE_SHARE_ADD = "node.addedDeviceShare";
        String NODE_DEVICE_SHARE_REMOVE = "node.removedDeviceShare";
        String NODE_DEVICE_SHARE_UPDATE = "node.deviceShareUpdate";
        int AGENT_LOG_CLIPBOARD_GET = 21;
        int AGENT_LOG_CLIPBOARD_SET = 22;
        
        // Relay events
        String RELAY_LOG = "relay.relaylog";
        String RELAY_RECORDING = "relay.recording";
        
        // User group events
        String UGRP_USERGROUP_CHANGE = "ugrp.usergroupchange";
        String UGRP_CREATE_USERGROUP = "ugrp.createusergroup";
        String UGRP_DELETE_USERGROUP = "ugrp.deleteusergroup";
        
        // Standalone events (without etype)
        String SCAN_AMT_DEVICE = "scanamtdevice";
        String SERVER_TIMELINE_STATS = "servertimelinestats";
        String WS_SESSION_COUNT = "wssessioncount";

        // Message ids: sign-in
        int LOGIN = 107;
        int LOGIN_WRONG_SECOND_FACTOR = 108;
        int LOGIN_ACCOUNT_LOCKED = 109;
        int LOGIN_INVALID = 110;
        int LOGIN_DENIED = 155;

        // Message ids: accounts
        int ACCOUNT_REMOVED = 63;
        int ACCOUNT_CREATED_WITH_USERNAME = 64;
        int ACCOUNT_CREATED_WITH_EMAIL = 65;
        int ACCOUNT_CREATED_WITH_NAME = 128;
        int ACCOUNT_CHANGED = 66;
        int ACCOUNT_PASSWORD_CHANGED = 74;
        int ACCOUNT_CREDENTIALS_CHANGED = 75;
        int ACCOUNT_LANGUAGE_CHANGED = 3;
        int ACCOUNT_DISPLAY_NAME_CHANGED = 127;
        int ACCOUNT_DISPLAY_NAME_REMOVED = 129;
        int ACCOUNT_NOTIFICATIONS_CHANGED = 130;
        int ACCOUNT_LDAP_SYNC_ENABLED = 154;
        int PHONE_NUMBER_VERIFIED = 96;
        int PHONE_NUMBER_REMOVED = 97;
        int MESSAGING_ACCOUNT_VERIFIED = 156;
        int MESSAGING_ACCOUNT_REMOVED = 157;
        int LOGIN_TOKEN_ADDED = 115;

        // Message ids: two-factor authentication
        int EMAIL_2FA_ENABLED = 88;
        int EMAIL_2FA_DISABLED = 89;
        int AUTHENTICATOR_APP_ADDED = 90;
        int AUTHENTICATOR_APP_REMOVED = 91;
        int BACKUP_CODES_GENERATED = 92;
        int BACKUP_CODES_CLEARED = 93;
        int SECURITY_KEY_ADDED = 95;
        int SECURITY_KEY_REMOVED = 94;
        int PUSH_AUTH_DEVICE_ADDED = 113;
        int PUSH_AUTH_DEVICE_REMOVED = 114;
        int DUO_2FA_ENABLED = 160;
        int DUO_2FA_DISABLED = 161;

        // Message ids: access rights
        int DEVICE_RIGHTS_REMOVED = 60;
        int DEVICE_RIGHTS_CHANGED = 61;
        int USER_DEVICE_RIGHTS_REMOVED = 81;
        int USER_DEVICE_RIGHTS_CHANGED = 82;
        int ACCOUNT_DEVICE_RIGHTS_REMOVED = 86;
        int USER_GROUP_MEMBERSHIP_CHANGED = 67;
        int DEVICE_GROUP_MEMBERSHIP_CHANGED = 78;
        int USER_GROUP_ADDED_TO_DEVICE_GROUP = 68;
        int USER_GROUP_REMOVED_FROM_DEVICE_GROUP = 70;
        int USER_REMOVED_FROM_USER_GROUP = 72;
        int USER_REMOVED_FROM_DEVICE_GROUP = 83;

        // Message ids: device groups
        int DEVICE_GROUP_CREATED_BY_AGENT = 55;
        int DEVICE_GROUP_CREATED = 76;
        int DEVICE_GROUP_UNDELETED = 56;
        int DEVICE_GROUP_CHANGED = 142;
        int DEVICE_GROUP_NOTIFICATIONS_CHANGED = 73;
        int AMT_POLICY_CHANGED = 141;
        int DEVICE_GROUP_DELETED = 77;

        // Message ids: devices
        int DEVICE_ADDED_BY_AGENT = 57;
        int DEVICE_ADDED = 84;
        int DEVICE_MOVED = 85;
        int DEVICE_CHANGED = 140;
        int DEVICE_REMOVED = 87;
        int DEVICE_RELAY_SET = 153;
        int DEVICE_RELAY_REMOVED = 152;
        int DEVICE_TURNED_ON = 132;
        int DEVICE_TURNED_OFF = 133;
        int DEVICE_POWERED_ON = 159;
        int DEVICE_SHARE_ADDED = 101;
        int DEVICE_SHARE_ADDED_UNLIMITED = 131;
        int DEVICE_SHARE_ADDED_DAILY = 138;
        int DEVICE_SHARE_ADDED_WEEKLY = 139;
        int DEVICE_SHARE_REMOVED = 102;

        // Message ids: remote sessions
        int RELAY_SESSION_STARTED = 13;
        int RELAY_SESSION_ENDED = 9;
        int TERMINAL_SESSION_STARTED = 14;
        int TERMINAL_SESSION_ENDED = 10;
        int DESKTOP_SESSION_STARTED = 15;
        int DESKTOP_SESSION_ENDED = 11;
        int FILES_SESSION_STARTED = 16;
        int FILES_SESSION_ENDED = 12;
        int LOCAL_RELAY_SESSION_STARTED = 120;
        int LOCAL_RELAY_SESSION_ENDED = 121;
        int WEB_SSH_SESSION_STARTED = 148;
        int WEB_SSH_SESSION_ENDED = 123;
        int WEB_SFTP_SESSION_STARTED = 149;
        int WEB_SFTP_SESSION_ENDED = 124;
        int WEB_RDP_SESSION_STARTED = 150;
        int WEB_RDP_SESSION_ENDED = 125;
        int WEB_VNC_SESSION_STARTED = 151;
        int WEB_VNC_SESSION_ENDED = 126;
        int MESSENGER_SESSION_STARTED = 162;
        int MESSENGER_SESSION_ENDED = 112;
        int SHARED_DESKTOP_STARTED = 145;
        int SHARED_DESKTOP_JOINED = 143;
        int SHARED_DESKTOP_LEFT = 144;
        int SHARED_DESKTOP_CLOSED = 147;
        int RECORDING_FINISHED = 146;
        int DESKTOP_SESSION_DISCONNECTED = 134;
        int TERMINAL_SESSION_DISCONNECTED = 135;
        int FILES_SESSION_DISCONNECTED = 136;
        int ROUTING_SESSION_DISCONNECTED = 137;

        // Message ids: consent of the device user
        int TERMINAL_ACCEPTED = 27;
        int TERMINAL_REJECTED = 28;
        int DESKTOP_ACCEPTED = 30;
        int DESKTOP_REJECTED = 34;
        int DESKTOP_CLOSED_BY_DEVICE_USER = 29;
        int DESKTOP_STARTED_WITH_TOAST = 35;
        int DESKTOP_STARTED_WITHOUT_NOTICE = 36;
        int DESKTOP_CONNECTION_BAR_SHOWN = 31;
        int DESKTOP_CONNECTION_BAR_FAILED = 32;
        int FILES_ACCEPTED = 40;
        int FILES_REJECTED = 41;
        int FILES_STARTED_WITH_TOAST = 42;
        int FILES_STARTED_WITHOUT_NOTICE = 43;

        // Message ids: actions on the device
        int COMMANDS_RUN = 24;
        int COMMANDS_RUN_AS_USER = 99;
        int COMMANDS_RUN_AS_USER_IF_POSSIBLE = 100;
        int CONSOLE_COMMAND_RUN = 17;
        int MESSAGE_BOX_SHOWN = 18;
        int ALERT_BOX_SHOWN = 158;
        int TOAST_SHOWN = 26;
        int PROCESS_KILLED = 19;
        int ADDRESS_OPENED = 20;
        int AMT_ACTIVATION_STARTED = 23;
        int POWER_ACTION_RUN = 25;
        int DESKTOP_INPUT_LOCKED = 53;

        // Message ids: files
        int FILE_CREATED = 164;
        int FOLDER_CREATED = 44;
        int FILE_DELETED = 45;
        int FOLDER_DELETED = 46;
        int FILES_DELETED = 47;
        int FILE_RENAMED = 48;
        int FILE_COPIED = 51;
        int FILE_MOVED = 52;
        int FILE_UPLOADED = 50;
        int FILE_UPLOADED_WITH_SIZE = 105;
        int FILES_BATCH_UPLOADED = 103;
        int FILE_DOWNLOADED = 49;
        int FILE_DOWNLOADED_WITH_SIZE = 106;
        int CORE_DUMP_DOWNLOADED = 104;

        // Message ids: agent notices
        int SESSION_COMPRESSION_REPORTED = 54;
        int AMT_ACTIVATION_REQUESTED = 58;
        int AMT_TLS_ACTIVATION_REQUESTED = 111;
        int HELP_REQUESTED = 98;
        int OLD_AGENT_VERSION = 117;
        int OUTDATED_CERTIFICATE_CHECK = 118;
        int INSECURE_TUNNELS = 119;
    }

    /**
     * Fleet MDM event types
     */
    interface Fleet {
        
        // Authentication events
        String USER_LOGGED_IN = "user_logged_in";
        String USER_FAILED_LOGIN = "user_failed_login";
        String USER_ADDED_BY_SSO = "user_added_by_sso";
        
        // User management events
        String CREATED_USER = "created_user";
        String DELETED_USER = "deleted_user";
        String CHANGED_USER_GLOBAL_ROLE = "changed_user_global_role";
        String DELETED_USER_GLOBAL_ROLE = "deleted_user_global_role";
        String CHANGED_USER_TEAM_ROLE = "changed_user_team_role";
        String DELETED_USER_TEAM_ROLE = "deleted_user_team_role";
        
        // Device enrollment events
        String FLEET_ENROLLED = "fleet_enrolled";
        String MDM_ENROLLED = "mdm_enrolled";
        String MDM_UNENROLLED = "mdm_unenrolled";
        String EDITED_ENROLL_SECRETS = "edited_enroll_secrets";
        String FAILED_ENROLLMENT_PROFILE_RENEWAL = "failed_enrollment_profile_renewal";
        
        // Activity Automations
        String ENABLED_ACTIVITY_AUTOMATIONS = "enabled_activity_automations";
        String EDITED_ACTIVITY_AUTOMATIONS = "edited_activity_automations";
        String DISABLED_ACTIVITY_AUTOMATIONS = "disabled_activity_automations";
        
        // Pack Management
        String CREATED_PACK = "created_pack";
        String EDITED_PACK = "edited_pack";
        String DELETED_PACK = "deleted_pack";
        String APPLIED_SPEC_PACK = "applied_spec_pack";
        
        // Policy Management
        String CREATED_POLICY = "created_policy";
        String EDITED_POLICY = "edited_policy";
        String DELETED_POLICY = "deleted_policy";
        String APPLIED_SPEC_POLICY = "applied_spec_policy";
        
        // Saved Query Management
        String CREATED_SAVED_QUERY = "created_saved_query";
        String EDITED_SAVED_QUERY = "edited_saved_query";
        String DELETED_SAVED_QUERY = "deleted_saved_query";
        String DELETED_MULTIPLE_SAVED_QUERY = "deleted_multiple_saved_query";
        String APPLIED_SPEC_SAVED_QUERY = "applied_spec_saved_query";

        // Label Management
        String CREATED_LABEL = "created_label";
        String EDITED_LABEL = "edited_label";
        String DELETED_LABEL = "deleted_label";
        
        // Team Management
        String CREATED_TEAM = "created_team";
        String DELETED_TEAM = "deleted_team";
        String APPLIED_SPEC_TEAM = "applied_spec_team";
        String TRANSFERRED_HOSTS = "transferred_hosts";
        
        // Agent Options
        String EDITED_AGENT_OPTIONS = "edited_agent_options";

        // Organization Settings
        String CHANGED_ORG_LOGO = "changed_org_logo";
        String DELETED_ORG_LOGO = "deleted_org_logo";
        String ENABLED_HISTORICAL_DATASET = "enabled_historical_dataset";
        String DISABLED_HISTORICAL_DATASET = "disabled_historical_dataset";
        
        // Queries
        String LIVE_QUERY = "live_query";
        String EXECUTE_SCHEDULED_QUERY = "execute_scheduled_query";
        
        // OS Version Requirements
        String EDITED_MACOS_MIN_VERSION = "edited_macos_min_version";
        String EDITED_IOS_MIN_VERSION = "edited_ios_min_version";
        String EDITED_IPADOS_MIN_VERSION = "edited_ipados_min_version";
        String EDITED_WINDOWS_UPDATES = "edited_windows_updates";
        String ENABLED_MACOS_UPDATE_NEW_HOSTS = "enabled_macos_update_new_hosts";
        String DISABLED_MACOS_UPDATE_NEW_HOSTS = "disabled_macos_update_new_hosts";
        
        // Disk Encryption
        String READ_HOST_DISK_ENCRYPTION_KEY = "read_host_disk_encryption_key";
        String ENABLED_MACOS_DISK_ENCRYPTION = "enabled_macos_disk_encryption";
        String DISABLED_MACOS_DISK_ENCRYPTION = "disabled_macos_disk_encryption";
        String ESCROWED_DISK_ENCRYPTION_KEY = "escrowed_disk_encryption_key";

        // Recovery Lock Passwords
        String ENABLED_RECOVERY_LOCK_PASSWORDS = "enabled_recovery_lock_passwords";
        String DISABLED_RECOVERY_LOCK_PASSWORDS = "disabled_recovery_lock_passwords";
        String SET_HOST_RECOVERY_LOCK_PASSWORD = "set_host_recovery_lock_password";
        String ROTATED_HOST_RECOVERY_LOCK_PASSWORD = "rotated_host_recovery_lock_password";
        String VIEWED_HOST_RECOVERY_LOCK_PASSWORD = "viewed_host_recovery_lock_password";

        // Managed Local Account
        String ENABLED_MANAGED_LOCAL_ACCOUNT = "enabled_managed_local_account";
        String DISABLED_MANAGED_LOCAL_ACCOUNT = "disabled_managed_local_account";
        String CREATED_MANAGED_LOCAL_ACCOUNT = "created_managed_local_account";
        String READ_MANAGED_LOCAL_ACCOUNT = "read_managed_local_account";
        String ROTATED_MANAGED_LOCAL_ACCOUNT_PASSWORD = "rotated_managed_local_account_password";
        String FAILED_TO_ROTATE_MANAGED_LOCAL_ACCOUNT_PASSWORD = "failed_to_rotate_managed_local_account_password";
        
        // macOS Profiles
        String CREATED_MACOS_PROFILE = "created_macos_profile";
        String EDITED_MACOS_PROFILE = "edited_macos_profile";
        String DELETED_MACOS_PROFILE = "deleted_macos_profile";
        
        // macOS Setup Assistant
        String CHANGED_MACOS_SETUP_ASSISTANT = "changed_macos_setup_assistant";
        String DELETED_MACOS_SETUP_ASSISTANT = "deleted_macos_setup_assistant";
        String ENABLED_MACOS_SETUP_END_USER_AUTH = "enabled_macos_setup_end_user_auth";
        String DISABLED_MACOS_SETUP_END_USER_AUTH = "disabled_macos_setup_end_user_auth";
        
        // GitOps
        String ENABLED_GITOPS_MODE = "enabled_gitops_mode";
        String DISABLED_GITOPS_MODE = "disabled_gitops_mode";
        String ENABLED_GITOPS_EXCEPTION = "enabled_gitops_exception";
        String DISABLED_GITOPS_EXCEPTION = "disabled_gitops_exception";
        
        // Bootstrap Package
        String ADDED_BOOTSTRAP_PACKAGE = "added_bootstrap_package";
        String DELETED_BOOTSTRAP_PACKAGE = "deleted_bootstrap_package";
        
        // MDM Platform Support
        String ENABLED_WINDOWS_MDM = "enabled_windows_mdm";
        String DISABLED_WINDOWS_MDM = "disabled_windows_mdm";
        String ENABLED_ANDROID_MDM = "enabled_android_mdm";
        String DISABLED_ANDROID_MDM = "disabled_android_mdm";
        String ENABLED_WINDOWS_MDM_MIGRATION = "enabled_windows_mdm_migration";
        String DISABLED_WINDOWS_MDM_MIGRATION = "disabled_windows_mdm_migration";
        
        // Script Management
        String RAN_SCRIPT = "ran_script";
        String ADDED_SCRIPT = "added_script";
        String EDITED_SCRIPT = "edited_script";
        String UPDATED_SCRIPT = "updated_script";
        String DELETED_SCRIPT = "deleted_script";
        String CANCELED_RUN_SCRIPT = "canceled_run_script";
        String RAN_SCRIPT_BATCH = "ran_script_batch";
        String SCHEDULED_SCRIPT_BATCH = "scheduled_script_batch";
        String CANCELED_SCRIPT_BATCH = "canceled_script_batch";
        
        // Windows Profiles
        String CREATED_WINDOWS_PROFILE = "created_windows_profile";
        String EDITED_WINDOWS_PROFILE = "edited_windows_profile";
        String DELETED_WINDOWS_PROFILE = "deleted_windows_profile";

        // Android Profiles
        String CREATED_ANDROID_PROFILE = "created_android_profile";
        String EDITED_ANDROID_PROFILE = "edited_android_profile";
        String DELETED_ANDROID_PROFILE = "deleted_android_profile";
        
        // Host Actions
        String LOCKED_HOST = "locked_host";
        String COMPLETED_LOCK = "completed_lock";
        String FAILED_LOCK = "failed_lock";
        String UNLOCKED_HOST = "unlocked_host";
        String FAILED_UNLOCK = "failed_unlock";
        String READ_HOST_UNLOCK_PIN = "read_host_unlock_pin";
        String WIPED_HOST = "wiped_host";
        String COMPLETED_WIPE = "completed_wipe";
        String FAILED_WIPE = "failed_wipe";
        String DELETED_HOST = "deleted_host";
        String CLEARED_PASSCODE = "cleared_passcode";
        String RETRIEVED_HOST_MY_DEVICE_URL = "retrieved_host_my_device_url";
        String EDITED_HOST_IDP_DATA = "edited_host_idp_data";
        
        // Declaration Profiles
        String CREATED_DECLARATION_PROFILE = "created_declaration_profile";
        String EDITED_DECLARATION_PROFILE = "edited_declaration_profile";
        String DELETED_DECLARATION_PROFILE = "deleted_declaration_profile";
        
        // Configuration Profiles
        String RESENT_CONFIGURATION_PROFILE = "resent_configuration_profile";
        String RESENT_CONFIGURATION_PROFILE_BATCH = "resent_configuration_profile_batch";
        
        // Software Management
        String INSTALLED_SOFTWARE = "installed_software";
        String UNINSTALLED_SOFTWARE = "uninstalled_software";
        String ADDED_SOFTWARE = "added_software";
        String EDITED_SOFTWARE = "edited_software";
        String DELETED_SOFTWARE = "deleted_software";
        String CANCELED_INSTALL_SOFTWARE = "canceled_install_software";
        String CANCELED_UNINSTALL_SOFTWARE = "canceled_uninstall_software";
        String INSTALLED_ALL_SELF_SERVICE_SOFTWARE = "installed_all_self_service_software";
        String ADDED_SELF_SERVICE_CATEGORY = "added_self_service_category";
        String EDITED_SELF_SERVICE_CATEGORY = "edited_self_service_category";
        String DELETED_SELF_SERVICE_CATEGORY = "deleted_self_service_category";
        
        // VPP (Volume Purchase Program)
        String ENABLED_VPP = "enabled_vpp";
        String DISABLED_VPP = "disabled_vpp";
        
        // App Store Apps
        String ADDED_APP_STORE_APP = "added_app_store_app";
        String EDITED_APP_STORE_APP = "edited_app_store_app";
        String DELETED_APP_STORE_APP = "deleted_app_store_app";
        String INSTALLED_APP_STORE_APP = "installed_app_store_app";
        String CANCELED_INSTALL_APP_STORE_APP = "canceled_install_app_store_app";
        
        // SCEP and EST Proxy
        String ADDED_NDES_SCEP_PROXY = "added_ndes_scep_proxy";
        String EDITED_NDES_SCEP_PROXY = "edited_ndes_scep_proxy";
        String DELETED_NDES_SCEP_PROXY = "deleted_ndes_scep_proxy";
        String ADDED_CUSTOM_SCEP_PROXY = "added_custom_scep_proxy";
        String EDITED_CUSTOM_SCEP_PROXY = "edited_custom_scep_proxy";
        String DELETED_CUSTOM_SCEP_PROXY = "deleted_custom_scep_proxy";
        String ADDED_CUSTOM_EST_PROXY = "added_custom_est_proxy";
        String EDITED_CUSTOM_EST_PROXY = "edited_custom_est_proxy";
        String DELETED_CUSTOM_EST_PROXY = "deleted_custom_est_proxy";
        
        // Certificate Integrations
        String ADDED_DIGICERT = "added_digicert";
        String EDITED_DIGICERT = "edited_digicert";
        String DELETED_DIGICERT = "deleted_digicert";
        String ADDED_HYDRANT = "added_hydrant";
        String EDITED_HYDRANT = "edited_hydrant";
        String DELETED_HYDRANT = "deleted_hydrant";
        String ADDED_SMALLSTEP = "added_smallstep";
        String EDITED_SMALLSTEP = "edited_smallstep";
        String DELETED_SMALLSTEP = "deleted_smallstep";

        // Certificates
        String ADDED_CERTIFICATE = "added_certificate";
        String DELETED_CERTIFICATE = "deleted_certificate";
        String EDITED_ANDROID_CERTIFICATE = "edited_android_certificate";
        String INSTALLED_CERTIFICATE = "installed_certificate";
        String RESENT_CERTIFICATE = "resent_certificate";
        
        // Conditional Access
        String ADDED_CONDITIONAL_ACCESS_INTEGRATION_MICROSOFT = "added_conditional_access_integration_microsoft";
        String DELETED_CONDITIONAL_ACCESS_INTEGRATION_MICROSOFT = "deleted_conditional_access_integration_microsoft";
        String ENABLED_CONDITIONAL_ACCESS_AUTOMATIONS = "enabled_conditional_access_automations";
        String DISABLED_CONDITIONAL_ACCESS_AUTOMATIONS = "disabled_conditional_access_automations";
        String ADDED_CONDITIONAL_ACCESS_OKTA = "added_conditional_access_okta";
        String DELETED_CONDITIONAL_ACCESS_OKTA = "deleted_conditional_access_okta";
        String UPDATE_CONDITIONAL_ACCESS_BYPASS = "update_conditional_access_bypass";
        String HOST_BYPASSED_CONDITIONAL_ACCESS = "host_bypassed_conditional_access";
        String ADDED_MICROSOFT_ENTRA_TENANT = "added_microsoft_entra_tenant";
        String DELETED_MICROSOFT_ENTRA_TENANT = "deleted_microsoft_entra_tenant";
        String ADDED_MICROSOFT_ENTRA_CLIENT_ID = "added_microsoft_entra_client_id";
        String DELETED_MICROSOFT_ENTRA_CLIENT_ID = "deleted_microsoft_entra_client_id";
        
        // Custom Variables
        String CREATED_CUSTOM_VARIABLE = "created_custom_variable";
        String DELETED_CUSTOM_VARIABLE = "deleted_custom_variable";
        
        // Setup Experience
        String EDITED_SETUP_EXPERIENCE_SOFTWARE = "edited_setup_experience_software";
        String CANCELED_SETUP_EXPERIENCE = "canceled_setup_experience";

        // Policy Membership
        String POLICY_MEMBERSHIP_PASS = "policy_membership_pass";
        String POLICY_MEMBERSHIP_FAIL = "policy_membership_fail";
    }

    /**
     * Microsoft 365 Entra directory audit event types (Graph directoryAudits {@code category} values).
     */
    interface Microsoft365 {

        String USER_MANAGEMENT = "UserManagement";
        String GROUP_MANAGEMENT = "GroupManagement";
        String APPLICATION_MANAGEMENT = "ApplicationManagement";
        String ROLE_MANAGEMENT = "RoleManagement";
        String POLICY = "Policy";
        String DIRECTORY_MANAGEMENT = "DirectoryManagement";
    }

    /**
     * Google Workspace directory audit event types (Reports API {@code admin} application event types).
     */
    interface GoogleWorkspace {

        String USER_SETTINGS = "USER_SETTINGS";
        String GROUP_SETTINGS = "GROUP_SETTINGS";
        String SECURITY_SETTINGS = "SECURITY_SETTINGS";
        String DOMAIN_SETTINGS = "DOMAIN_SETTINGS";
        String DELEGATED_ADMIN_SETTINGS = "DELEGATED_ADMIN_SETTINGS";
    }
}
