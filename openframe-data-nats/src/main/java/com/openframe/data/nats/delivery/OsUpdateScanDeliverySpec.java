package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.rmm.model.OsUpdateScanMessage;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.DeliverySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import static java.lang.String.format;

// Scan Now: the agent reads the OS updates of the device at once and sends its OS report; the report is the answer.
@Component
@ConditionalOnProperty("spring.cloud.stream.enabled")
public class OsUpdateScanDeliverySpec implements DeliverySpec<OsUpdateScanDeliverySeed, OsUpdateScanMessage> {

    private static final String SUBJECT_TEMPLATE = "machine.%s.os-update-scan";

    @Override
    public DeliveryType getType() {
        return DeliveryType.OS_UPDATE_SCAN;
    }

    @Override
    public Class<OsUpdateScanMessage> getPayloadClass() {
        return OsUpdateScanMessage.class;
    }

    @Override
    public DeliveryRequest<OsUpdateScanMessage> request(OsUpdateScanDeliverySeed seed) {
        OsUpdateScanMessage message = OsUpdateScanMessage.builder()
                .requestId(seed.getRequestId())
                .build();
        return DeliveryRequest.<OsUpdateScanMessage>builder()
                .type(DeliveryType.OS_UPDATE_SCAN)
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
