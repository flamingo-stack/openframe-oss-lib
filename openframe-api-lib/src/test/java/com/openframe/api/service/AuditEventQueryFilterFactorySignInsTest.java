package com.openframe.api.service;

import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.audit.targets.AuditPersonIds;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class AuditEventQueryFilterFactorySignInsTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant NINETY_TWO_DAYS_AGO = Instant.parse("2026-08-31T10:00:00Z");
    private static final Instant A_YEAR_AGO = Instant.parse("2025-12-01T10:00:00Z");
    private static final Duration A_YEAR = Duration.ofDays(365);

    @Mock private MachineRepository machineRepository;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AuditClock clock;
    @Mock private ObjectProvider<AuditPersonIds> personIds;
    @Mock private AuditSignInsTable auditSignInsTable;

    private AuditEventQueryFilterFactory factory;

    @BeforeEach
    void setUp() {
        AuditEventViewMapper mapper = Mappers.getMapper(AuditEventViewMapper.class);
        factory = new AuditEventQueryFilterFactory(machineRepository, tenantIdProvider, mapper, clock,
                personIds, auditSignInsTable);
        lenient().when(clock.now()).thenReturn(NOW);
        lenient().when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        lenient().when(auditSignInsTable.getSearchablePeriod()).thenReturn(A_YEAR);
    }

    @ParameterizedTest
    @MethodSource("signInActionsOnly")
    void create_onlySignInActionsAsked_signInsTableAndAYear(List<String> actions) {
        // setup
        stubSignInsTableRead(true);
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().actions(actions).build();

        // execution
        AuditEventQueryFilter filter = factory.create(criteria);

        // verifications
        assertThat(filter.isSignInsOnly()).isTrue();
        assertThat(filter.getOccurredFrom()).isEqualTo(A_YEAR_AGO);
        assertThat(filter.getTenantId()).isEqualTo("tenant-1");
        assertThat(filter.getActions()).isEqualTo(actions);
    }

    @ParameterizedTest
    @MethodSource("notOnlySignInActions")
    void create_otherActionsOrNoneAsked_auditTableAndNinetyTwoDays(List<String> actions) {
        // setup
        stubSignInsTableRead(true);
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().actions(actions).build();

        // execution
        AuditEventQueryFilter filter = factory.create(criteria);

        // verifications
        assertThat(filter.isSignInsOnly()).isFalse();
        assertThat(filter.getOccurredFrom()).isEqualTo(NINETY_TWO_DAYS_AGO);
    }

    @Test
    void create_signInActionsWhereTheTableIsNotRead_auditTableAndNinetyTwoDays() {
        // setup
        stubSignInsTableRead(false);
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().actions(List.of("auth.login")).build();

        // execution
        AuditEventQueryFilter filter = factory.create(criteria);

        // verifications
        assertThat(filter.isSignInsOnly()).isFalse();
        assertThat(filter.getOccurredFrom()).isEqualTo(NINETY_TWO_DAYS_AGO);
    }

    @ParameterizedTest
    @CsvSource({
            "2025-12-01T09:59:59.999Z, 2025-12-01T10:00:00Z",
            "2026-01-15T00:00:00Z,     2026-01-15T00:00:00Z"
    })
    void create_signInsWithARequestedStart_neverBeforeTheYear(Instant requested, Instant expected) {
        // setup
        stubSignInsTableRead(true);
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder()
                .actions(List.of("auth.login"))
                .occurredFrom(requested)
                .build();

        // execution
        AuditEventQueryFilter filter = factory.create(criteria);

        // verifications
        assertThat(filter.getOccurredFrom()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void readsSignInsTable_asTheTableSays(boolean read) {
        // setup
        stubSignInsTableRead(read);

        // execution
        boolean reads = factory.readsSignInsTable();

        // verifications
        assertThat(reads).isEqualTo(read);
    }

    @Test
    void signInsSearchableFrom_periodOfTheTable_thatLongAgo() {
        // setup
        Instant expected = NOW.minus(A_YEAR);

        // execution
        Instant from = factory.signInsSearchableFrom();

        // verifications
        assertThat(from).isEqualTo(expected);
    }

    private void stubSignInsTableRead(boolean read) {
        lenient().when(auditSignInsTable.isRead()).thenReturn(read);
    }

    private static Stream<Arguments> signInActionsOnly() {
        return Stream.of(
                Arguments.of(List.of("auth.login")),
                Arguments.of(List.of("auth.login.fail", "auth.session.renew")),
                Arguments.of(List.of("auth.login", "auth.login.fail", "auth.logout", "auth.session.renew")));
    }

    private static Stream<Arguments> notOnlySignInActions() {
        return Stream.of(
                Arguments.of((Object) null),
                Arguments.of(List.of()),
                Arguments.of(List.of("ticket.update")),
                Arguments.of(List.of("auth.login", AuditAction.AUTH_PASSWORD_CHANGE.getName())));
    }
}
