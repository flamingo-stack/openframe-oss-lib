package com.openframe.api.exception;

import com.openframe.api.dto.device.DeviceLogFilterInput;
import com.openframe.graphql.relay.InvalidRelayIdException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.InvalidCursorException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.loki.client.LokiQueryException;
import com.openframe.data.loki.client.LokiQueryRejectedException;
import com.openframe.data.pinot.repository.exception.PinotQueryException;
import graphql.GraphQLError;
import graphql.Scalars;
import graphql.execution.DataFetcherExceptionHandlerParameters;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.schema.DataFetchingEnvironment;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Isolated("captures process-wide console output")
@ExtendWith(OutputCaptureExtension.class)
class GraphQLExceptionHandlerTest {

    private static final String UNEXPECTED = "An unexpected error occurred. Please try again later.";
    private static final String WRONG_TYPE_ID = "Expected a Ticket id, got Tag";

    private final GraphQLExceptionHandler handler = new GraphQLExceptionHandler();

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void handleException_signedInCallerRefused_reportsForbiddenWithAFixedMessage() {
        signIn();

        List<GraphQLError> errors = handle(refused());

        assertThat(errors)
                .singleElement()
                .returns("Access denied", GraphQLError::getMessage)
                .extracting(GraphQLError::getExtensions, as(MAP))
                .containsOnlyKeys("code", "httpStatus", "timestamp")
                .containsEntry("code", "FORBIDDEN")
                .containsEntry("httpStatus", 403);
    }

