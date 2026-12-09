package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.rmm.model.OsUpdateInstallMessage;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.DeliverySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import static java.lang.String.format;

// One command per device and request, with every update the device has to install by it.
@Component
@ConditionalOnProperty("spring.cloud.stream.enabled")
public class OsUpdateInstallDeliverySpec implements DeliverySpec<OsUpdateInstallDeliverySeed, OsUpdateInstallMessage> {

    private static final String SUBJECT_TEMPLATE = "machine.%s.os-update-install";

    @Override
    public DeliveryType getType() {
        return DeliveryType.OS_UPDATE_INSTALL;
    }

    @Override
    public Class<OsUpdateInstallMessage> getPayloadClass() {
        return OsUpdateInstallMessage.class;
    }

    @Override
    public DeliveryRequest<OsUpdateInstallMessage> request(OsUpdateInstallDeliverySeed seed) {
        OsUpdateInstallMessage message = OsUpdateInstallMessage.builder()
                .requestId(seed.getRequestId())
                .identifiers(seed.getIdentifiers())
                .restartDeadlineSeconds(seed.getRestartDeadlineSeconds())
                .restartCountdownSeconds(seed.getRestartCountdownSeconds())
                .startBefore(seed.getStartBefore())
                .issuedAt(seed.getIssuedAt())
                .build();
        return DeliveryRequest.<OsUpdateInstallMessage>builder()
                .type(DeliveryType.OS_UPDATE_INSTALL)
                .targetId(seed.getTargetId())
                .machineId(seed.getMachineId())
                .payload(message)
                .build();
    }

    @Override
    public String subject(String machineId) {
        return format(SUBJECT_TEMPLATE, machineId);
    }
}
