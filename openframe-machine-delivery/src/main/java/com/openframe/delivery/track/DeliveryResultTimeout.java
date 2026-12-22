package com.openframe.delivery.track;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.Policy;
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
        Long specTimeout = deliverySpecRegistry.find(type)
                .map(DeliverySpec::getResultTimeoutSeconds)
                .orElse(null);
        if (specTimeout != null) {
            return specTimeout;
        }
        Policy policy = properties.resolve(type);
        return policy.getResultTimeoutSeconds();
    }
}
