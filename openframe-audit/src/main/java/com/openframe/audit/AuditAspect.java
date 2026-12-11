package com.openframe.audit;

import com.openframe.data.document.audit.AuditTargetType;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static java.lang.reflect.Proxy.isProxyClass;
import static java.util.Arrays.stream;
import static org.springframework.aop.support.AopUtils.getMostSpecificMethod;
import static org.springframework.core.BridgeMethodResolver.findBridgedMethod;
import static org.springframework.core.annotation.AnnotationUtils.findAnnotation;
import static org.springframework.util.StringUtils.hasText;

/** Captures audit events around annotated calls and lets action policies supply their audit facts. */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class AuditAspect {

    private final AuditedMethodRunner auditedMethodRunner;
    private final AuditExpressions expressions;
    private final List<AuditMethodPolicy> policies;

    public AuditAspect(AuditedMethodRunner auditedMethodRunner, AuditExpressions expressions) {
        this(auditedMethodRunner, expressions, List.of());
    }

    @Around("@annotation(com.openframe.audit.Audited)")
    public Object capture(ProceedingJoinPoint joinPoint) throws Throwable {
        Method method = resolveAuditedMethod(joinPoint);
        Audited audited = findAnnotation(method, Audited.class);
        Object[] arguments = joinPoint.getArgs();
        AuditCall call = createAuditCall(audited, method, arguments);
        return runWithPolicy(call, method, arguments, joinPoint::proceed);
    }

    private static Method resolveAuditedMethod(ProceedingJoinPoint joinPoint) {
        Method invoked = ((MethodSignature) joinPoint.getSignature()).getMethod();
        Method specific = getMostSpecificMethod(invoked, joinPoint.getTarget().getClass());
        return isProxyClass(specific.getDeclaringClass()) ? findBridgedMethod(invoked) : specific;
    }

    private AuditCall createAuditCall(Audited audited, Method method, Object[] arguments) {
        String targetId = audited.targetId();
        var invocation = new InvocationExpressions(expressions, method, arguments);
        AuditTargetType targetType = stream(audited.targetType()).findFirst().orElseGet(audited.action()::getTargetType);
        return AuditCall.builder(audited.action(), targetType)
                .targetIdBeforeCall(invocation.beforeCall(targetId))
                .targetIdFromResult(invocation.afterCall(targetId))
                .targetIdInResult(expressions.isFromResult(targetId))
                .detailsFromResult(invocation.details(audited.details()))
                .compare(audited.compare())
                .storeIfUnchanged(result -> audited.storeIfUnchanged())
                .storeIf(invocation.condition(audited.condition()))
                .tenantIdOf(invocation.afterCall(audited.tenantId()))
                .targetNameOf(invocation.afterCall(audited.targetName()))
                .organizationIdOf(invocation.afterCall(audited.organizationId()))
                .deviceIdOf(invocation.afterCall(audited.deviceId()))
                .build();
    }

    private Object runWithPolicy(AuditCall call, Method method, Object[] arguments,
                                 AuditedWork<Object, Throwable> work) throws Throwable {
        Optional<AuditMethodPolicy> policy = policies.stream()
                .filter(candidate -> candidate.supports(call.action(), method))
                .findFirst();
        if (policy.isEmpty()) {
            return auditedMethodRunner.run(call, work);
        }
        return policy.orElseThrow().capture(call, arguments, work, auditedMethodRunner);
    }

    /** Binds expressions to a call so the runner can evaluate them at the appropriate time. */
    private record InvocationExpressions(AuditExpressions expressions, Method method, Object[] arguments) {

        private Supplier<String> beforeCall(String expression) {
            return () -> expressions.evaluate(expression, method, arguments, null);
        }

        private Function<Object, String> afterCall(String expression) {
            return result -> expressions.evaluate(expression, method, arguments, result);
        }

        private Function<Object, Map<String, Object>> details(String[] entries) {
            return result -> expressions.details(entries, method, arguments, result);
        }

        private Predicate<Object> condition(String condition) {
            boolean hasCondition = hasText(condition);
            return result -> !hasCondition || expressions.isConditionMet(condition, method, arguments, result);
        }
    }
}
