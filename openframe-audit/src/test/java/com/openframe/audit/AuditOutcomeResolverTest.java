package com.openframe.audit;

import tools.jackson.databind.ObjectMapper;
import com.openframe.core.dto.HasUserErrors;
import com.openframe.core.exception.AuthErrorCode;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.core.exception.InternalException;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.graphql.relay.InvalidRelayIdException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.stream.Stream;

import static com.openframe.data.model.audit.AuditConstants.UNEXPECTED_FAILURE_REASON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditOutcomeResolverTest {

    private static final String REFUSAL = "Not allowed";

    @Mock
    private ExceptionHandlerStatuses exceptionHandlerStatuses;
    @Mock
    private AuditFailureStatus failureStatus;

    private AuditOutcomeResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new AuditOutcomeResolver(List.of(), exceptionHandlerStatuses, new ObjectMapper());
    }

    @Test
    void ofResult_plainResult_isSuccess() {
        assertThat(resolver.ofResult("done")).isEqualTo(new ActionOutcome(AuditOutcome.SUCCESS, null));
    }

    @Test
    void ofResult_payloadWithUserErrors_isRefusedWithTheMessages() {
        HasUserErrors payload = () -> List.of("Tag not found", "Ticket is archived");

        assertThat(resolver.ofResult(payload))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "Tag not found; Ticket is archived"));
    }

    @Test
    void ofResult_payloadWithoutUserErrors_isSuccess() {
        HasUserErrors payload = List::of;

        assertThat(resolver.ofResult(payload).outcome()).isEqualTo(AuditOutcome.SUCCESS);
    }

    @Test
    void ofResult_payloadReportingAPlatformFailure_isFailure() {
        HasUserErrors payload = new HasUserErrors() {
            @Override
            public List<String> userErrorMessages() {
                return List.of("Device unreachable");
            }

            @Override
            public boolean isPlatformFailure() {
                return true;
            }
        };

        assertThat(resolver.ofResult(payload))
                .isEqualTo(new ActionOutcome(AuditOutcome.FAILURE, "Device unreachable"));
    }

    @Test
    void ofResult_payloadAnsweringNoUserErrorList_isSuccess() {
        HasUserErrors payload = () -> null;

        assertThat(resolver.ofResult(payload)).isEqualTo(new ActionOutcome(AuditOutcome.SUCCESS, null));
    }

    @Test
    void ofResult_payloadReportingAPlatformFailureWithoutMessages_isFailureWithoutAReason() {
        HasUserErrors payload = new HasUserErrors() {
            @Override
            public List<String> userErrorMessages() {
                return List.of();
            }

            @Override
            public boolean isPlatformFailure() {
                return true;
            }
        };

        assertThat(resolver.ofResult(payload)).isEqualTo(new ActionOutcome(AuditOutcome.FAILURE, null));
    }

    @Test
    void ofResult_responseWithErrorStatus_takesTheOutcomeOfThatStatus() {
        assertThat(resolver.ofResult(ResponseEntity.notFound().build()))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, null));
    }

    @Test
    void ofFailure_springStatusExceptionWithoutAReason_isRefusedNamedByItsType() {
        ResponseStatusException failure = new ResponseStatusException(HttpStatus.CONFLICT);
        noHandlerAnswers(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "ResponseStatusException"));
    }

    @Test
    void ofFailure_handlerAnswersAServerErrorForAnExceptionWithItsOwnStatus_isFailureWithTheFixedReason() {
        ResponseStatusException failure = new ResponseStatusException(HttpStatus.CONFLICT, REFUSAL);
        handledAsThrown(failure);
        when(exceptionHandlerStatuses.statusOf(failure)).thenReturn(Optional.of(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.FAILURE, UNEXPECTED_FAILURE_REASON));
    }

    @ParameterizedTest
    @MethodSource("exceptionsOfTheSecurityLayer")
    void ofFailure_securityException_isJudgedByItsTypeWithoutAskingTheHandlers(RuntimeException failure) {
        handledAsThrown(failure);

        assertThat(resolver.ofFailure(failure)).isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, REFUSAL));
        verify(exceptionHandlerStatuses, never()).statusOf(any());
    }

    @Test
    void ofFailure_serviceFailureStatusAnswersForASecurityException_winsOverItsType() {
        AccessDeniedException denied = new AccessDeniedException(REFUSAL);
        handledAsThrown(denied);
        when(failureStatus.statusOf(denied)).thenReturn(Optional.of(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(new AuditOutcomeResolver(List.of(failureStatus), exceptionHandlerStatuses, new ObjectMapper()).ofFailure(denied))
                .isEqualTo(new ActionOutcome(AuditOutcome.FAILURE, UNEXPECTED_FAILURE_REASON));
    }

    @Test
    void ofFailure_springStatusExceptionWithAReason_isRefusedWithThatReasonAlone() {
        ResponseStatusException failure =
                new ResponseStatusException(HttpStatus.CONFLICT, "Ticket is already closed");
        noHandlerAnswers(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "Ticket is already closed"));
    }

    @Test
    void ofFailure_invalidRelayId_isRefusedWithItsMessage() {
        InvalidRelayIdException failure = new InvalidRelayIdException("Not a ticket id: abc");
        noHandlerAnswers(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "Not a ticket id: abc"));
    }

    @Test
    void ofFailure_oauthErrorWithoutADescription_isRefusedWithItsErrorCode() {
        OAuth2AuthenticationException failure = new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT);
        handledAsThrown(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "invalid_grant"));
    }

    @Test
    void ofFailure_dataStoreExceptionAnsweredWithAClientError_isRefusedNamedByItsType() {
        OptimisticLockingFailureException failure =
                new OptimisticLockingFailureException("Cannot save entity 665f with version 3 to collection tickets");
        handledAsThrown(failure);
        when(exceptionHandlerStatuses.statusOf(failure)).thenReturn(Optional.of(HttpStatus.CONFLICT));

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "OptimisticLockingFailureException"));
    }

    @Test
    void ofFailure_tokenGrantRefusedForItsRequest_isRefusedWithTheErrorDescription() {
        OAuth2AuthenticationException failure = new OAuth2AuthenticationException(
                new OAuth2Error(OAuth2ErrorCodes.INVALID_GRANT, "Unknown or expired signup ticket.", null));
        handledAsThrown(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "Unknown or expired signup ticket."));
    }

    @Test
    void ofFailure_authFlowRefusalWhoseMessageNamesTheUser_isRefusedWithItsErrorCode() {
        AuthFlowException failure = AuthFlowException.withDetail(AuthErrorCode.ACCOUNT_NOT_FOUND,
                "No account found for jane@acme.com. Please sign up first.");
        refusedByTheHandler(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "ACCOUNT_NOT_FOUND"));
    }

    @Test
    void ofFailure_refusalNamingItsAuditReason_isRefusedWithThatReasonNotItsMessage() {
        AuditReasonException failure = new AuditReasonException("User is active in another tenant: jane@acme.com");
        noHandlerAnswers(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "CANNOT_JOIN"));
    }

    @ParameterizedTest
    @ValueSource(strings = {OAuth2ErrorCodes.SERVER_ERROR, OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE,
            "invalid_token_response", "invalid_user_info_response"})
    void ofFailure_oauthErrorOfAServerThatDidNotAnswer_isFailureWithTheFixedReason(String errorCode) {
        OAuth2AuthenticationException failure = new OAuth2AuthenticationException(
                new OAuth2Error(errorCode, "Failed to generate access token.", null));
        handledAsThrown(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.FAILURE, UNEXPECTED_FAILURE_REASON));
    }

    @ParameterizedTest
    @MethodSource("exceptionsWithAClientErrorStatusOfTheirOwn")
    void ofFailure_noHandlerAnswersAnExceptionWithAClientErrorStatusOfItsOwn_isRefusedWithItsMessage(
            RuntimeException failure) {
        noHandlerAnswers(failure);

        assertThat(resolver.ofFailure(failure)).isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, REFUSAL));
    }

    @Test
    void ofFailure_errorHandlerTakesACauseOfTheFailure_isJudgedByThatCause() {
        AccessDeniedException denied = new AccessDeniedException(REFUSAL);
        CompletionException failure = new CompletionException(denied);
        when(exceptionHandlerStatuses.handledExceptionOf(failure)).thenReturn(denied);

        assertThat(resolver.ofFailure(failure)).isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, REFUSAL));
    }

    @Test
    void ofFailure_signInThatCouldNotBeChecked_isFailureWithTheFixedReason() {
        InternalAuthenticationServiceException failure = new InternalAuthenticationServiceException("Mongo timed out");
        handledAsThrown(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.FAILURE, UNEXPECTED_FAILURE_REASON));
    }

    @Test
    void ofFailure_refusalWithoutMessage_isNamedByItsType() {
        ForbiddenException failure = new ForbiddenException(null);
        noHandlerAnswers(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "ForbiddenException"));
    }

    @Test
    void ofFailure_exceptionCarryingAServerErrorStatus_isFailureWithTheFixedReason() {
        InternalException failure = new InternalException("Mongo timed out");
        noHandlerAnswers(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.FAILURE, UNEXPECTED_FAILURE_REASON));
    }

    @Test
    void ofFailure_handlerAnswers429_isFailureWithTheTooManyRequestsReason() {
        // setup
        RuntimeException failure = new RuntimeException("Rate limit of 10 per minute reached for 203.0.113.1");
        handledAsThrown(failure);
        when(exceptionHandlerStatuses.statusOf(failure)).thenReturn(Optional.of(HttpStatus.TOO_MANY_REQUESTS));

        // execution
        ActionOutcome outcome = resolver.ofFailure(failure);

        // verifications
        assertThat(outcome).isEqualTo(new ActionOutcome(AuditOutcome.FAILURE, "Too many requests"));
    }

    @Test
    void isThrottled_handlerAnswers429_isTrue() {
        // setup
        RuntimeException failure = new RuntimeException("Too many requests");
        handledAsThrown(failure);
        when(exceptionHandlerStatuses.statusOf(failure)).thenReturn(Optional.of(HttpStatus.TOO_MANY_REQUESTS));

        // execution
        boolean throttled = resolver.isThrottled(failure);

        // verifications
        assertThat(throttled).isTrue();
    }

    @Test
    void isThrottled_handlerAnswersAnotherClientError_isFalse() {
        // setup
        RuntimeException failure = new RuntimeException("This domain is already in use");
        handledAsThrown(failure);
        when(exceptionHandlerStatuses.statusOf(failure)).thenReturn(Optional.of(HttpStatus.CONFLICT));

        // execution
        boolean throttled = resolver.isThrottled(failure);

        // verifications
        assertThat(throttled).isFalse();
    }

    @Test
    void isThrottled_statusUnknown_isFalse() {
        // setup
        RuntimeException failure = new RuntimeException("Mongo timed out");
        noHandlerAnswers(failure);

        // execution
        boolean throttled = resolver.isThrottled(failure);

        // verifications
        assertThat(throttled).isFalse();
    }

    @ParameterizedTest
    @MethodSource("exceptionsWithoutAStatus")
    void ofFailure_statusUnknown_isFailureWithTheFixedReason(RuntimeException failure) {
        noHandlerAnswers(failure);

        assertThat(resolver.ofFailure(failure)).isEqualTo(new ActionOutcome(AuditOutcome.FAILURE, UNEXPECTED_FAILURE_REASON));
    }

    @Test
    void ofFailure_exceptionHandlerAnswersAClientError_isRefusedWithItsMessage() {
        RuntimeException failure = new RuntimeException("This domain is already in use");
        handledAsThrown(failure);
        when(exceptionHandlerStatuses.statusOf(failure)).thenReturn(Optional.of(HttpStatus.CONFLICT));

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "This domain is already in use"));
    }

    @Test
    void ofFailure_serviceFailureStatusAnswers_winsOverTheExceptionHandler() {
        RuntimeException failure = new RuntimeException("Directory sync pending");
        handledAsThrown(failure);
        when(failureStatus.statusOf(failure)).thenReturn(Optional.of(HttpStatus.ACCEPTED));

        assertThat(new AuditOutcomeResolver(List.of(failureStatus), exceptionHandlerStatuses, new ObjectMapper()).ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.SUCCESS, "Directory sync pending"));
        verify(exceptionHandlerStatuses, never()).statusOf(any());
    }

    @Test
    void ofFailure_serviceFailureStatusDoesNotKnowTheFailure_asksTheExceptionHandler() {
        RuntimeException failure = new RuntimeException("This domain is already in use");
        handledAsThrown(failure);
        when(failureStatus.statusOf(failure)).thenReturn(Optional.empty());
        when(exceptionHandlerStatuses.statusOf(failure)).thenReturn(Optional.of(HttpStatus.CONFLICT));

        assertThat(new AuditOutcomeResolver(List.of(failureStatus), exceptionHandlerStatuses, new ObjectMapper()).ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "This domain is already in use"));
    }

    @Test
    void ofFailure_refusedCallWithAMessageInItsBody_isRefusedWithThatMessage() {
        HttpClientErrorException failure = badRequest(
                "{\"code\":\"TOKEN_SALE_REFUSED\",\"message\":\"Tokens are sold with a subscription\"}");
        refusedByTheHandler(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "Tokens are sold with a subscription"));
    }

    @Test
    void ofFailure_refusedCallAnsweringAProblemDetail_isRefusedWithItsDetail() {
        HttpClientErrorException failure = badRequest(
                "{\"title\":\"Bad Request\",\"status\":400,\"detail\":\"Invalid request content.\"}");
        refusedByTheHandler(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, "Invalid request content."));
    }

    @Test
    void ofFailure_refusedCallWithAJsonBodyWithoutAMessage_isRefusedWithTheWholeError() {
        HttpClientErrorException failure = badRequest("{\"code\":\"PLAN_LOCKED\"}");
        refusedByTheHandler(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, failure.getMessage()));
    }

    @Test
    void ofFailure_refusedCallWithABodyThatIsNotJson_isRefusedWithTheWholeError() {
        HttpClientErrorException failure = badRequest("upstream refused the call");
        refusedByTheHandler(failure);

        assertThat(resolver.ofFailure(failure))
                .isEqualTo(new ActionOutcome(AuditOutcome.REFUSED, failure.getMessage()));
    }

    private static Stream<RuntimeException> exceptionsOfTheSecurityLayer() {
        return Stream.of(new AccessDeniedException(REFUSAL), new BadCredentialsException(REFUSAL));
    }

    private static Stream<RuntimeException> exceptionsWithoutAStatus() {
        return Stream.of(new RuntimeException("Stripe is down"), new IllegalStateException("Fleet MDM tool not configured"),
                new IllegalArgumentException("Delivery payload body is not serializable"));
    }

    private static Stream<RuntimeException> exceptionsWithAClientErrorStatusOfTheirOwn() {
        return Stream.of(new ForbiddenException(REFUSAL), new InvalidRelayIdException(REFUSAL));
    }

    private static HttpClientErrorException badRequest(String body) {
        return HttpClientErrorException.create(HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY,
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    private void refusedByTheHandler(RuntimeException failure) {
        handledAsThrown(failure);
        when(exceptionHandlerStatuses.statusOf(failure)).thenReturn(Optional.of(HttpStatus.BAD_REQUEST));
    }

    private void handledAsThrown(RuntimeException failure) {
        when(exceptionHandlerStatuses.handledExceptionOf(failure)).thenReturn(failure);
    }

    private void noHandlerAnswers(RuntimeException failure) {
        handledAsThrown(failure);
        when(exceptionHandlerStatuses.statusOf(failure)).thenReturn(Optional.empty());
    }
}