    @Test
    void handleException_anonymousCallerRefused_reportsUnauthorizedWithAFixedMessage() {
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken("key", "anonymousUser",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

        List<GraphQLError> errors = handle(refused());

        assertThat(errors)
                .singleElement()
                .returns("Access denied", GraphQLError::getMessage)
                .extracting(GraphQLError::getExtensions, as(MAP))
                .containsEntry("code", "UNAUTHORIZED")
                .containsEntry("httpStatus", 401);
    }

    @Test
    void handleException_signedInCallerRefused_logsTheReasonAsAWarningOnly(CapturedOutput output) {
        signIn();

        handle(refused());

        assertThat(output.getOut())
                .containsPattern("WARN .*GraphQL access denied \\(FORBIDDEN\\): Denied by hasAuthority\\('ADMIN'\\)")
                .doesNotContain("GraphQL error occurred")
                .doesNotContain("AuthorizationDeniedException");
    }

    @Test
    void handleException_internalFailure_logsItAsAnErrorWithItsStackTrace(CapturedOutput output) {
        handle(new RuntimeException("boom"));

        assertThat(output.getOut())
                .containsPattern("ERROR .*GraphQL error occurred")
                .contains("java.lang.RuntimeException: boom");
    }

    @Test
    void handleException_lokiFailureWithACause_logsItAsAnErrorWithTheCause(CapturedOutput output) {
        handle(new LokiQueryException("line not readable", new IllegalStateException("unexpected end of input")));

        assertThat(output.getOut())
                .containsPattern("ERROR .*GraphQL error occurred")
                .contains("line not readable", "unexpected end of input");
    }

    @Test
    void handleException_invalidRelayId_logsTheReasonAsAWarningOnly(CapturedOutput output) {
        // setup
        InvalidRelayIdException exception = new InvalidRelayIdException(WRONG_TYPE_ID);

        // execution
        handle(exception);

        // verifications
        assertThat(output.getOut())
                .containsPattern("WARN .*GraphQL invalid id: " + WRONG_TYPE_ID)
                .doesNotContain("GraphQL error occurred")
                .doesNotContain("InvalidRelayIdException");
    }

    @Test
    void handleException_constraintViolation_reportsValidationErrorWithTheViolationMessage() {
        DeviceLogFilterInput tooManyTerms = DeviceLogFilterInput.builder()
                .contains(List.of("a", "b", "c", "d", "e", "f"))
                .build();

        List<GraphQLError> errors = handle(violationsOf(tooManyTerms));

        assertThat(errors)
                .singleElement()
                .returns("contains: cannot hold more than 5 terms", GraphQLError::getMessage)
                .extracting(GraphQLError::getExtensions, as(MAP))
                .containsEntry("code", "VALIDATION_ERROR")
                .containsEntry("httpStatus", 400);
    }

    @Test
    void handleException_severalConstraintViolations_joinsThemSortedByField() {
        DeviceLogFilterInput tooManyTerms = DeviceLogFilterInput.builder()
                .excludes(List.of("a", "b", "c", "d", "e", "f"))
                .contains(List.of("a", "b", "c", "d", "e", "f"))
                .build();

        List<GraphQLError> errors = handle(violationsOf(tooManyTerms));

        assertThat(errors)
                .extracting(GraphQLError::getMessage)
                .containsExactly("contains: cannot hold more than 5 terms; excludes: cannot hold more than 5 terms");
    }

    @ParameterizedTest
    @MethodSource("failuresReportedWithTheirOwnMessage")
    void handleException_expectedFailure_reportsItsMessageAndCode(Throwable exception, String code, int httpStatus) {
        List<GraphQLError> errors = handle(exception);

        assertThat(errors)
                .singleElement()
                .returns(exception.getMessage(), GraphQLError::getMessage)
                .extracting(GraphQLError::getExtensions, as(MAP))
                .containsEntry("code", code)
                .containsEntry("httpStatus", httpStatus);
    }

    @ParameterizedTest
    @MethodSource("failuresReportedWithAGenericMessage")
    void handleException_internalFailure_hidesItsMessage(Throwable exception, String message, String code,
                                                          int httpStatus) {
        List<GraphQLError> errors = handle(exception);

        assertThat(errors)
                .singleElement()
                .returns(message, GraphQLError::getMessage)
                .extracting(GraphQLError::getExtensions, as(MAP))
                .containsEntry("code", code)
                .containsEntry("httpStatus", httpStatus);
    }

    @Test
    void handleException_invalidCursor_reportsTheInvalidCursorCodeWithAFixedMessageAndNoOtherError() {
        // setup
        InvalidCursorException exception = new InvalidCursorException();

        // execution
        List<GraphQLError> errors = handle(exception);

        // verifications
        assertThat(errors)
                .singleElement()
                .returns("Invalid cursor", GraphQLError::getMessage)
                .extracting(GraphQLError::getExtensions, as(MAP))
                .containsOnlyKeys("code", "httpStatus", "timestamp")
                .containsEntry("code", "INVALID_CURSOR")
                .containsEntry("httpStatus", 400);
    }

    @ParameterizedTest
    @MethodSource("fleetFailures")
    void handleException_fleetFailure_reportsAnOpenFrameError(Throwable exception, String message, String code,
                                                              int httpStatus) {
        List<GraphQLError> errors = handle(exception);

        assertThat(errors)
                .singleElement()
                .returns(message, GraphQLError::getMessage)
                .extracting(GraphQLError::getExtensions, as(MAP))
                .containsEntry("code", code)
                .containsEntry("httpStatus", httpStatus);
    }

    @Test
    void handleException_fleetRefusal_logsItAsAWarningOnly(CapturedOutput output) {
        handle(fleetRefusal(422, "Host has pending lock request."));

        assertThat(output.getOut())
                .containsPattern("WARN .*GraphQL Fleet refusal")
                .doesNotContain("GraphQL error occurred");
    }

    private static Stream<Arguments> fleetFailures() {
        String unavailable = "Device management is temporarily unavailable. Please try again later.";
        return Stream.of(
                arguments(fleetRefusal(422, "Can't wipe the host because it doesn't have MDM turned on."),
                        "Can't wipe the host because it doesn't have MDM turned on.", "BAD_REQUEST", 400),
                arguments(fleetRefusal(400, null), "Device management refused the request.", "BAD_REQUEST", 400),
                arguments(fleetRefusal(409, "Host is already wiped."), "Host is already wiped.", "CONFLICT", 409),
                arguments(fleetRefusal(402, "Requires Fleet Premium license"),
                        "This action is not available yet.", "BAD_REQUEST", 400),
                arguments(fleetRefusal(404, "Resource Not Found"), "Not found in device management.", "NOT_FOUND", 404),
                arguments(fleetRefusal(401, "Authentication required"), unavailable, "FLEET_ERROR", 503),
                arguments(fleetRefusal(500, "boom"), unavailable, "FLEET_ERROR", 503),
                arguments(new FleetMdmException("Failed to wipe Fleet host 42", new IOException("connection reset")),
                        unavailable, "FLEET_ERROR", 503));
    }

    private static FleetMdmApiException fleetRefusal(int status, String reason) {
        return new FleetMdmApiException("wipe Fleet host 42 failed with HTTP " + status, status, "{}", reason);
    }

    private static Stream<Arguments> failuresReportedWithTheirOwnMessage() {
        return Stream.of(
                arguments(new NotFoundException(ErrorCode.DEVICE_NOT_FOUND, "Device not found: d-1"),
                        "DEVICE_NOT_FOUND", 404),
                arguments(new ConflictException(ErrorCode.TAG_ALREADY_EXISTS, "Tag already exists: prod"),
                        "TAG_ALREADY_EXISTS", 409),
                arguments(new BadRequestException("Unsupported image type"), "BAD_REQUEST", 400),
                arguments(new InvalidCursorException(), "INVALID_CURSOR", 400),
                arguments(new ValidationException("before is required with last on this list"),
                        "VALIDATION_ERROR", 400),
                arguments(new InvalidRelayIdException(WRONG_TYPE_ID), "INVALID_ID", 400));
    }

    private static Stream<Arguments> failuresReportedWithAGenericMessage() {
        return Stream.of(
                arguments(new PinotQueryException("broker down"),
                        "Query failed. Please try again later.", "PINOT_QUERY_ERROR", 503),
                arguments(new LokiQueryRejectedException("max bytes exceeded", new IllegalStateException("400")),
                        "This log search covers too much data. Narrow the time range, or filter by device or level.",
                        "LOKI_QUERY_REJECTED", 400),
                arguments(new LokiQueryException("loki down"),
                        "Logs are temporarily unavailable. Please try again later.", "LOKI_QUERY_ERROR", 503),
                arguments(new OptimisticLockingFailureException("stale version"),
                        "This item was changed by someone else. Reload it and try again.", "CONFLICT", 409),
                arguments(new DataAccessResourceFailureException("mongo down"),
                        "Database operation failed. Please try again later.", "DATABASE_ERROR", 503),
                arguments(new RuntimeException("boom"), UNEXPECTED, "INTERNAL_ERROR", 500),
                arguments(new IllegalArgumentException("page size too large"), UNEXPECTED, "INTERNAL_ERROR", 500),
                arguments(new IllegalStateException("range too wide"), UNEXPECTED, "INTERNAL_ERROR", 500),
                arguments(new IOException("disk full"), UNEXPECTED, "INTERNAL_ERROR", 500));
    }

    private static AuthorizationDeniedException refused() {
        return new AuthorizationDeniedException("Denied by hasAuthority('ADMIN')", new AuthorizationDecision(false));
    }

    private static void signIn() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .claim("sub", "user-1")
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("AGENT")));
    }

    private List<GraphQLError> handle(Throwable exception) {
        DataFetchingEnvironment environment = mock(DataFetchingEnvironment.class);
        when(environment.getExecutionStepInfo()).thenReturn(ExecutionStepInfo.newExecutionStepInfo()
                .type(Scalars.GraphQLString)
                .path(ResultPath.rootPath())
                .build());
        DataFetcherExceptionHandlerParameters parameters = DataFetcherExceptionHandlerParameters
                .newExceptionParameters()
                .dataFetchingEnvironment(environment)
                .exception(exception)
                .build();
        return handler.handleException(parameters).join().getErrors();
    }

    private static ConstraintViolationException violationsOf(DeviceLogFilterInput input) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            return new ConstraintViolationException(validator.validate(input));
        }
    }
}
