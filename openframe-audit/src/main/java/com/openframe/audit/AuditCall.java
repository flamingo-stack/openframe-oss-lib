package com.openframe.audit;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.model.audit.AuditActor;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.With;

import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Describes the target, details and recording rules for one audited operation. */
@Builder(access = AccessLevel.PACKAGE, builderMethodName = "")
@With
public record AuditCall(AuditAction action,
                        AuditTargetType targetType,
                        Supplier<String> targetIdBeforeCall,
                        Function<Object, String> targetIdFromResult,
                        boolean targetIdInResult,
                        Function<Object, Map<String, Object>> detailsFromResult,
                        Function<Object, Map<String, AuditChange>> changesFromResult,
                        boolean compare,
                        Predicate<Object> storeIfUnchanged,
                        boolean ignoresTargetOrganizationAndDevice,
                        Predicate<Object> storeIf,
                        Function<Object, String> tenantIdOf,
                        Function<Object, String> targetNameOf,
                        Function<Object, String> organizationIdOf,
                        Function<Object, String> deviceIdOf,
                        Function<Object, AuditActor> actorOf,
                        String repeatedRefusalKey,
                        boolean oncePerHourWithoutTarget) {

    public static AuditCall of(AuditAction action, String targetId) {
        return of(action, targetId, Map.of());
    }

    public static AuditCall of(AuditAction action, String targetId, Map<String, Object> details) {
        return of(action, action.getTargetType(), targetId, details);
    }

    public static AuditCall of(AuditAction action, AuditTargetType targetType, String targetId,
                               Map<String, Object> details) {
        return builder(action, targetType)
                .targetIdBeforeCall(() -> targetId)
                .detailsFromResult(result -> details)
                .build();
    }

    static AuditCallBuilder builder(AuditAction action, AuditTargetType targetType) {
        return new AuditCallBuilder()
                .action(action)
                .targetType(targetType)
                .targetIdBeforeCall(() -> null)
                .targetIdFromResult(result -> null)
                .detailsFromResult(result -> Map.of())
                .compare(true)
                .storeIfUnchanged(result -> false)
                .storeIf(result -> true)
                .tenantIdOf(result -> null)
                .targetNameOf(result -> null)
                .organizationIdOf(result -> null)
                .deviceIdOf(result -> null)
                .actorOf(result -> null);
    }
}
