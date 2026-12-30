package com.openframe.api.datafetcher;

import com.openframe.api.dto.audit.LogDetails;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.LogDetailsService;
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
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LogDataFetcherAuditTest {

    private static final Instant TIMESTAMP = Instant.parse("2026-10-01T10:00:00.123Z");

    @Mock private LogDetailsService logDetailsService;
    @Mock private ApiServiceAudit apiServiceAudit;
    @Captor private ArgumentCaptor<Supplier<LogDetails>> workCaptor;
    @InjectMocks private LogDataFetcher logDataFetcher;

    @Test
    void logDetails_eventGone_refusesTheAuditedWorkAsNotFound() {
        when(logDetailsService.findLogDetails("2026-10-01", "FLEET", "LOGIN", TIMESTAMP, "evt-1"))
                .thenReturn(Optional.empty());

        logDataFetcher.logDetails("2026-10-01", "FLEET", "LOGIN", TIMESTAMP, "evt-1");

        verify(apiServiceAudit).viewLogDetails(eq("evt-1"), eq("FLEET"), eq("LOGIN"), eq("2026-10-01"), workCaptor.capture());
        assertThatThrownBy(workCaptor.getValue()::get)
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Log not found for toolEventId: evt-1, ingestDay: 2026-10-01, toolType: FLEET, "
                        + "eventType: LOGIN, timestamp: 2026-10-01T10:00:00.123Z");
    }
}
