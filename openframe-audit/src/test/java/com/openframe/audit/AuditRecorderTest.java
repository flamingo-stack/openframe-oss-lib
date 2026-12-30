package com.openframe.audit;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.AuditTenantResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static com.openframe.core.constants.HttpHeaders.X_API_KEY_ID;
import static com.openframe.core.constants.HttpHeaders.X_USER_ID;
import static com.openframe.data.model.audit.AuditConstants.ACTOR_ATTRIBUTE;
import static com.openframe.data.model.audit.AuditConstants.ONCE_WINDOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditRecorderTest {

    private static final String SUPER_TENANT_ID = "super-tenant";
    private static final String SERVED_TENANT_ID = "tenant-1";
    private static final String USER_ID = "user-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ENDPOINT = "GET /api/users";
    private static final Instant START = Instant.parse("2026-11-16T10:00:00Z");
    private static final AuditRequestInfo REQUEST_INFO =
            new AuditRequestInfo("203.0.113.5", "Mingo", "request-7", "session-7");

    @Mock private ApiKeyRepository apiKeyRepository;
    @Mock private AuditTenantResolver tenantResolver;
    @Mock private AuditOutcomeResolver outcomeResolver;
    @Mock private AuditEventWriter writer;
    @Mock private AuditClock auditClock;
    @Captor private ArgumentCaptor<List<AuditEntry>> entriesCaptor;

    private final Logger logger = (Logger) LoggerFactory.getLogger(AuditRecorder.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Instant now = START;

    private AuditRecorder recorder;

    @BeforeEach
    void setUp() {
        recorder = new AuditRecorder(apiKeyRepository, tenantResolver, outcomeResolver, writer, new AuditClock(), true);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void clearContexts() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        logger.detachAppender(appender);
    }

    @Test
    void context_userToken_isTheUserOfTheToken() {
        when(tenantResolver.superTenantId()).thenReturn(SUPER_TENANT_ID);
        signIn(USER_ID, SERVED_TENANT_ID, Map.of("email", "anna@acme.com", "roles", List.of("ADMIN")));

        assertThat(recorder.context().actor()).isEqualTo(
                AuditActor.fromUser(USER_ID, "anna@acme.com", List.of("ADMIN"), SERVED_TENANT_ID, SUPER_TENANT_ID));
    }

    @Test
    void context_agentToken_isTheDeviceOfItsMachine() {
        signIn("agent-client", SERVED_TENANT_ID, Map.of("roles", List.of("AGENT"), "machine_id", MACHINE_ID));

        assertThat(recorder.context().actor())
                .isEqualTo(AuditActor.fromAgent(MACHINE_ID, List.of("AGENT"), SERVED_TENANT_ID));
    }

    @Test
    void context_requestDeclaresAnActor_takesItOverTheToken() {
        signIn(USER_ID, SERVED_TENANT_ID, Map.of("roles", List.of("ADMIN")));
        currentRequest().setAttribute(ACTOR_ATTRIBUTE, AuditActor.staff("staff-2"));

        assertThat(recorder.context().actor()).isEqualTo(AuditActor.staff("staff-2"));
    }

    @Test
    void context_tokenAndApiKeyHeader_takesTheTokenActor() {
        when(tenantResolver.superTenantId()).thenReturn(SUPER_TENANT_ID);
        signIn(USER_ID, SERVED_TENANT_ID, Map.of("email", "anna@acme.com", "roles", List.of("ADMIN")));
        currentRequest().addHeader(X_API_KEY_ID, "key-1");

        assertThat(recorder.context().actor()).isEqualTo(
                AuditActor.fromUser(USER_ID, "anna@acme.com", List.of("ADMIN"), SERVED_TENANT_ID, SUPER_TENANT_ID));
    }

    @Test
    void context_apiKeyHeader_isTheKeyActingForItsOwner() {
        MockHttpServletRequest request = currentRequest();
        request.addHeader(X_API_KEY_ID, "key-1");
        request.addHeader(X_USER_ID, "user-of-the-header");
        ApiKey key = ApiKey.builder().keyId("key-1").name("Billing sync").tenantId("tenant-3").userId(USER_ID).build();
        when(apiKeyRepository.findById("key-1")).thenReturn(Optional.of(key));

        assertThat(recorder.context().actor()).isEqualTo(AuditActor.fromApiKey(key));
    }

    @Test
    void context_unknownApiKey_isTheKeyByItsId() {
        MockHttpServletRequest request = currentRequest();
        request.addHeader(X_API_KEY_ID, "key-9");
        request.addHeader(X_USER_ID, USER_ID);
        when(apiKeyRepository.findById("key-9")).thenReturn(Optional.empty());

        assertThat(recorder.context().actor()).isEqualTo(AuditActor.unknownApiKey("key-9", USER_ID));
    }

    @Test
    void context_noTokenAndNoApiKey_isTheSystem() {
        currentRequest();

        assertThat(recorder.context().actor()).isEqualTo(AuditActor.system());
    }

    @Test
    void context_actorGivenOutsideAnyContext_takesTheSourceOfTheRequest() {
        currentRequest().addHeader("X-Client-Ip", "203.0.113.24");
        AuditActor job = AuditActor.system("invoice-sync");

        assertThat(recorder.context(job))
                .extracting(AuditContext::actor, context -> context.requestInfo().ip(), AuditContext::parentEventId)
                .containsExactly(job, "203.0.113.24", null);
    }

    @Test
    void context_actorGivenInsideADeclaredContext_keepsItsSourceAndEvent() {
        AuditActor job = AuditActor.system("invoice-sync");

        AuditContext context = recorder.runInContext(declaredContext("event-1"), () -> recorder.context(job));

        assertThat(context).isEqualTo(new AuditContext(job, REQUEST_INFO, "event-1"));
    }

    @Test
    void rootEventId_callInsideAnotherCall_isTheEventOfTheFirstOne() {
        // setup
        AuditContext innerCall = declaredContext("event-1").withParent("event-2");

        // execution
        String rootEventId = recorder.runInContext(innerCall, recorder::rootEventId);

        // verifications
        assertThat(rootEventId).isEqualTo("event-1");
    }

    @Test
    void requestInfo_tokenWithSessionAndALoginSession_takesTheTokensSession() {
        signIn(USER_ID, SERVED_TENANT_ID, Map.of("roles", List.of("ADMIN"), "sid", "session-1"));
        currentRequest().setSession(new MockHttpSession(null, "login-session"));

        assertThat(recorder.requestInfo().sessionId()).isEqualTo("session-1");
    }

    @Test
    void requestInfo_loginSessionWithoutToken_isTheHashOfTheSessionId() {
        currentRequest().setSession(new MockHttpSession(null, "abc"));

        assertThat(recorder.requestInfo().sessionId())
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void requestInfo_noTokenAndNoLoginSession_hasNoSession() {
        currentRequest();

        assertThat(recorder.requestInfo().sessionId()).isNull();
    }

    @Test
    void context_auditOff_doesNotLookTheApiKeyUp() {
        AuditRecorder off = recorderWithTheAuditOff();
        currentRequest().addHeader(X_API_KEY_ID, "key-1");

        assertThat(off.context().actor()).isEqualTo(AuditActor.system());
        verifyNoInteractions(apiKeyRepository);
    }

    @Test
    void record_auditOff_recordsNothing() {
        AuditRecorder off = recorderWithTheAuditOff();

        boolean recorded = off.record(entry());

        assertThat(recorded).isFalse();
        verifyNoInteractions(writer);
    }

    @Test
    void record_givenContext_recordsTheEventInThatContext() {
        // setup
        AuditEntry entry = entry();
        AuditContext given = declaredContext("event-1");

        // execution
        recorder.record(entry, given);

        // verifications
        verify(writer).write(List.of(entry), given, true);
    }

    @Test
    void record_writerBreaks_logsTheEntriesAndReturnsFalse() {
        AuditEntry entry = ticketArchive("ticket-1");
        AuditContext context = declaredContext(null);
        when(writer.write(List.of(entry), context, true))
                .thenThrow(new IllegalArgumentException("No enum constant UserStatus.ARCHIVED"));

        boolean recorded = recorder.record(entry, context);

        assertThat(recorded).isFalse();
        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage).singleElement().asString()
                .startsWith("Audit events not recorded: [AuditEntry(")
                .contains("action=TICKET_ARCHIVE", "targetId=ticket-1");
    }

    @Test
    void runInContext_innerContextEnds_restoresTheOuterOne() {
        AuditContext outer = declaredContext("event-1");

        AuditContext context = recorder.runInContext(outer, () -> {
            recorder.runInContext(new AuditContext(AuditActor.system("invoice-sync"), REQUEST_INFO, "event-2"), () -> {
            });
            return recorder.context();
        });

        assertThat(context).isEqualTo(outer);
    }

    @Test
    void runInContext_workThrows_leavesNoContextBehind() {
        assertThatThrownBy(() -> recorder.runInContext(declaredContext("event-1"), () -> {
            throw new IllegalStateException("job failed");
        })).isInstanceOf(IllegalStateException.class).hasMessage("job failed");

        assertThat(recorder.parentEventId()).isNull();
    }

    @Test
    void wrapInCurrentContext_runOutsideTheContext_runsUnderTheCallersContext() {
        AuditContext declared = declaredContext("event-1");
        Supplier<AuditContext> later = recorder.runInContext(declared, () -> recorder.wrapInCurrentContext(() -> recorder.context()));

        assertThat(later.get()).isEqualTo(declared);
    }

    @Test
    void wrapInCurrentContext_workWithoutAResultRunsLater_recordsItsEventInTheCallersContext() {
        // setup
        AuditEntry entry = entry();
        AuditContext declared = declaredContext("event-1");
        Runnable work = () -> recorder.record(entry);
        Runnable later = recorder.runInContext(declared, () -> recorder.wrapInCurrentContext(work));

        // execution
        later.run();

        // verifications
        verify(writer).write(List.of(entry), declared, true);
    }

    @Test
    void declareParent_scopeClosed_tracksTheChildrenOfItsEventOnlyWhileOpen() {
        recorder.declareParent(declaredContext("event-1")).close();

        InOrder order = inOrder(writer);
        order.verify(writer).trackChildrenOf("event-1");
        order.verify(writer).stopTrackingChildrenOf("event-1");
    }

    @Test
    void declareParent_scopeClosed_leavesNoParentBehind() {
        recorder.declareParent(declaredContext("event-1")).close();

        assertThat(recorder.parentEventId()).isNull();
    }

    @Test
    void runAsSystemJob_workRuns_knowsTheKeyOfItsJob() {
        // execution
        String key = recorder.runAsSystemJob("pr-12:tenant-12", recorder::systemJobKey);

        // verifications
        assertThat(key).isEqualTo("pr-12:tenant-12");
    }

    @Test
    void runAsSystemJob_workThrows_leavesNoSystemJobBehind() {
        assertThatThrownBy(() -> recorder.runAsSystemJob("pr-12:tenant-12", () -> {
            throw new IllegalStateException("Domain already taken");
        })).isInstanceOf(IllegalStateException.class).hasMessage("Domain already taken");

        assertThat(recorder.inSystemJob()).isFalse();
    }

    @Test
    void recordOnce_sameKeyTwice_recordsOnce() {
        AuditEntry denial = denial();
        when(writer.write(eq(List.of(denial)), any(), eq(true))).thenReturn(true);

        recorder.recordOnce(denial, ENDPOINT);
        recorder.recordOnce(denial, ENDPOINT);

        verify(writer).write(eq(List.of(denial)), any(), eq(true));
    }

    @Test
    void recordOnce_firstEventNotStored_doesNotTryAgainWithinTheWindow() {
        AuditEntry denial = denial();
        when(writer.write(eq(List.of(denial)), any(), eq(true))).thenReturn(false);

        recorder.recordOnce(denial, ENDPOINT);
        recorder.recordOnce(denial, ENDPOINT);

        verify(writer).write(eq(List.of(denial)), any(), eq(true));
    }

    @Test
    void recordOnce_sameKeyAfterTheWindow_recordsItAgain() {
        AuditEntry denial = denial();
        storesEventsOfTheServedTenant(AuditActor.system());
        AuditRecorder timed = recorderAtTheTestsTime();

        timed.recordOnce(denial, ENDPOINT);
        now = START.plus(ONCE_WINDOW);
        timed.recordOnce(denial, ENDPOINT);

        verify(writer, times(2)).write(eq(List.of(denial)), any(), eq(true));
    }

    @Test
    void recordOnce_sameKeyJustBeforeTheWindowEnds_recordsOnce() {
        AuditEntry denial = denial();
        storesEventsOfTheServedTenant(AuditActor.system());
        AuditRecorder timed = recorderAtTheTestsTime();

        timed.recordOnce(denial, ENDPOINT);
        now = START.plus(ONCE_WINDOW).minusMillis(1);
        timed.recordOnce(denial, ENDPOINT);

        verify(writer).write(eq(List.of(denial)), any(), eq(true));
    }

    @Test
    void recordOnce_sameKeyOfAnotherAction_recordsItToo() {
        AuditEntry denial = denial();
        AuditEntry mismatch = AuditEntry.builder()
                .action(AuditAction.AUTH_TENANT_MISMATCH_REFUSE)
                .outcome(AuditOutcome.REFUSED)
                .build();
        storesEventsOfTheServedTenant(AuditActor.system());

        recorder.recordOnce(denial, ENDPOINT);
        recorder.recordOnce(mismatch, ENDPOINT);

        verify(writer).write(eq(List.of(denial)), any(), eq(true));
        verify(writer).write(eq(List.of(mismatch)), any(), eq(true));
    }

    @Test
    void recordOnce_sameKeyWithAnotherOutcomeWithinTheWindow_recordsItToo() {
        AuditEntry refused = denial();
        AuditEntry failed = denial().toBuilder().outcome(AuditOutcome.FAILURE).build();
        when(writer.write(any(), any(), eq(true))).thenReturn(true);

        recorder.recordOnce(refused, ENDPOINT);
        recorder.recordOnce(failed, ENDPOINT);

        verify(writer).write(eq(List.of(refused)), any(), eq(true));
        verify(writer).write(eq(List.of(failed)), any(), eq(true));
    }

    @Test
    void recordOnce_otherKey_recordsItToo() {
        AuditEntry denial = denial();
        storesEventsOfTheServedTenant(AuditActor.system());

        recorder.recordOnce(denial, ENDPOINT);
        recorder.recordOnce(denial, "GET /api/devices");

        verify(writer, times(2)).write(eq(List.of(denial)), any(), eq(true));
    }

    @Test
    void recordOnce_sameKeyForAnotherActor_recordsItToo() {
        AuditEntry denial = denial();
        storesEventsOfTheServedTenant(AuditActor.system("invoice-sync"), AuditActor.system("script-watchdog"));

        recorder.runInContext(contextOf(AuditActor.system("invoice-sync")), () -> recorder.recordOnce(denial, ENDPOINT));
        recorder.runInContext(contextOf(AuditActor.system("script-watchdog")), () -> recorder.recordOnce(denial, ENDPOINT));

        verify(writer, times(2)).write(eq(List.of(denial)), any(), eq(true));
    }

    @Test
    void recordOnce_sameKeyForMingoActingForAnotherUser_recordsItToo() {
        AuditEntry denial = denial();
        storesEventsOfTheServedTenant(AuditActor.mingo("user-1"), AuditActor.mingo("user-2"));

        recorder.runInContext(contextOf(AuditActor.mingo("user-1")), () -> recorder.recordOnce(denial, ENDPOINT));
        recorder.runInContext(contextOf(AuditActor.mingo("user-2")), () -> recorder.recordOnce(denial, ENDPOINT));

        verify(writer, times(2)).write(eq(List.of(denial)), any(), eq(true));
    }

    @Test
    void recordOnce_sameKeyInAnotherTenant_recordsItToo() {
        AuditEntry inOneTenant = denial().toBuilder().tenantId("tenant-1").build();
        AuditEntry inAnotherTenant = denial().toBuilder().tenantId("tenant-2").build();
        when(tenantResolver.tenantFor(AuditActor.system(), "tenant-1")).thenReturn("tenant-1");
        when(tenantResolver.tenantFor(AuditActor.system(), "tenant-2")).thenReturn("tenant-2");

        recorder.recordOnce(inOneTenant, ENDPOINT);
        recorder.recordOnce(inAnotherTenant, ENDPOINT);

        verify(writer).write(eq(List.of(inOneTenant)), any(), eq(true));
        verify(writer).write(eq(List.of(inAnotherTenant)), any(), eq(true));
    }

    @Test
    void recordOnce_sameKeyAgainForAParentOfStoredEvents_recordsItAgain() {
        AuditContext context = contextOf(AuditActor.system());
        AuditEntry parent = denialOfAParent(true);

        recorder.recordOnce(denial(), ENDPOINT, context, ONCE_WINDOW);
        recorder.recordOnce(parent, ENDPOINT, context, ONCE_WINDOW);

        verify(writer).write(List.of(parent), context, true);
    }

    @Test
    void recordOnce_sameKeyAgainForAnEventWithNoStoredChildren_recordsOnce() {
        AuditContext context = contextOf(AuditActor.system());
        AuditEntry childless = denialOfAParent(false);

        recorder.recordOnce(denial(), ENDPOINT, context, ONCE_WINDOW);
        recorder.recordOnce(childless, ENDPOINT, context, ONCE_WINDOW);

        verify(writer, never()).write(List.of(childless), context, true);
    }

    @Test
    void recordOnce_parentOfStoredEventsNotStoredWithinTheWindow_repeatsStillCountAsRecorded() {
        AuditContext context = contextOf(AuditActor.system());
        AuditEntry first = denial();
        AuditEntry parent = denialOfAParent(true);
        when(writer.write(List.of(first), context, true)).thenReturn(true);
        when(writer.write(List.of(parent), context, true)).thenReturn(false);
        recorder.recordOnce(first, ENDPOINT, context, ONCE_WINDOW);
        recorder.recordOnce(parent, ENDPOINT, context, ONCE_WINDOW);

        boolean repeatRecorded = recorder.recordOnce(first, ENDPOINT, context, ONCE_WINDOW);

        assertThat(repeatRecorded).isTrue();
    }

    @Test
    void recordOnce_failureWhoseEventIsStored_recordsItsOutcomeAndMarksItRecorded() {
        IllegalStateException denied = billingDenial();
        when(writer.write(any(), any(), eq(true))).thenReturn(true);

        recorder.recordOnce(billingRefusal(), denied, ENDPOINT);

        assertThat(recordedEntries()).extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(tuple(AuditAction.BILLING_ACCESS_REFUSE, AuditOutcome.REFUSED,
                        "Billing is managed by the owner"));
        assertThat(RecordedFailures.contains(denied)).isTrue();
    }

    @Test
    void recordOnce_failureUnderTheSameKeyAgainWithinTheWindow_recordsNothingMoreAndMarksItRecorded() {
        IllegalStateException repeat = billingDenial();
        when(writer.write(any(), any(), eq(true))).thenReturn(true);

        recorder.recordOnce(billingRefusal(), billingDenial(), ENDPOINT);
        recorder.recordOnce(billingRefusal(), repeat, ENDPOINT);

        verify(writer).write(any(), any(), eq(true));
        assertThat(RecordedFailures.contains(repeat)).isTrue();
    }

    @Test
    void recordOnce_failureRepeatedWhileTheFirstEventIsBeingStored_marksTheRepeatRecorded() {
        IllegalStateException repeat = billingDenial();
        when(writer.write(any(), any(), eq(true))).thenAnswer(_ -> {
            recorder.recordOnce(billingRefusal(), repeat, ENDPOINT);
            return true;
        });

        recorder.recordOnce(billingRefusal(), billingDenial(), ENDPOINT);

        verify(writer).write(any(), any(), eq(true));
        assertThat(RecordedFailures.contains(repeat)).isTrue();
    }

    @Test
    void recordOnce_failureRepeatedAfterTheFirstEventWasNotStored_leavesTheRepeatUnmarked() {
        IllegalStateException repeat = billingDenial();
        when(writer.write(any(), any(), eq(true))).thenReturn(false);

        recorder.recordOnce(billingRefusal(), billingDenial(), ENDPOINT);
        recorder.recordOnce(billingRefusal(), repeat, ENDPOINT);

        verify(writer).write(any(), any(), eq(true));
        assertThat(RecordedFailures.contains(repeat)).isFalse();
    }

    @Test
    void recordOnce_firstStoreDiesWithAnError_leavesTheRepeatUnmarked() {
        IllegalStateException repeat = billingDenial();
        when(writer.write(any(), any(), eq(true))).thenThrow(new StackOverflowError());

        assertThatThrownBy(() -> recorder.recordOnce(billingRefusal(), billingDenial(), ENDPOINT))
                .isInstanceOf(StackOverflowError.class);
        recorder.recordOnce(billingRefusal(), repeat, ENDPOINT);

        verify(writer).write(any(), any(), eq(true));
        assertThat(RecordedFailures.contains(repeat)).isFalse();
    }

    @Test
    void recordOnce_failureWhoseEventIsNotStored_leavesItUnmarked() {
        IllegalStateException denied = billingDenial();
        when(writer.write(any(), any(), eq(true))).thenReturn(false);

        recorder.recordOnce(billingRefusal(), denied, ENDPOINT);

        assertThat(RecordedFailures.contains(denied)).isFalse();
    }

    @Test
    void recordAuditedOnce_sameKeyTwice_recordsOnceWithoutReadingTheTargetAgain() {
        // setup
        AuditEntry denial = denial();
        AuditContext context = contextOf(AuditActor.system());

        // execution
        recorder.recordAuditedOnce(denial, ENDPOINT, context);
        recorder.recordAuditedOnce(denial, ENDPOINT, context);

        // verifications
        verify(writer).write(List.of(denial), context, false);
    }

    @Test
    void isReadRecorded_justBeforeTheWindowEnds_isTrue() {
        // setup
        AuditRecorder timed = recorderAtTheTestsTime();
        timed.markReadRecorded("read-1");
        now = START.plus(ONCE_WINDOW).minusMillis(1);

        // execution
        boolean recorded = timed.isReadRecorded("read-1");

        // verifications
        assertThat(recorded).isTrue();
    }

    @Test
    void isReadRecorded_afterTheWindow_isFalse() {
        // setup
        AuditRecorder timed = recorderAtTheTestsTime();
        timed.markReadRecorded("read-1");
        now = START.plus(ONCE_WINDOW);

        // execution
        boolean recorded = timed.isReadRecorded("read-1");

        // verifications
        assertThat(recorded).isFalse();
    }

    @Test
    void recordFailure_eventStored_marksTheFailureRecorded() {
        IllegalStateException failure = new IllegalStateException("Ticket is archived");
        when(outcomeResolver.ofFailure(failure))
                .thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Ticket is archived"));
        when(writer.write(any(), any(), eq(true))).thenReturn(true);

        recorder.recordFailure(AuditEntry.builder().action(AuditAction.TICKET_ARCHIVE), failure);

        assertThat(RecordedFailures.contains(failure)).isTrue();
    }

    @Test
    void recordFailure_eventNotStored_leavesTheFailureUnmarked() {
        IllegalStateException failure = new IllegalStateException("Ticket is archived");
        when(outcomeResolver.ofFailure(failure))
                .thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Ticket is archived"));
        when(writer.write(any(), any(), eq(true))).thenReturn(false);

        recorder.recordFailure(AuditEntry.builder().action(AuditAction.TICKET_ARCHIVE), failure);

        assertThat(RecordedFailures.contains(failure)).isFalse();
    }

    @Test
    void recordUnresolvedFailure_sameKeyTwice_recordsOnce() {
        AuditEntry failure = failure();
        when(writer.write(eq(List.of(failure)), any(), eq(true))).thenReturn(true);

        recorder.recordUnresolvedFailure(failure, "invoice-1");
        recorder.recordUnresolvedFailure(failure, "invoice-1");

        verify(writer).write(eq(List.of(failure)), any(), eq(true));
    }

    @Test
    void storeUnresolvedFailureOnce_sameFailureTwice_saysOnlyTheFirstIsStored() {
        // execution
        boolean first = storeFailureOfTheJob();
        boolean second = storeFailureOfTheJob();

        // verifications
        assertThat(first).isTrue();
        assertThat(second).isFalse();
    }

    @Test
    void recordUnresolvedFailure_storeDiesWithAnError_recordsItOnTheNextRun() {
        AuditEntry failure = failure();
        when(writer.write(eq(List.of(failure)), any(), eq(true))).thenThrow(new StackOverflowError()).thenReturn(true);

        assertThatThrownBy(() -> recorder.recordUnresolvedFailure(failure, "invoice-1"))
                .isInstanceOf(StackOverflowError.class);
        recorder.recordUnresolvedFailure(failure, "invoice-1");

        verify(writer, times(2)).write(eq(List.of(failure)), any(), eq(true));
    }

    @Test
    void recordUnresolvedFailure_failureResolved_recordsItAgain() {
        AuditEntry failure = failure();
        when(writer.write(eq(List.of(failure)), any(), eq(true))).thenReturn(true);

        recorder.recordUnresolvedFailure(failure, "invoice-1");
        recorder.failureResolved(AuditAction.TICKET_ARCHIVE, "invoice-1");
        recorder.recordUnresolvedFailure(failure, "invoice-1");

        verify(writer, times(2)).write(eq(List.of(failure)), any(), eq(true));
    }

    @Test
    void recordUnresolvedFailure_otherKey_recordsItToo() {
        AuditEntry failure = failure();
        when(writer.write(eq(List.of(failure)), any(), eq(true))).thenReturn(true);

        recorder.recordUnresolvedFailure(failure, "invoice-1");
        recorder.recordUnresolvedFailure(failure, "invoice-2");

        verify(writer, times(2)).write(eq(List.of(failure)), any(), eq(true));
    }

    @Test
    void recordUnresolvedFailure_sameKeyOfAnotherAction_recordsItToo() {
        AuditEntry archiveFailure = failure();
        AuditEntry updateFailure = AuditEntry.builder().action(AuditAction.TICKET_UPDATE).outcome(AuditOutcome.FAILURE).build();
        when(writer.write(any(), any(), eq(true))).thenReturn(true);

        recorder.recordUnresolvedFailure(archiveFailure, "invoice-1");
        recorder.recordUnresolvedFailure(updateFailure, "invoice-1");

        verify(writer).write(eq(List.of(archiveFailure)), any(), eq(true));
        verify(writer).write(eq(List.of(updateFailure)), any(), eq(true));
    }

    @Test
    void recordUnresolvedFailure_firstEventNotStored_recordsItAgainOnce() {
        AuditEntry failure = failure();
        when(writer.write(eq(List.of(failure)), any(), eq(true))).thenReturn(false, true);

        recorder.recordUnresolvedFailure(failure, "invoice-1");
        recorder.recordUnresolvedFailure(failure, "invoice-1");
        recorder.recordUnresolvedFailure(failure, "invoice-1");

        verify(writer, times(2)).write(eq(List.of(failure)), any(), eq(true));
    }

    @Test
    void recordUnresolvedFailure_sameKeyWithAnotherOutcome_recordsEachOutcomeOnce() {
        AuditEntry failed = failure();
        AuditEntry refused = failure().toBuilder().outcome(AuditOutcome.REFUSED).build();
        when(writer.write(any(), any(), eq(true))).thenReturn(true);

        recorder.recordUnresolvedFailure(failed, "invoice-1");
        recorder.recordUnresolvedFailure(refused, "invoice-1");
        recorder.recordUnresolvedFailure(failed, "invoice-1");
        recorder.recordUnresolvedFailure(refused, "invoice-1");

        verify(writer).write(eq(List.of(failed)), any(), eq(true));
        verify(writer).write(eq(List.of(refused)), any(), eq(true));
    }

    @Test
    void recordUnresolvedFailure_oneOutcomeNotStored_recordsOnlyThatOutcomeAgain() {
        AuditEntry failed = failure();
        AuditEntry refused = failure().toBuilder().outcome(AuditOutcome.REFUSED).build();
        when(writer.write(eq(List.of(failed)), any(), eq(true))).thenReturn(true);
        when(writer.write(eq(List.of(refused)), any(), eq(true))).thenReturn(false, true);

        recorder.recordUnresolvedFailure(failed, "invoice-1");
        recorder.recordUnresolvedFailure(refused, "invoice-1");
        recorder.recordUnresolvedFailure(failed, "invoice-1");
        recorder.recordUnresolvedFailure(refused, "invoice-1");

        verify(writer).write(eq(List.of(failed)), any(), eq(true));
        verify(writer, times(2)).write(eq(List.of(refused)), any(), eq(true));
    }

    private List<AuditEntry> recordedEntries() {
        verify(writer).write(entriesCaptor.capture(), any(), eq(true));
        return entriesCaptor.getValue();
    }

    private static AuditContext declaredContext(String parentEventId) {
        return new AuditContext(AuditActor.system("script-watchdog"), REQUEST_INFO, parentEventId);
    }

    private static AuditContext contextOf(AuditActor actor) {
        return new AuditContext(actor, REQUEST_INFO, null);
    }

    private static AuditEntry entry() {
        return AuditEntry.builder().action(AuditAction.TICKET_ARCHIVE).outcome(AuditOutcome.SUCCESS).build();
    }

    private static AuditEntry ticketArchive(String ticketId) {
        return entry().toBuilder().targetId(ticketId).build();
    }

    private IllegalStateException billingDenial() {
        IllegalStateException denied = new IllegalStateException("Billing is managed by the owner");
        when(outcomeResolver.ofFailure(denied))
                .thenReturn(new ActionOutcome(AuditOutcome.REFUSED, "Billing is managed by the owner"));
        return denied;
    }

    private static AuditEntry.AuditEntryBuilder billingRefusal() {
        return AuditEntry.builder().action(AuditAction.BILLING_ACCESS_REFUSE);
    }

    private AuditRecorder recorderWithTheAuditOff() {
        return new AuditRecorder(apiKeyRepository, tenantResolver, outcomeResolver, writer, new AuditClock(), false);
    }

    private AuditRecorder recorderAtTheTestsTime() {
        when(auditClock.now()).thenAnswer(_ -> now);
        return new AuditRecorder(apiKeyRepository, tenantResolver, outcomeResolver, writer, auditClock, true);
    }

    private void storesEventsOfTheServedTenant(AuditActor... actors) {
        when(writer.write(any(), any(), eq(true))).thenReturn(true);
        for (AuditActor actor : actors) {
            when(tenantResolver.tenantFor(actor, null)).thenReturn(SERVED_TENANT_ID);
        }
    }

    private static AuditEntry denial() {
        return AuditEntry.builder().action(AuditAction.AUTH_ACCESS_REFUSE).outcome(AuditOutcome.REFUSED).build();
    }

    private AuditEntry denialOfAParent(boolean childrenStored) {
        when(writer.hasChildren("event-2")).thenReturn(childrenStored);
        return denial().toBuilder().id("event-2").build();
    }

    private static AuditEntry failure() {
        return AuditEntry.builder().action(AuditAction.TICKET_ARCHIVE).outcome(AuditOutcome.FAILURE).build();
    }

    private boolean storeFailureOfTheJob() {
        return recorder.storeUnresolvedFailureOnce(AuditAction.TICKET_ARCHIVE, AuditOutcome.FAILURE, "invoice-1",
                () -> true);
    }

    private static MockHttpServletRequest currentRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return request;
    }

    private static void signIn(String subject, String tenantId, Map<String, Object> claims) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(subject)
                .claim("tenant_id", tenantId)
                .claims(all -> all.putAll(claims))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }
}
