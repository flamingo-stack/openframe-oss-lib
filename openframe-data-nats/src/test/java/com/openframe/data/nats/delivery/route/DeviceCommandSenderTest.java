package com.openframe.data.nats.delivery.route;

import com.openframe.data.document.clientconfiguration.OpenFrameClientConfiguration;
import com.openframe.data.nats.delivery.ClientUninstallDeliverySeed;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceCommandSenderTest {

    private static final String MACHINE_ID = "mach-42";
    private static final OpenFrameClientConfiguration CONFIGURATION = new OpenFrameClientConfiguration();

    @Mock private DeliveryRouter deliveryRouter;
    @Mock private NatsAudit natsAudit;
    @InjectMocks private DeviceCommandSender sender;

    @Test
    void updateClient_routeCarriesIt_sentWithoutARefusal() {
        ClientUninstallDeliverySeed seed = new ClientUninstallDeliverySeed(MACHINE_ID);
        runTheWork();
        when(deliveryRouter.dispatch(seed)).thenReturn(true);

        boolean sent = sender.updateClient(MACHINE_ID, CONFIGURATION, () -> seed);

        assertThat(sent).isTrue();
    }

    @Test
    void updateClient_noRouteReachesTheMachine_recordsThatItsAgentCannotReceiveIt() {
        ClientUninstallDeliverySeed seed = new ClientUninstallDeliverySeed(MACHINE_ID);
        runTheWork();
        when(deliveryRouter.dispatch(seed)).thenReturn(false);

        boolean sent = sender.updateClient(MACHINE_ID, CONFIGURATION, () -> seed);

        assertThat(sent).isFalse();
    }

    private void runTheWork() {
        when(natsAudit.updateClient(eq(MACHINE_ID), eq(CONFIGURATION), any()))
                .thenAnswer(call -> call.<BooleanSupplier>getArgument(2).getAsBoolean());
    }
}
