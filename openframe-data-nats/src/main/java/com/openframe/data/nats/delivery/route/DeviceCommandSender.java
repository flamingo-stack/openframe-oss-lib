package com.openframe.data.nats.delivery.route;

import com.openframe.data.document.clientconfiguration.ClientFeatureFlag;
import com.openframe.data.document.clientconfiguration.OpenFrameClientConfiguration;
import com.openframe.data.document.toolagent.IntegratedToolAgent;
import com.openframe.delivery.spec.DeliverySeed;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.function.Supplier;

@Component
@RequiredArgsConstructor
public class DeviceCommandSender {

    public static final String UNREACHABLE = "the device's agent cannot receive this command";

    private final DeliveryRouter deliveryRouter;
    private final NatsAudit natsAudit;

    public boolean installToolAgent(String machineId, IntegratedToolAgent toolAgent, boolean reinstall,
                                    Supplier<DeliverySeed> command) {
        return natsAudit.installToolAgent(machineId, toolAgent, reinstall, () -> dispatch(command));
    }

    public boolean updateToolAgent(String machineId, IntegratedToolAgent toolAgent, Supplier<DeliverySeed> command) {
        return natsAudit.updateToolAgent(machineId, toolAgent, () -> dispatch(command));
    }

    public boolean updateClient(String machineId, OpenFrameClientConfiguration configuration,
                                Supplier<DeliverySeed> command) {
        return natsAudit.updateClient(machineId, configuration, () -> dispatch(command));
    }

    public boolean setFeatureFlags(String machineId, Map<String, ClientFeatureFlag> flags,
                                   Supplier<DeliverySeed> command) {
        return natsAudit.setFeatureFlags(machineId, flags, () -> dispatch(command));
    }

    private boolean dispatch(Supplier<DeliverySeed> command) {
        return deliveryRouter.dispatch(command.get());
    }
}
