package com.openframe.stream.mapping;

import com.openframe.data.model.enums.UnifiedEventType;
import com.openframe.data.model.enums.IntegratedToolType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EventTypeMapperTest {

    @ParameterizedTest
    @CsvSource({
            "UserManagement, M365_USER_MANAGEMENT",
            "GroupManagement, M365_GROUP_MANAGEMENT",
            "ApplicationManagement, M365_APPLICATION_MANAGEMENT",
            "RoleManagement, M365_ROLE_MANAGEMENT",
            "Policy, M365_POLICY",
            "DirectoryManagement, M365_DIRECTORY_MANAGEMENT"
    })
    void mapsMicrosoft365CategoriesToUnifiedTypes(String category, UnifiedEventType expected) {
        assertEquals(expected, EventTypeMapper.mapToUnifiedType(IntegratedToolType.MICROSOFT_365, category));
    }

    @Test
    void unmappedMicrosoft365CategoryFallsBackToUnknown() {
        assertEquals(UnifiedEventType.UNKNOWN,
                EventTypeMapper.mapToUnifiedType(IntegratedToolType.MICROSOFT_365, "KeyManagement"));
    }

    @Test
    void categoryMappingIsToolScoped() {
        assertEquals(UnifiedEventType.UNKNOWN,
                EventTypeMapper.mapToUnifiedType(IntegratedToolType.FLEET, "UserManagement"));
    }

    @ParameterizedTest
    @CsvSource({
            "USER_SETTINGS, GWS_USER_MANAGEMENT",
            "GROUP_SETTINGS, GWS_GROUP_MANAGEMENT",
            "SECURITY_SETTINGS, GWS_SECURITY_SETTINGS",
            "DOMAIN_SETTINGS, GWS_DOMAIN_SETTINGS",
            "DELEGATED_ADMIN_SETTINGS, GWS_DELEGATED_ADMIN"
    })
    void mapsGoogleWorkspaceEventTypesToUnifiedTypes(String eventType, UnifiedEventType expected) {
        assertEquals(expected, EventTypeMapper.mapToUnifiedType(IntegratedToolType.GOOGLE_WORKSPACE, eventType));
    }

    @Test
    void googleWorkspaceMappingIsToolScoped() {
        assertEquals(UnifiedEventType.UNKNOWN,
                EventTypeMapper.mapToUnifiedType(IntegratedToolType.GOOGLE_WORKSPACE, "UserManagement"));
        assertEquals(UnifiedEventType.UNKNOWN,
                EventTypeMapper.mapToUnifiedType(IntegratedToolType.MICROSOFT_365, "USER_SETTINGS"));
    }

    @ParameterizedTest
    @CsvSource({
            "script_run.finished, SCRIPT_EXECUTED",
            "script_run.failed, SCRIPT_FAILED",
            "cmd_run.finished, COMMAND_RUN_FINISHED",
            "os_update.installed, OS_UPDATE_INSTALLED",
            "os_update.install_failed, OS_UPDATE_INSTALL_FAILED",
            "os_update.uninstalled, OS_UPDATE_UNINSTALLED",
            "os_update.uninstall_failed, OS_UPDATE_UNINSTALL_FAILED"
    })
    void mapsRmmResultOutcomesToUnifiedTypes(String sourceEventType, UnifiedEventType expected) {
        assertEquals(expected, EventTypeMapper.mapToUnifiedType(IntegratedToolType.RMM, sourceEventType));
    }

    @ParameterizedTest
    @CsvSource({
            "wiped_host, HOST_WIPE_REQUESTED",
            "completed_wipe, HOST_WIPED",
            "failed_wipe, HOST_WIPE_FAILED"
    })
    void mapsFleetWipeActivitiesToUnifiedTypes(String activityType, UnifiedEventType expected) {
        assertEquals(expected, EventTypeMapper.mapToUnifiedType(IntegratedToolType.FLEET, activityType));
    }

    @ParameterizedTest
    @CsvSource({
            "locked_host, HOST_LOCK_REQUESTED",
            "completed_lock, HOST_LOCKED",
            "failed_lock, HOST_LOCK_FAILED",
            "unlocked_host, HOST_UNLOCKED",
            "failed_unlock, HOST_UNLOCK_FAILED",
            "read_host_unlock_pin, HOST_UNLOCK_PIN_READ"
    })
    void mapsFleetLockActivitiesToUnifiedTypes(String activityType, UnifiedEventType expected) {
        assertEquals(expected, EventTypeMapper.mapToUnifiedType(IntegratedToolType.FLEET, activityType));
    }

    @ParameterizedTest
    @CsvSource({
            "22, REMOTE_CLIPBOARD_PASTED",
            "21, REMOTE_CLIPBOARD_COPIED"
    })
    void mapsMeshCentralClipboardMessageIds(Integer messageId, UnifiedEventType expected) {
        assertEquals(expected,
                EventTypeMapper.mapToUnifiedType(IntegratedToolType.MESHCENTRAL, "node.agentlog", messageId));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(ints = {0, 20, 23, 98})
    void meshCentralAgentLog_otherOrNoMessageId_staysFileOperation(Integer messageId) {
        assertEquals(UnifiedEventType.FILE_OPERATION,
                EventTypeMapper.mapToUnifiedType(IntegratedToolType.MESHCENTRAL, "node.agentlog", messageId));
    }

    @Test
    void messageIdIgnoredOutsideAgentLog() {
        assertEquals(UnifiedEventType.LOGIN,
                EventTypeMapper.mapToUnifiedType(IntegratedToolType.MESHCENTRAL, "user.login", 22));
    }
}
