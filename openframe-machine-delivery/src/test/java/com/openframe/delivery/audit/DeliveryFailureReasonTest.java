package com.openframe.delivery.audit;

import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.track.DeliveryResultTimeout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryFailureReasonTest {

    @Mock private DeliveryResultTimeout deliveryResultTimeout;

    @InjectMocks private DeliveryFailureReason deliveryFailureReason;

    @Test
    void of_timeout_tellsHowLongThisTypeWaitedForTheAnswer() {
        // setup
        when(deliveryResultTimeout.secondsOf(DeliveryType.CLIENT_UNINSTALL)).thenReturn(600L);

        // execution
        String reason = deliveryFailureReason.of(DeliveryFailure.TIMEOUT, DeliveryType.CLIENT_UNINSTALL);

        // verifications
        assertThat(reason).isEqualTo("No answer in 10 minutes");
    }

    @ParameterizedTest
    @CsvSource({
            "EXHAUSTED, the device did not confirm that it received the command",
            "OFFLINE, the device did not come online in time",
            "ERROR, the command could not be sent to the device",
            "AGENT_ERROR, the device reported an error",
            ", the command was not sent to the device"
    })
    void of_everyOtherFailure_reasonOfItsKind(DeliveryFailure failure, String expectedReason) {
        // execution
        String reason = deliveryFailureReason.of(failure, DeliveryType.CLIENT_UNINSTALL);

        // verifications
        assertThat(reason).isEqualTo(expectedReason);
    }
}
