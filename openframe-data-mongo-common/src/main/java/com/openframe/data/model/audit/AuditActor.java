package com.openframe.data.model.audit;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditSystemActor;
import lombok.With;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditActorType.API_KEY;
import static com.openframe.data.document.audit.AuditActorType.DEVICE;
import static com.openframe.data.document.audit.AuditActorType.END_USER;
import static com.openframe.data.document.audit.AuditActorType.FAE;
import static com.openframe.data.document.audit.AuditActorType.MINGO;
import static com.openframe.data.document.audit.AuditActorType.STAFF;
import static com.openframe.data.document.audit.AuditActorType.SYSTEM;
import static com.openframe.data.document.audit.AuditActorType.TOOL_ACCOUNT;
import static com.openframe.data.document.audit.AuditActorType.USER;

public record AuditActor(@With AuditActorType type, String id, @With String name, @With String email,
                         @With List<String> roles, @With String tokenTenantId, String onBehalfOfId,
                         @With AuditActor approver) {

    public static AuditActor system() {
        return new AuditActor(SYSTEM, null, null, null, List.of(), null, null, null);
    }

    public static AuditActor system(String name) {
        return system(name, null);
    }

    public static AuditActor system(String name, String onBehalfOfId) {
        return new AuditActor(SYSTEM, name, name, null, List.of(), null, onBehalfOfId, null);
    }

    public static AuditActor system(AuditSystemActor actor) {
        return system(actor.getActorName());
    }

    public static AuditActor system(AuditSystemActor actor, String onBehalfOfId) {
        return system(actor.getActorName(), onBehalfOfId);
    }

    public static AuditActor staff(String id) {
        return new AuditActor(STAFF, id, null, null, List.of(), null, null, null);
    }

    public static AuditActor user(String id) {
        return new AuditActor(USER, id, null, null, List.of(), null, null, null);
    }

    public static AuditActor fromUser(String userId, String email, List<String> roles, String tenantId, String superTenantId) {
        AuditActorType type = superTenantId.equals(tenantId) ? STAFF : USER;
        return new AuditActor(type, userId, null, email, roles, tenantId, null, null);
    }

    public static AuditActor fromAgent(String machineId, List<String> roles, String tenantId) {
        return new AuditActor(DEVICE, machineId, null, null, roles, tenantId, null, null);
    }

    public static AuditActor endUser(String machineId, List<String> roles, String tenantId) {
        return new AuditActor(END_USER, machineId, null, null, roles, tenantId, null, null);
    }

    public static AuditActor mingo(String senderUserId) {
        return new AuditActor(MINGO, null, "Mingo", null, List.of(), null, senderUserId, null);
    }

    public static AuditActor fae(String machineId) {
        return new AuditActor(FAE, null, "Fae", null, List.of(), null, machineId, null);
    }

    public static AuditActor toolAccount(String id, String name, String email) {
        return new AuditActor(TOOL_ACCOUNT, id, name, email, List.of(), null, null, null);
    }

    public static AuditActor fromApiKey(ApiKey key) {
        AccessAssignment access = key.getAccess();
        List<String> roles = access == null ? List.of() : List.of(access.getRoleId());
        return new AuditActor(API_KEY, key.getKeyId(), key.getName(), null, roles, key.getTenantId(),
                key.getUserId(), null);
    }

    public static AuditActor unknownApiKey(String keyId, String ownerId) {
        return new AuditActor(API_KEY, keyId, null, null, List.of(), null, ownerId, null);
    }

    public boolean isOnDevice() {
        return type == DEVICE || type == END_USER;
    }

    public String identity() {
        return Stream.of(type.name(), id, onBehalfOfId).filter(Objects::nonNull).collect(Collectors.joining(":"));
    }

    public String tenantFor(String requestedTenantId, String superTenantId, Supplier<String> servedTenantId) {
        if (StringUtils.hasText(requestedTenantId)) {
            return requestedTenantId;
        }
        if (StringUtils.hasText(tokenTenantId) && !tokenTenantId.equals(superTenantId)) {
            return tokenTenantId;
        }
        return servedTenantId.get();
    }
}
