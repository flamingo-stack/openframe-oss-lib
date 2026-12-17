package com.openframe.data.service;

import com.openframe.data.document.audit.AuditEvent;

public interface AuditEventProducer {

    boolean send(AuditEvent event);
}
