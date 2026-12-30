package com.openframe.audit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.AuditTenantResolver;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static com.openframe.core.constants.HttpHeaders.X_API_KEY_ID;
import static com.openframe.core.constants.HttpHeaders.X_USER_ID;
import static com.openframe.data.model.audit.AuditConstants.ACTOR_ATTRIBUTE;
import static com.openframe.data.model.audit.AuditConstants.ONCE_WINDOW;
import static com.openframe.data.model.audit.AuditConstants.SESSION_CLAIM;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditRecorder {

    private static final ThreadLocal<AuditContext> DECLARED_CONTEXT = new ThreadLocal<>();
    private static final ThreadLocal<String> SYSTEM_JOB_KEY = new ThreadLocal<>();
    private static final int CACHE_MAX_ENTRIES = 10_000;

    private final ApiKeyRepository apiKeyRepository;
    private final AuditTenantResolver tenantResolver;
    private final AuditOutcomeResolver outcomeResolver;
    private final AuditEventWriter writer;
    private final AuditClock auditClock;
    @Value("${openframe.audit.enabled}")
    private final boolean enabled;
    private final Cache<String, Set<AuditOutcome>> unresolvedFailures = Caffeine.newBuilder()
            .maximumSize(CACHE_MAX_ENTRIES)
            .build();
    private final Cache<String, FirstEvent> recordedOnce = Caffeine.newBuilder()
            .expireAfter(Expiry.writing((String _, FirstEvent first) -> first.window()))
            .maximumSize(CACHE_MAX_ENTRIES)
            .ticker(this::nanosNow)
            .build();

    private long nanosNow() {
        return TimeUnit.MILLISECONDS.toNanos(auditClock.now().toEpochMilli());
    }

    /**
     * The context set by {@link #runInContext(AuditContext, AuditedWork)}. Outside it, a context built from the
     * request: the actor is the one the request names, or the token's owner, or the API key. When the request has
     * none of them, or audit is off, the actor is the system.
     */
    public AuditContext context() {
        return Objects.requireNonNullElseGet(DECLARED_CONTEXT.get(),
                () -> context(actorOf(currentJwt(), currentRequest())));
    }

    /**
     * The current context with this actor in place of its own actor. The parent event stays the same.
     */
    public AuditContext context(AuditActor actor) {
        AuditContext declared = DECLARED_CONTEXT.get();
        return declared == null ? new AuditContext(actor, requestInfo(), null) : declared.withActor(actor);
    }

    /**
     * The id of the event of the audited call running now. Store it in a record whose work finishes later, so the
     * later events are stored under this event. Null outside an audited call.
     */
    public String parentEventId() {
        AuditContext declared = DECLARED_CONTEXT.get();
        return declared == null ? null : declared.parentEventId();
    }

    /**
     * The id of the first event in the chain of parent events above the audited call running now. Null outside an
     * audited call.
     */
    public String rootEventId() {
        AuditContext declared = DECLARED_CONTEXT.get();
        return declared == null ? null : declared.rootEventId();
    }

    /**
     * The current request's IP, user agent and request id from its headers, and its session; all null outside a
     * request.
     */
    public AuditRequestInfo requestInfo() {
        HttpServletRequest request = currentRequest();
        Jwt jwt = currentJwt();
        return AuditRequestInfo.fromHeaders(name -> header(request, name),
                jwt == null ? loginSessionId(request) : jwt.getClaimAsString(SESSION_CLAIM));
    }

    private AuditActor actorOf(AuthPrincipal principal) {
        return principal.getActorType() == ActorType.AGENT
                ? AuditActor.fromAgent(principal.getMachineId(), principal.getRoles(), principal.getTenantId())
                : AuditActor.fromUser(principal.getId(), principal.getEmail(), principal.getRoles(),
                        principal.getTenantId(), tenantResolver.superTenantId());
    }

    private AuditActor actorOf(Jwt jwt, HttpServletRequest request) {
        if (!enabled) {
            return AuditActor.system();
        }
        if (request != null && request.getAttribute(ACTOR_ATTRIBUTE) instanceof AuditActor declared) {
            return declared;
        }
        if (jwt != null) {
            return actorOf(AuthPrincipal.fromJwt(jwt));
        }
        String keyId = header(request, X_API_KEY_ID);
        if (!StringUtils.hasText(keyId)) {
            return AuditActor.system();
        }
        Optional<ApiKey> key = AuditEventWriter.tryFind("API key", () -> apiKeyRepository.findById(keyId));
        return AuditActor.fromApiKey(keyId, key.map(ApiKey::getName).orElse(null),
                key.map(ApiKey::getRoles).orElse(null), key.map(ApiKey::getTenantId).orElse(null),
                header(request, X_USER_ID));
    }

    private static Jwt currentJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication instanceof JwtAuthenticationToken token ? token.getToken() : null;
    }

    private static HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
    }

    private static String header(HttpServletRequest request, String name) {
        return request == null ? null : request.getHeader(name);
    }

    private static String loginSessionId(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        HttpSession session = request.getSession(false);
        return session == null ? null : Sha256.hex(session.getId());
    }

    /**
     * Runs the work so that every event recorded inside it gets this context's actor and parent event. After the
     * work, the previous context is back. With a null context, the work runs with the current context.
     */
    public <R, E extends Throwable> R runInContext(AuditContext context, AuditedWork<R, E> work) throws E {
        if (context == null) {
            return work.run();
        }
        try (AuditScope _ = declare(context)) {
            return work.run();
        }
    }

    /**
     * Like {@link #runInContext(AuditContext, AuditedWork)} for work with no result.
     */
    public void runInContext(AuditContext context, Runnable work) {
        if (context == null) {
            work.run();
            return;
        }
        try (AuditScope _ = declare(context)) {
            work.run();
        }
    }

    private AuditScope declare(AuditContext context) {
        AuditContext outer = DECLARED_CONTEXT.get();
        DECLARED_CONTEXT.set(context);
        return () -> {
            if (outer == null) {
                DECLARED_CONTEXT.remove();
                return;
            }
            DECLARED_CONTEXT.set(outer);
        };
    }

    /**
     * Sets this context until the returned scope is closed. While it is open, when an event is stored under the
     * context's parent event, that parent event is stored too. Use it where the work cannot be passed to
     * {@link #runInContext(AuditContext, AuditedWork)}.
     */
    public AuditScope declareParent(AuditContext context) {
        String parentEventId = context.parentEventId();
        writer.trackChildrenOf(parentEventId);
        AuditScope declared = declare(context);
        return () -> {
            declared.close();
            writer.stopTrackingChildrenOf(parentEventId);
        };
    }

    /**
     * Runs a job's work. When an audited action inside it fails on every run, its failure is stored only the first
     * time, for each action and key. It is stored again only after the action succeeds once. Do not call it inside
     * itself.
     */
    public <R, E extends Throwable> R runAsSystemJob(String key, AuditedWork<R, E> work) throws E {
        SYSTEM_JOB_KEY.set(key);
        try {
            return work.run();
        } finally {
            SYSTEM_JOB_KEY.remove();
        }
    }

    /**
     * Like {@link #runAsSystemJob(String, AuditedWork)} for work with no result.
     */
    public void runAsSystemJob(String key, Runnable work) {
        runAsSystemJob(key, (AuditedWork<Void, RuntimeException>) () -> {
            work.run();
            return null;
        });
    }

    /**
     * Whether the code runs inside {@link #runAsSystemJob(String, AuditedWork)}.
     */
    public boolean inSystemJob() {
        return systemJobKey() != null;
    }

    String systemJobKey() {
        return SYSTEM_JOB_KEY.get();
    }

    /**
     * Returns the work bound to the current context. Use it for work that runs on another thread, so its events keep
     * the actor and parent event.
     */
    public <T> Supplier<T> wrapInCurrentContext(Supplier<T> work) {
        AuditContext context = context();
        return () -> runInContext(context, work::get);
    }

    /**
     * Like {@link #wrapInCurrentContext(Supplier)} for work with no result.
     */
    public Runnable wrapInCurrentContext(Runnable work) {
        AuditContext context = context();
        return () -> runInContext(context, work);
    }

    /**
     * Stores the event. The actor, tenant and parent event come from the current context. The target's name,
     * organization and device come from the target's record, found by the entry's targetId.
     */
    public boolean record(AuditEntry entry) {
        return write(List.of(entry), this::context, true);
    }

    /**
     * Like {@link #record(AuditEntry)}, with this actor in place of the current context's actor.
     */
    public boolean record(AuditEntry entry, AuditActor actor) {
        return write(List.of(entry), () -> context(actor), true);
    }

    /**
     * Like {@link #record(AuditEntry)}, with this context in place of the current context.
     */
    public boolean record(AuditEntry entry, AuditContext context) {
        return write(List.of(entry), () -> context, true);
    }

    /**
     * Like {@link #recordOnce(AuditEntry, String)}, with the outcome and reason filled from the exception.
     */
    public void recordOnce(AuditEntry.AuditEntryBuilder entry, Throwable failure, String key) {
        try {
            if (recordOnce(failed(entry, failure), key)) {
                RecordedFailures.add(failure);
            }
        } catch (RuntimeException e) {
            log.error("Audit event of a failure not recorded", e);
        }
    }

    /**
     * Stores the event once: another event with the same action, outcome, key, tenant and actor within an hour is not
     * stored. An event that other stored events sit under is always stored.
     */
    public boolean recordOnce(AuditEntry entry, String key) {
        return recordOnce(entry, key, this::context, true, ONCE_WINDOW);
    }

    /**
     * Like {@link #recordOnce(AuditEntry, String)}, in the given context and for the given window instead of an hour.
     */
    public boolean recordOnce(AuditEntry entry, String key, AuditContext context, Duration window) {
        return recordOnce(entry, key, () -> context, true, window);
    }

    boolean recordAuditedOnce(AuditEntry entry, String key, AuditContext context) {
        return recordOnce(entry, key, () -> context, false, ONCE_WINDOW);
    }

    boolean isReadRecorded(String readKey) {
        return recordedOnce.getIfPresent(readKey) != null;
    }

    void markReadRecorded(String readKey) {
        recordedOnce.put(readKey, new FirstEvent(true, ONCE_WINDOW));
    }

    private boolean recordOnce(AuditEntry entry, String key, Supplier<AuditContext> contextOfEntry, boolean loadTarget,
                               Duration window) {
        entry.requireOutcome();
        try {
            AuditContext context = contextOfEntry.get();
            AuditActor actor = context.actor();
            String onceKey = String.join(":", entry.getAction().getName(), entry.getOutcome().name(), key,
                    tenantResolver.tenantFor(actor, entry.getTenantId()), actor.identity());
            boolean parentOfStoredEvents = entry.getId() != null && writer.hasChildren(entry.getId());
            FirstEvent first = recordedOnce.asMap().putIfAbsent(onceKey, new FirstEvent(true, window));
            if (first != null && !parentOfStoredEvents) {
                return first.stored();
            }
            boolean stored = false;
            try {
                stored = write(List.of(entry), () -> context, loadTarget);
            } finally {
                if (!stored && first == null) {
                    recordedOnce.put(onceKey, new FirstEvent(false, window));
                }
            }
            return stored;
        } catch (RuntimeException e) {
            log.error("Audit event not recorded for {}", entry.getAction().getName(), e);
            return false;
        }
    }

    /**
     * Like {@link #record(AuditEntry)}, for several entries.
     */
    public void recordAll(List<AuditEntry> entries) {
        write(entries, this::context, true);
    }

    /**
     * Like {@link #recordAll(List)}, without reading the targets' records: the target's name, organization and
     * device come only from the entries.
     */
    public void recordAllWithoutLoadingTargets(List<AuditEntry> entries) {
        write(entries, this::context, false);
    }

    boolean recordAudited(AuditEntry entry, AuditContext context) {
        return write(List.of(entry), () -> context, false);
    }

    private boolean write(List<AuditEntry> entries, Supplier<AuditContext> context, boolean loadTarget) {
        entries.forEach(AuditEntry::requireOutcome);
        if (!enabled || entries.isEmpty()) {
            return false;
        }
        try {
            return writer.write(entries, context.get(), loadTarget);
        } catch (RuntimeException e) {
            log.error("Audit events not recorded: {}", entries, e);
            return false;
        }
    }

    /**
     * Stores the failure. The outcome and reason come from the exception, so the entry is passed without them.
     */
    public void recordFailure(AuditEntry.AuditEntryBuilder entry, Throwable failure) {
        try {
            if (record(failed(entry, failure))) {
                RecordedFailures.add(failure);
            }
        } catch (RuntimeException e) {
            log.error("Audit event of a failure not recorded", e);
        }
    }

    /**
     * Stores a job's failure only the first time, for each action and key. It is stored again only after the action
     * succeeds inside {@link #runAsSystemJob(String, AuditedWork)} with the same key, or after
     * {@link #failureResolved(AuditAction, String)}.
     */
    public void recordUnresolvedFailure(AuditEntry entry, String key) {
        entry.requireOutcome();
        storeUnresolvedFailureOnce(entry.getAction(), entry.getOutcome(), key, () -> record(entry));
    }

    boolean storeUnresolvedFailureOnce(AuditAction action, AuditOutcome outcome, String key, BooleanSupplier store) {
        Set<AuditOutcome> recordedOutcomes = unresolvedFailures.get(failureKey(action, key),
                _ -> ConcurrentHashMap.newKeySet());
        if (!recordedOutcomes.add(outcome)) {
            return false;
        }
        boolean stored = false;
        try {
            stored = store.getAsBoolean();
        } finally {
            if (!stored) {
                recordedOutcomes.remove(outcome);
            }
        }
        return stored;
    }

    /**
     * Like {@link #recordUnresolvedFailure(AuditEntry, String)}, with the outcome and reason filled from the exception.
     */
    public void recordUnresolvedFailure(AuditEntry.AuditEntryBuilder entry, Throwable failure, String key) {
        try {
            recordUnresolvedFailure(failed(entry, failure), key);
        } catch (RuntimeException e) {
            log.error("Audit event of a failure not recorded", e);
        }
    }

    /**
     * Marks the job's failure for this action and key as over, so the next failure is stored again by
     * {@link #recordUnresolvedFailure(AuditEntry, String)}.
     */
    public void failureResolved(AuditAction action, String key) {
        unresolvedFailures.invalidate(failureKey(action, key));
    }

    private AuditEntry failed(AuditEntry.AuditEntryBuilder entry, Throwable failure) {
        ActionOutcome outcome = outcomeResolver.ofFailure(failure);
        return entry.outcome(outcome.outcome()).reason(outcome.reason()).build();
    }

    private static String failureKey(AuditAction action, String key) {
        return action.getName() + ":" + key;
    }

    private record FirstEvent(boolean stored, Duration window) {
    }
}
