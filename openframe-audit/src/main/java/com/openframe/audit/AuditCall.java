package com.openframe.audit;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.model.audit.AuditActor;
import lombok.With;

import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * @param changesOf returns the changed fields, read from the method's result. Use it when the audit cannot read the
 *                  changed record itself before and after the call. When it returns an empty map on success, nothing
 *                  changed, so the event is not stored, unless {@link #storeIfUnchanged()} says to store it.
 * @param repeatKey when set, a refused call, or a call answered 429 "too many requests", is stored only once per
 *                  hour for each key and reason.
 */
@With
public record AuditCall(AuditAction action,
                        AuditTargetType targetType,
                        Supplier<String> targetIdBeforeCall,
                        Function<Object, String> targetIdOf,
                        boolean targetIdInResult,
                        Function<Object, Map<String, Object>> detailsOf,
                        Function<Object, Map<String, AuditChange>> changesOf,
                        boolean compare,
                        Predicate<Object> storeIfUnchanged,
                        boolean ignoresTargetOrganizationAndDevice,
                        Predicate<Object> storeIf,
                        Function<Object, String> tenantIdOf,
                        Function<Object, String> targetNameOf,
                        Function<Object, String> organizationIdOf,
                        Function<Object, String> deviceIdOf,
                        Function<Object, AuditActor> actorOf,
                        String repeatKey) {

    public static AuditCall of(AuditAction action, String targetId) {
        return of(action, targetId, Map.of());
    }

    public static AuditCall of(AuditAction action, String targetId, Map<String, Object> details) {
        return of(action, action.getTargetType(), targetId, details);
    }

    public static AuditCall of(AuditAction action, AuditTargetType targetType, String targetId,
                               Map<String, Object> details) {
        return new AuditCall(action, targetType, () -> targetId, _ -> null, false, _ -> details, null, true, _ -> false,
                false, _ -> true, _ -> null, _ -> null, _ -> null, _ -> null, _ -> null, null);
    }
}
