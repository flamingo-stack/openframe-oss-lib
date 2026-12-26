package com.openframe.delivery.track;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.PolicyOverride;
import com.openframe.delivery.config.DeliveryTestPolicies;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.delivery.spec.DeliverySpec;
import com.openframe.delivery.spec.DeliverySpecRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static com.openframe.delivery.config.DeliveryTestPolicies.RESULT_TIMEOUT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryResultTimeoutTest {

    private static final long SPEC_RESULT_TIMEOUT = 1800L;
    private static final long CONFIGURED_RESULT_TIMEOUT = 900L;

    @Mock private DeliverySpecRegistry deliverySpecRegistry;
    @Mock private DeliverySpec<DeliverySeed, DeliveryPayload> deliverySpec;

    private DeliveryProperties properties;
    private DeliveryResultTimeout deliveryResultTimeout;

    @BeforeEach
    void setUp() {
        properties = DeliveryTestPolicies.properties();
        deliveryResultTimeout = new DeliveryResultTimeout(properties, deliverySpecRegistry);
    }

    @Test
    void secondsOf_timeoutSetForTheTypeInConfig_configWinsOverTheSpec() {
        // setup
        configure(CONFIGURED_RESULT_TIMEOUT);

        // execution
        long seconds = deliveryResultTimeout.secondsOf(DeliveryType.TOOL_INSTALLATION);

        // verifications
        assertThat(seconds).isEqualTo(CONFIGURED_RESULT_TIMEOUT);
        verifyNoInteractions(deliverySpecRegistry);
    }

    @Test
    void secondsOf_typeConfiguredWithoutATimeout_timeoutOfTheSpec() {
        // setup
        configure(null);
        specWithTimeout(SPEC_RESULT_TIMEOUT);

        // execution
        long seconds = deliveryResultTimeout.secondsOf(DeliveryType.TOOL_INSTALLATION);

        // verifications
        assertThat(seconds).isEqualTo(SPEC_RESULT_TIMEOUT);
    }

    @Test
    void secondsOf_specWithoutATimeout_defaultOfThePolicy() {
        // setup
        specWithTimeout(null);

        // execution
        long seconds = deliveryResultTimeout.secondsOf(DeliveryType.TOOL_INSTALLATION);

        // verifications
        assertThat(seconds).isEqualTo(RESULT_TIMEOUT);
    }

    private void configure(Long resultTimeoutSeconds) {
        PolicyOverride configured = new PolicyOverride();
        configured.setResultTimeoutSeconds(resultTimeoutSeconds);
        properties.getTypes().put(DeliveryType.TOOL_INSTALLATION, configured);
    }

    private void specWithTimeout(Long resultTimeoutSeconds) {
        doReturn(Optional.of(deliverySpec)).when(deliverySpecRegistry).find(DeliveryType.TOOL_INSTALLATION);
        when(deliverySpec.getResultTimeoutSeconds()).thenReturn(resultTimeoutSeconds);
    }
}
