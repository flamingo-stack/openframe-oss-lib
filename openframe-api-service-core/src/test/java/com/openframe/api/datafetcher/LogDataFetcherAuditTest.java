package com.openframe.api.datafetcher;

import com.openframe.api.dto.audit.LogDetails;
import com.openframe.api.service.LogDetailsService;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.core.exception.NotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LogDataFetcherAuditTest {

    private static final Instant TIMESTAMP = Instant.parse("2026-10-01T10:00:00.123Z");

    @Mock private LogDetailsService logDetailsService;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @InjectMocks private LogDataFetcher logDataFetcher;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @Captor private ArgumentCaptor<AuditedWork<LogDetails, RuntimeException>> workCaptor;

    @Test
    void logDetails_eventGone_refusesTheAuditedWorkAsNotFound() {
        when(logDetailsService.findLogDetails("2026-10-01", "FLEET", "LOGIN", TIMESTAMP, "evt-1"))
                .thenReturn(Optional.empty());

        logDataFetcher.logDetails("2026-10-01", "FLEET", "LOGIN", TIMESTAMP, "evt-1");

        verify(auditedMethodRunner).run(any(AuditCall.class), workCaptor.capture());
        assertThatThrownBy(workCaptor.getValue()::run)
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Log not found for toolEventId: evt-1, ingestDay: 2026-10-01, toolType: FLEET, "
                        + "eventType: LOGIN, timestamp: 2026-10-01T10:00:00.123Z");
    }

    @Test
    void logDetails_eventFound_filesTheViewUnderItsCustomerAndDevice() {
        LogDetails found = LogDetails.builder().organizationId("org-1").deviceId("device-7").build();

        logDataFetcher.logDetails("2026-10-01", "FLEET", "LOGIN", TIMESTAMP, "evt-1");

        AuditCall call = capturedCall();
        assertThat(call.organizationIdOf().apply(found)).isEqualTo("org-1");
        assertThat(call.deviceIdOf().apply(found)).isEqualTo("device-7");
    }

    @Test
    void logDetails_eventGone_filesTheRefusalUnderNoCustomerOrDevice() {
        logDataFetcher.logDetails("2026-10-01", "FLEET", "LOGIN", TIMESTAMP, "evt-1");

        AuditCall call = capturedCall();
        assertThat(call.organizationIdOf().apply(null)).isNull();
        assertThat(call.deviceIdOf().apply(null)).isNull();
    }

    private AuditCall capturedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }
}
