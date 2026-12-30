package com.openframe.data.model.audit;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditSystemActor;
import lombok.AccessLevel;
import lombok.Builder;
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

@Builder(access = AccessLevel.PRIVATE)
public record AuditActor(@With AuditActorType type, String id, @With String name, @With String email,
                         @With List<String> roles, @With String tokenTenantId, String onBehalfOfId,
                         @With String approverId) {

    public static AuditActor system() {
        return builderOf(SYSTEM).build();
    }

    public static AuditActor system(String name) {
        return system(name, null);
    }

    public static AuditActor system(String name, String onBehalfOfId) {
        return builderOf(SYSTEM)
                .id(name)
                .name(name)
                .onBehalfOfId(onBehalfOfId)
                .build();
    }

    public static AuditActor system(AuditSystemActor actor) {
        return system(actor.getActorName());
    }

    public static AuditActor system(AuditSystemActor actor, String onBehalfOfId) {
        return system(actor.getActorName(), onBehalfOfId);
    }

    public static AuditActor staff(String id) {
        return builderOf(STAFF)
                .id(id)
                .build();
    }

    public static AuditActor user(String id) {
        return builderOf(USER)
                .id(id)
                .build();
    }

    public static AuditActor fromUser(String userId, String email, List<String> roles, String tenantId, String superTenantId) {
        AuditActorType type = superTenantId.equals(tenantId) ? STAFF : USER;
        return builderOf(type)
                .id(userId)
                .email(email)
                .roles(roles)
                .tokenTenantId(tenantId)
                .build();
    }

    public static AuditActor fromAgent(String machineId, List<String> roles, String tenantId) {
        return builderOf(DEVICE)
                .id(machineId)
                .roles(roles)
                .tokenTenantId(tenantId)
                .build();
    }

    public static AuditActor endUser(String machineId, List<String> roles, String tenantId) {
        return builderOf(END_USER)
                .id(machineId)
                .roles(roles)
                .tokenTenantId(tenantId)
                .build();
    }

    public static AuditActor mingo(String senderUserId) {
        return builderOf(MINGO)
                .name("Mingo")
                .onBehalfOfId(senderUserId)
                .build();
    }

    public static AuditActor fae(String machineId) {
        return builderOf(FAE)
                .name("Fae")
                .onBehalfOfId(machineId)
                .build();
    }

    public static AuditActor toolAccount(String id, String name, String email) {
        return builderOf(TOOL_ACCOUNT)
                .id(id)
                .name(name)
                .email(email)
                .build();
    }

    public static AuditActor fromApiKey(ApiKey key) {
        AccessAssignment access = key.getAccess();
        List<String> roles = access == null ? List.of() : List.of(access.getRoleId());
        return builderOf(API_KEY)
                .id(key.getKeyId())
                .name(key.getName())
                .roles(roles)
                .tokenTenantId(key.getTenantId())
                .onBehalfOfId(key.getUserId())
                .build();
    }

    public static AuditActor unknownApiKey(String keyId, String ownerId) {
        return builderOf(API_KEY)
                .id(keyId)
                .onBehalfOfId(ownerId)
                .build();
    }

    private static AuditActorBuilder builderOf(AuditActorType type) {
        return builder()
                .type(type)
                .roles(List.of());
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
