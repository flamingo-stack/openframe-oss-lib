package com.openframe.data.pinot.config;

import com.openframe.data.pinot.repository.PinotClientAuditEventRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Import;

/** Gives an audit reader access to Pinot's broker without a controller connection. */
@ConditionalOnProperty(name = {"pinot.broker.url", "pinot.tables.audit-events.name"})
@Import({PinotBrokerConfiguration.class, PinotClientAuditEventRepository.class})
public class PinotAuditReaderConfiguration {
}
