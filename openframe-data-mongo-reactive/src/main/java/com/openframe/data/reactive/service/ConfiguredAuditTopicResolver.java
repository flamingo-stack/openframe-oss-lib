package com.openframe.data.reactive.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.util.context.ContextView;

@Component
@RequiredArgsConstructor
public class ConfiguredAuditTopicResolver implements AuditTopicResolver {

    @Value("${openframe.audit.kafka.topic}")
    private final String topic;

    @Override
    public String topicOf(ContextView requestContext) {
        return topic;
    }
}
