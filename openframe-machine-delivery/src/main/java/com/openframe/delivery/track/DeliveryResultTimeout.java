package com.openframe.delivery.track;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.PolicyOverride;
import com.openframe.delivery.spec.DeliverySpec;
import com.openframe.delivery.spec.DeliverySpecRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DeliveryResultTimeout {

    private final DeliveryProperties properties;
    private final DeliverySpecRegistry deliverySpecRegistry;

    public long secondsOf(DeliveryType type) {
        PolicyOverride configured = properties.getTypes().get(type);
        if (configured != null && configured.getResultTimeoutSeconds() != null) {
            return configured.getResultTimeoutSeconds();
        }
        return deliverySpecRegistry.find(type)
                .map(DeliverySpec::getResultTimeoutSeconds)
                .orElseGet(() -> properties.resolve(type).getResultTimeoutSeconds());
    }
}
