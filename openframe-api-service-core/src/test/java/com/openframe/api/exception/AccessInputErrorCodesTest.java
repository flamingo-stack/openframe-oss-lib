package com.openframe.api.exception;

import com.openframe.api.dto.access.AreaLevelInput;
import com.openframe.api.service.access.CustomerScopeService;
import com.openframe.core.dto.ErrorResponse;
import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.BaseGlobalExceptionHandler;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.security.access.Area;
import com.openframe.security.access.Level;
import graphql.GraphQLError;
import graphql.Scalars;
import graphql.execution.DataFetcherExceptionHandlerParameters;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.schema.DataFetchingEnvironment;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A client's mistake in a role or a grant answers VALIDATION_ERROR on GraphQL and 400 over REST, never the
 * INTERNAL_ERROR an untyped exception gets since oss #3628: thrown by the real code, through the real handlers.
 */
class AccessInputErrorCodesTest {

    private final GraphQLExceptionHandler graphQl = new GraphQLExceptionHandler();
    private final BaseGlobalExceptionHandler rest = new BaseGlobalExceptionHandler();

    @Test
    void areaListedTwice_validationError() {
        assertValidationError(thrownBy(() -> AreaLevelInput.toLevels(List.of(
                new AreaLevelInput(Area.DEVICES, Level.VIEW), new AreaLevelInput(Area.DEVICES, Level.MANAGE)))));
    }

    @Test
    void levelWithoutAnArea_validationError() {
        assertValidationError(thrownBy(() -> AreaLevelInput.toLevels(List.of(new AreaLevelInput(null, Level.VIEW)))));
    }

    @Test
    void levelTheAreaDoesNotHave_validationError() {
        assertValidationError(thrownBy(() -> AreaLevelInput.toLevels(List.of(
                new AreaLevelInput(Area.UNATTENDED_ACCESS, Level.VIEW)))));
    }

    @Test
    void unknownCustomers_validationError() {
        OrganizationRepository organizations = mock(OrganizationRepository.class);
        when(organizations.findByOrganizationIdIn(any())).thenReturn(List.of());
        CustomerScopeService customers = new CustomerScopeService(organizations);

        assertValidationError(thrownBy(() -> customers.requireCustomers(Set.of("org-gone"))));
    }

    private void assertValidationError(BaseException thrown) {
        assertThat(codeOnGraphQl(thrown)).isEqualTo("VALIDATION_ERROR");
        ResponseEntity<ErrorResponse> response = rest.handleBaseException(thrown);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private static BaseException thrownBy(Runnable call) {
        return catchThrowableOfType(BaseException.class, call::run);
    }

    private Object codeOnGraphQl(Throwable exception) {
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
        List<GraphQLError> errors = graphQl.handleException(parameters).join().getErrors();
        assertThat(errors).hasSize(1);
        return errors.getFirst().getExtensions().get("code");
    }
}
