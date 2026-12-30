package com.openframe.audit;

import com.github.f4b6a3.ulid.UlidCreator;
import com.openframe.audit.targets.AuditTarget;
import com.openframe.audit.targets.AuditTargetRegistry;
import com.openframe.audit.targets.AuditTargetRepository;
import com.openframe.audit.targets.LoadedTarget;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditKind;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.service.AuditDocumentConverter;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.util.ClassUtils;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.apache.commons.lang3.ObjectUtils.firstNonNull;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditedMethodRunner {

    private static final Set<String> TECHNICAL_FIELDS =
            Set.of("_id", "updatedAt", "statusChangedAt", "lastModifiedBy", "updatedBy");
    private static final AuditChange MASKED_CHANGE = new AuditChange("[changed]", "[changed]");
    private static final String HIDDEN = "[hidden]";
    private static final String INSIDE = ".";
    static final String CREATE_SUFFIX = ".create";
    /** Stores the failures of the audited calls inside {@link #runOrRecover} once it is known they were not recovered. */
    private static final ThreadLocal<List<Runnable>> HELD_FAILURES = new ThreadLocal<>();
    private static final String READ_RECORDED = "openframe.audit.read";

    private final AuditTargetRegistry targets;
    private final AuditTargetRepository targetRepository;
    private final AuditOutcomeResolver outcomeResolver;
    private final AuditRecorder recorder;
    private final AuditEventWriter writer;
    private final AuditDocumentConverter documentConverter;
    @Getter
    @Value("${openframe.audit.enabled}")
    private final boolean enabled;

    /**
     * Like {@link #run(AuditCall, AuditedWork)}, with no details.
     */
    public <R> R run(AuditAction action, String targetId, Supplier<R> work) {
        return run(action, targetId, Map.of(), work);
    }

    /**
     * Like {@link #run(AuditCall, AuditedWork)}, for the target type the action names.
     */
    public <R> R run(AuditAction action, String targetId, Map<String, Object> details, Supplier<R> work) {
        return run(action, action.getTargetType(), targetId, details, work);
    }

    /**
     * Like {@link #run(AuditCall, AuditedWork)}, with these details added to the event.
     */
    public <R> R run(AuditAction action, AuditTargetType targetType, String targetId, Map<String, Object> details,
                     Supplier<R> work) {
        return run(AuditCall.of(action, targetType, targetId, details), work::get);
    }

    /**
     * Like {@link #run(AuditAction, String, Supplier)} for work with no result.
     */
    public void run(AuditAction action, String targetId, Runnable work) {
        run(action, targetId, Map.of(), work);
    }

    /**
     * Like {@link #run(AuditAction, String, Map, Supplier)} for work with no result.
     */
    public void run(AuditAction action, String targetId, Map<String, Object> details, Runnable work) {
        run(action, action.getTargetType(), targetId, details, work);
    }

    /**
     * Like {@link #run(AuditAction, AuditTargetType, String, Map, Supplier)} for work with no result.
     */
    public void run(AuditAction action, AuditTargetType targetType, String targetId, Map<String, Object> details,
                    Runnable work) {
        runWithoutResult(AuditCall.of(action, targetType, targetId, details), work);
    }

    /**
     * Like {@link #run(AuditCall, AuditedWork)} for work with no result. The work returns null, because
     * {@link #run(AuditCall, AuditedWork)} takes work that returns a value, and a second copy of that method for work
     * with no result would repeat all of its logic.
     */
    public void runWithoutResult(AuditCall auditCall, Runnable work) {
        run(auditCall, () -> {
            work.run();
            return null;
        });
    }

    /**
     * Runs work that may fail in a way the caller can still recover from, such as a create that loses a race. When
     * {@code recovery} returns a result, the failure of the audited call inside the work is not stored; when it
     * returns nothing, the failure is stored and thrown on.
     */
    public <R> R runOrRecover(Supplier<R> work, Function<RuntimeException, Optional<R>> recovery) {
        List<Runnable> heldFailures = new ArrayList<>();
        boolean recovered = false;
        try {
            return runHoldingFailures(heldFailures, work);
        } catch (RuntimeException failure) {
            Optional<R> result = recovery.apply(failure);
            recovered = result.isPresent();
            return result.orElseThrow(() -> failure);
        } finally {
            if (!recovered) {
                heldFailures.forEach(Runnable::run);
            }
        }
    }

    private static <R> R runHoldingFailures(List<Runnable> heldFailures, Supplier<R> work) {
        List<Runnable> outer = HELD_FAILURES.get();
        HELD_FAILURES.set(heldFailures);
        try {
            return work.get();
        } finally {
            HELD_FAILURES.set(outer);
        }
    }

    /**
     * Runs the work and stores its event. A success is stored only when the work returns true. A refusal or a failure
     * is always stored. The target is not read before the call, so the event has no changed fields, and the target's
     * name is the one it has after the call.
     */
    public boolean runWhenChanged(AuditAction action, AuditTargetType targetType, String targetId,
                                  Map<String, Object> details, BooleanSupplier work) {
        AuditCall auditCall = AuditCall.of(action, targetType, targetId, details)
                .withCompare(false)
                .withStoreIf(Boolean.TRUE::equals);
        return run(auditCall, work::getAsBoolean);
    }

    /**
     * Runs the work and stores one event of the action, with the actor, tenant and parent event from the current
     * context.
     * <ul>
     *     <li>A change action reads the target before and after the call, and the event holds the fields that
     *     changed. A success that changed nothing is not stored.</li>
     *     <li>When the work throws, the outcome and reason come from the exception, the event is stored, and the
     *     exception is thrown on.</li>
     *     <li>A sensitive read of the same target by the same actor with the same details is stored once per hour,
     *     unless the action stores every read.</li>
     *     <li>Events recorded inside the work are stored under this event, and this event is then always stored,
     *     even when it would otherwise be skipped.</li>
     * </ul>
     * The {@code AuditCall}'s {@code with…} methods change each of these steps.
     */
    public <R, E extends Throwable> R run(AuditCall auditCall, AuditedWork<R, E> work) throws E {
        if (!enabled) {
            return work.run();
        }
        List<AuditTarget<?>> candidates = targets.find(auditCall.targetType());
        boolean compares = auditCall.compare() && auditCall.action().getKind() == AuditKind.CHANGE;
        String targetIdBeforeCall = tryGet("target id", auditCall, () -> targetIdBefore(auditCall));
        LoadedTarget before = compares ? read(auditCall, candidates, targetIdBeforeCall) : null;
        List<AuditTarget<?>> rereadCandidates = before == null ? candidates : List.of(before.target());
        AuditContext context = tryGet("context", auditCall, recorder::context);
        String eventId = UlidCreator.getUlid().toString();
        AuditContext declared = context == null ? null : context.withParent(eventId);
        writer.trackChildrenOf(eventId);
        String systemJobKey = recorder.systemJobKey();
        R result;
        boolean hasChildren;
        try {
            result = recorder.runInContext(declared, work);
        } catch (Throwable failure) {
            LoadedTarget after = read(auditCall, rereadCandidates, targetIdBeforeCall);
            Map<String, AuditChange> changes = savedByAnotherWriter(failure)
                    ? null : changesBetween(auditCall, compares, before, after);
            ActionOutcome failed = tryGet("outcome", auditCall, () -> outcomeResolver.ofFailure(failure));
            AuditContext failureContext = withActorOf(auditCall, context, null);
            Supplier<AuditEntry> failureEntry = () -> entry(auditCall, targetIdBeforeCall,
                    firstNonNull(after, before), before, changes, detailsOf(auditCall, null), null, failed)
                    .id(eventId).build();
            storeOrHold(() -> storeOnce(auditCall, failed, failure, systemJobKey, failureContext, failureEntry));
            throw failure;
        } finally {
            hasChildren = writer.stopTrackingChildrenOf(eventId);
        }
        ActionOutcome outcome = outcomeResolver.ofResult(result);
        boolean succeeded = outcome.outcome() == AuditOutcome.SUCCESS;
        if (succeeded && systemJobKey != null) {
            recorder.failureResolved(auditCall.action(), systemJobKey);
        }
        if (succeeded && !hasChildren
                && Boolean.FALSE.equals(tryGet("store if", auditCall, () -> auditCall.storeIf().test(result)))) {
            return result;
        }
        String targetId = targetIdBeforeCall != null
                ? targetIdBeforeCall
                : tryGet("target id", auditCall, () -> auditCall.targetIdOf().apply(result));
        Map<String, Object> details = detailsOf(auditCall, result);
        boolean repeatableRead = auditCall.action().getKind() == AuditKind.SENSITIVE_READ
                && !auditCall.action().isStoredOnEveryRead()
                && targetId != null;
        String readKey = succeeded && repeatableRead
                ? tryGet("read key", auditCall, () -> sensitiveReadKeyOf(auditCall, context, targetId, details)) : null;
        if (readKey != null && !hasChildren && recorder.isReadRecorded(readKey)) {
            return result;
        }
        LoadedTarget after = read(auditCall, rereadCandidates, targetId);
        LoadedTarget latest = firstNonNull(after, before);
        Map<String, AuditChange> changes = auditCall.changesOf() == null
                ? changesBetween(auditCall, compares, before, after)
                : tryGet("changes", auditCall, () -> auditCall.changesOf().apply(result));
        if (changedNothing(changes, outcome) && !hasChildren
                && Boolean.FALSE.equals(tryGet("store when unchanged", auditCall,
                        () -> auditCall.storeIfUnchanged().test(result)))) {
            return result;
        }
        boolean stored = record(auditCall, withActorOf(auditCall, context, result), () ->
                entry(auditCall, targetId, latest, before, changes, details, result, outcome).id(eventId).build());
        if (stored && readKey != null) {
            recorder.markReadRecorded(readKey);
        }
        List<AuditAction> childActions = tryGet("child events", auditCall,
                () -> childActionsToRecord(auditCall, compares, before, after, outcome));
        Objects.requireNonNullElse(childActions, List.<AuditAction>of()).forEach(action -> record(auditCall, declared,
                () -> entry(auditCall.withAction(action), targetId, latest, before, null, details, result, outcome)
                        .build()));
        return result;
    }

    private static AuditContext withActorOf(AuditCall auditCall, AuditContext context, Object result) {
        AuditActor actor = tryGet("actor", auditCall, () -> auditCall.actorOf().apply(result));
        return actor == null || context == null ? context : context.withActor(actor);
    }

    /**
     * Whether an event of this exception is already stored, so the code that catches it does not store a second one.
     */
    public boolean alreadyRecorded(Throwable failure) {
        return RecordedFailures.contains(failure);
    }

    private String targetIdBefore(AuditCall auditCall) {
        String targetId = auditCall.targetIdBeforeCall().get();
        return auditCall.targetIdInResult() ? targetId : writer.targetIdOf(auditCall.targetType(), targetId);
    }

    private LoadedTarget read(AuditCall auditCall, List<AuditTarget<?>> candidates, String targetId) {
        if (targetId == null) {
            return null;
        }
        return tryGet("target", auditCall, () -> targetRepository.load(candidates, targetId).orElse(null));
    }

    private static boolean savedByAnotherWriter(Throwable failure) {
        return ExceptionUtils.indexOfType(failure, OptimisticLockingFailureException.class) >= 0;
    }

    private Map<String, AuditChange> changesBetween(AuditCall auditCall, boolean compares, LoadedTarget before,
                                                    LoadedTarget after) {
        boolean comparable = after != null && (before != null || after.target().createdByFirstSave());
        return compares && comparable ? tryGet("changes", auditCall, () -> changesOf(before, after)) : null;
    }

    private Map<String, AuditChange> changesOf(LoadedTarget before, LoadedTarget after) {
        AuditTarget<?> target = after.target();
        Document beforeFields = before == null ? new Document() : documentConverter.toDocument(before.document());
        Document afterFields = documentConverter.toDocument(after.document());
        Set<String> fields = new TreeSet<>(beforeFields.keySet());
        fields.addAll(afterFields.keySet());
        String versionField = documentConverter.versionFieldOf(after.document());
        return fields.stream()
                .filter(field -> !TECHNICAL_FIELDS.contains(field) && !field.equals(versionField)
                        && !target.ignoredFields().contains(field))
                .filter(field -> !sameValue(beforeFields.get(field), afterFields.get(field)))
                .collect(Collectors.toMap(
                        Function.identity(),
                        field -> target.shownFields().containsKey(field)
                                ? shownChangeOf(field, beforeFields.get(field) == null ? null : before,
                                        afterFields.get(field) == null ? null : after)
                                : changeOf(target, field, beforeFields.get(field), afterFields.get(field)),
                        (first, _) -> first,
                        LinkedHashMap::new));
    }

    private static AuditChange shownChangeOf(String field, LoadedTarget before, LoadedTarget after) {
        Object shownBefore = before == null ? null : before.shown(field);
        Object shownAfter = after == null ? null : after.shown(field);
        return sameValue(shownBefore, shownAfter) ? MASKED_CHANGE : new AuditChange(shownBefore, shownAfter);
    }

    private static AuditChange changeOf(AuditTarget<?> target, String field, Object before, Object after) {
        if (target.maskedFields().contains(field)) {
            return MASKED_CHANGE;
        }
        String prefix = field + INSIDE;
        Set<String> secretKeys = target.maskedFields().stream()
                .filter(masked -> masked.startsWith(prefix))
                .map(masked -> masked.substring(prefix.length()))
                .collect(Collectors.toSet());
        if (secretKeys.isEmpty()) {
            return new AuditChange(before, after);
        }
        Object shownBefore = withSecretsHidden(before, secretKeys);
        Object shownAfter = withSecretsHidden(after, secretKeys);
        return sameValue(shownBefore, shownAfter) ? MASKED_CHANGE : new AuditChange(shownBefore, shownAfter);
    }

    private static Object withSecretsHidden(Object value, Set<String> secretKeys) {
        return switch (value) {
            case Map<?, ?> fields -> {
                Document shown = new Document();
                fields.forEach((key, nested) -> {
                    String name = String.valueOf(key);
                    shown.put(name, secretKeys.contains(name) ? HIDDEN : withSecretsHidden(nested, secretKeys));
                });
                yield shown;
            }
            case List<?> values -> values.stream().map(element -> withSecretsHidden(element, secretKeys)).toList();
            case null, default -> value;
        };
    }

    private static boolean sameValue(Object before, Object after) {
        if (isEmpty(before) && isEmpty(after)) {
            return true;
        }
        if (before instanceof Decimal128 first && after instanceof Decimal128 second) {
            return first.compareTo(second) == 0;
        }
        if (before instanceof Map<?, ?> first && after instanceof Map<?, ?> second) {
            return Stream.of(first.keySet(), second.keySet()).flatMap(Collection::stream).distinct()
                    .allMatch(key -> sameValue(first.get(key), second.get(key)));
        }
        if (before instanceof List<?> first && after instanceof List<?> second) {
            return first.size() == second.size()
                    && IntStream.range(0, first.size()).allMatch(index -> sameValue(first.get(index), second.get(index)));
        }
        return Objects.equals(before, after);
    }

    private static boolean isEmpty(Object value) {
        return switch (value) {
            case null -> true;
            case String text -> text.isEmpty();
            case Collection<?> items -> items.isEmpty();
            case Map<?, ?> fields -> fields.isEmpty();
            default -> false;
        };
    }

    private static boolean changedNothing(Map<String, AuditChange> changes, ActionOutcome outcome) {
        return changes != null && changes.isEmpty() && outcome.outcome() == AuditOutcome.SUCCESS;
    }

    private static Map<String, Object> detailsOf(AuditCall auditCall, Object result) {
        return AuditEntry.builder()
                .action(auditCall.action())
                .details(auditCall.detailsOf().apply(result))
                .build()
                .plainDetails();
    }

    private static String sensitiveReadKeyOf(AuditCall auditCall, AuditContext context, String targetId,
                                             Map<String, Object> details) {
        String storedDetails = details == null ? "" : new Document(new TreeMap<>(details)).toJson();
        String actor = context == null ? "" : context.actor().identity();
        return String.join(":", READ_RECORDED, auditCall.action().getName(), String.valueOf(auditCall.targetType()),
                targetId, actor, storedDetails);
    }

    private boolean record(AuditCall auditCall, AuditContext context, Supplier<AuditEntry> entry) {
        try {
            return recorder.recordAudited(entry.get(), context);
        } catch (RuntimeException e) {
            log.error("Audit event of {} not recorded", auditCall.action().getName(), e);
            return false;
        }
    }

    private static void storeOrHold(Runnable store) {
        List<Runnable> heldFailures = HELD_FAILURES.get();
        if (heldFailures == null) {
            store.run();
        } else {
            heldFailures.add(store);
        }
    }

    private void storeOnce(AuditCall auditCall, ActionOutcome failed, Throwable failure, String systemJobKey,
                           AuditContext context, Supplier<AuditEntry> entry) {
        if (failed != null && storeFailure(auditCall, failed, failure, systemJobKey, context, entry)) {
            RecordedFailures.add(failure);
        }
    }

    private boolean storeFailure(AuditCall auditCall, ActionOutcome failed, Throwable failure, String systemJobKey,
                                 AuditContext context, Supplier<AuditEntry> entry) {
        boolean oncePerKey = auditCall.repeatKey() != null
                && (failed.outcome() == AuditOutcome.REFUSED || outcomeResolver.isThrottled(failure));
        BooleanSupplier store = oncePerKey
                ? () -> recordOnce(auditCall, context, entry, failure)
                : () -> record(auditCall, context, entry);
        return systemJobKey == null
                ? store.getAsBoolean()
                : recorder.storeUnresolvedFailureOnce(auditCall.action(), failed.outcome(), systemJobKey, store);
    }

    private boolean recordOnce(AuditCall auditCall, AuditContext context, Supplier<AuditEntry> entry,
                               Throwable refusal) {
        try {
            String kind = refusal instanceof HasAuditReason named
                    ? named.auditReason() : ClassUtils.getShortName(refusal.getClass());
            String key = auditCall.repeatKey() + ":" + kind;
            return recorder.recordAuditedOnce(entry.get(), key, context);
        } catch (RuntimeException e) {
            log.error("Audit event of {} not recorded", auditCall.action().getName(), e);
            return false;
        }
    }

    private static AuditEntry.AuditEntryBuilder entry(AuditCall auditCall, String targetId, LoadedTarget latest,
                                                      LoadedTarget before, Map<String, AuditChange> changes,
                                                      Map<String, Object> details, Object result,
                                                      ActionOutcome outcome) {
        AuditEntry.AuditEntryBuilder entry = AuditEntry.builder()
                .action(auditCall.action())
                .outcome(outcome.outcome())
                .reason(outcome.reason())
                .targetType(auditCall.targetType())
                .tenantId(tryGet("tenant id", auditCall, () -> auditCall.tenantIdOf().apply(result)))
                .targetId(targetId)
                .targetTenantId(latest == null ? null : latest.tenantId())
                .details(CollectionUtils.isEmpty(details) ? null : details)
                .changes(CollectionUtils.isEmpty(changes) ? null : changes);
        LoadedTarget loadedLatest = auditCall.ignoresTargetOrganizationAndDevice() ? null : latest;
        LoadedTarget loadedBefore = auditCall.ignoresTargetOrganizationAndDevice() ? null : before;
        String organizationId = firstNonNull(
                fromTarget(loadedLatest, LoadedTarget::organizationId, "organization id", auditCall),
                fromTarget(loadedBefore, LoadedTarget::organizationId, "organization id", auditCall));
        String deviceId = firstNonNull(fromTarget(loadedLatest, LoadedTarget::deviceId, "device id", auditCall),
                fromTarget(loadedBefore, LoadedTarget::deviceId, "device id", auditCall));
        String targetName = firstNonNull(fromTarget(latest, LoadedTarget::name, "target name", auditCall),
                fromTarget(before, LoadedTarget::name, "target name", auditCall));
        return entry
                .targetName(loadedOrFromResult(targetName, "target name", auditCall, auditCall.targetNameOf(), result))
                .organizationId(loadedOrFromResult(organizationId, "organization id", auditCall,
                        auditCall.organizationIdOf(), result))
                .deviceId(loadedOrFromResult(deviceId, "device id", auditCall, auditCall.deviceIdOf(), result));
    }

    private static String fromTarget(LoadedTarget target, Function<LoadedTarget, String> field, String what,
                                     AuditCall auditCall) {
        return target == null ? null : tryGet(what, auditCall, () -> field.apply(target));
    }

    private static String loadedOrFromResult(String loaded, String what, AuditCall auditCall,
                                             Function<Object, String> fromResult, Object result) {
        return loaded != null ? loaded : tryGet(what, auditCall, () -> fromResult.apply(result));
    }

    private List<AuditAction> childActionsToRecord(AuditCall auditCall, boolean compares, LoadedTarget before,
                                                   LoadedTarget after, ActionOutcome outcome) {
        boolean created = before == null && auditCall.action().getName().endsWith(CREATE_SUFFIX);
        boolean applies = compares && after != null && (before != null || created)
                && outcome.outcome() == AuditOutcome.SUCCESS && !after.target().childActions().isEmpty();
        if (!applies) {
            return List.of();
        }
        Document beforeFields = before == null ? new Document() : documentConverter.toDocument(before.document());
        Document afterFields = documentConverter.toDocument(after.document());
        return after.target().childActions().entrySet().stream()
                .filter(childAction -> Boolean.TRUE.equals(afterFields.get(childAction.getKey()))
                        && !Boolean.TRUE.equals(beforeFields.get(childAction.getKey())))
                .map(Map.Entry::getValue)
                .filter(childAction -> childAction != auditCall.action())
                .toList();
    }

    private static <T> T tryGet(String what, AuditCall auditCall, Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (RuntimeException e) {
            log.error("Audit could not work out the {} of {}", what, auditCall.action().getName(), e);
            return null;
        }
    }
}
