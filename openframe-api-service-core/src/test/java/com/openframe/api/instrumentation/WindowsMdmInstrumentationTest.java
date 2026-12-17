package com.openframe.api.instrumentation;

import com.openframe.featureflags.WindowsMdmProfilesFlag;
import graphql.execution.instrumentation.InstrumentationState;
import graphql.execution.instrumentation.parameters.InstrumentationFieldFetchParameters;
import graphql.schema.DataFetcher;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class WindowsMdmInstrumentationTest {

    @Test
    void anyField_withWindowsMdmOn_keepsItsOwnDataFetcher() {
        // setup
        MockEnvironment environment = new MockEnvironment()
                .withProperty(WindowsMdmProfilesFlag.PREFIX + "." + WindowsMdmProfilesFlag.KEY, "true");
        WindowsMdmProfilesFlag windowsMdm = new WindowsMdmProfilesFlag(environment);
        WindowsMdmInstrumentation instrumentation = new WindowsMdmInstrumentation(windowsMdm);
        DataFetcher<?> dataFetcher = mock(DataFetcher.class);
        InstrumentationFieldFetchParameters parameters = mock(InstrumentationFieldFetchParameters.class);
        InstrumentationState state = mock(InstrumentationState.class);

        // execution
        DataFetcher<?> instrumented = instrumentation.instrumentDataFetcher(dataFetcher, parameters, state);

        // verifications
        assertThat(instrumented).isSameAs(dataFetcher);
        verifyNoInteractions(parameters);
    }
}
