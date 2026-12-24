package com.openframe.api.service.ticket;

import com.openframe.api.logs.CapturedLogs;
import com.openframe.api.service.ticket.spi.SignInRequirement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SignInMarkTest {

    private static final String CUSTOMER = "org-1";

    @Mock private ObjectProvider<SignInRequirement> signInRequirementProvider;
    @Mock private SignInRequirement signInRequirement;

    @InjectMocks private SignInMark signInMark;

    private final CapturedLogs logs = CapturedLogs.of(SignInMark.class);

    @AfterEach
    void tearDown() {
        logs.close();
    }

    @ParameterizedTest(name = "required={0}")
    @ValueSource(booleans = {true, false})
    void isDueAt_customerWithARule_asTheRuleSays(boolean isRequired) {
        // setup
        when(signInRequirementProvider.getIfAvailable()).thenReturn(signInRequirement);
        when(signInRequirement.isRequiredAt(CUSTOMER)).thenReturn(isRequired);

        // execution
        boolean isDue = signInMark.isDueAt(CUSTOMER);

        // verifications
        assertThat(isDue).isEqualTo(isRequired);
        assertThat(logs.aboveDebug()).isEmpty();
    }

    @Test
    void isDueAt_deviceWithoutACustomer_ruleAskedWithoutACustomer() {
        // setup
        when(signInRequirementProvider.getIfAvailable()).thenReturn(signInRequirement);
        when(signInRequirement.isRequiredAt(null)).thenReturn(true);

        // execution
        boolean isDue = signInMark.isDueAt(null);

        // verifications
        assertThat(isDue).isTrue();
    }

    @Test
    void isDueAt_serviceWithoutSignIn_notDueAndNothingLogged() {
        // setup
        when(signInRequirementProvider.getIfAvailable()).thenReturn(null);

        // execution
        boolean isDue = signInMark.isDueAt(CUSTOMER);

        // verifications
        assertThat(isDue).isFalse();
        assertThat(logs.aboveDebug()).isEmpty();
    }

    @Test
    void isDueAt_ruleReadFails_notDueAndOneErrorWithTheCustomerAndTheCause() {
        // setup
        when(signInRequirementProvider.getIfAvailable()).thenReturn(signInRequirement);
        when(signInRequirement.isRequiredAt(CUSTOMER)).thenThrow(new IllegalStateException("mongo is away"));

        // execution
        boolean isDue = signInMark.isDueAt(CUSTOMER);

        // verifications
        assertThat(isDue).isFalse();
        assertThat(logs.errors()).singleElement().asString().contains(CUSTOMER, "mongo is away");
    }
}
