package com.openframe.api.service.device;

import com.openframe.api.config.DeviceLogProperties;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.device.DeviceLogEntry;
import com.openframe.api.dto.device.DeviceLogFilterCriteria;
import com.openframe.api.dto.device.DeviceLogLevel;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import com.openframe.data.loki.client.LokiClient;
import com.openframe.data.loki.model.LokiDirection;
import com.openframe.data.loki.model.LokiLogEntry;
import com.openframe.data.repository.organization.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Collection;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeviceLogServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String TENANT_DOMAIN = "acme.openframe.ai";
    private static final Instant TO = Instant.parse("2026-09-14T12:00:00Z");
    private static final Instant FROM = TO.minus(Duration.ofDays(1));
    private static final long TO_NANOS = TO.getEpochSecond() * 1_000_000_000L;
    private static final long FROM_NANOS = FROM.getEpochSecond() * 1_000_000_000L;

    @Mock private LokiClient lokiClient;
    @Mock private DeviceService deviceService;
    @Mock private TenantDomainService tenantDomainService;
    @Mock private OrganizationRepository organizationRepository;

    private final DeviceLogProperties properties = new DeviceLogProperties();
    private DeviceLogService service;

    @BeforeEach
    void setUp() {
        service = new DeviceLogService(lokiClient, deviceService, tenantDomainService, properties, organizationRepository);
        when(deviceService.findByMachineIds(anyCollection())).thenAnswer(invocation ->
                invocation.<Collection<String>>getArgument(0).stream().map(DeviceLogServiceTest::machine).toList());
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(organizationRepository.findByOrganizationIdIn(anySet())).thenAnswer(invocation ->
                invocation.<Collection<String>>getArgument(0).stream().map(DeviceLogServiceTest::organization).toList());
    }

    @Test
    void pinsSelectorToTheTenantDomainAndEscapesFilters() {
        DeviceLogFilterCriteria filter = DeviceLogFilterCriteria.builder()
                .levels(List.of(DeviceLogLevel.ERROR, DeviceLogLevel.WARN))
                .contains(List.of("a\"b"))
                .from(FROM)
                .to(TO)
                .build();

        service.queryDeviceLogs(MACHINE_ID, filter, page(null, null));

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\", level=~\"ERROR|WARN\"}"
                        + " |~ \"(?i)a\\\"b\" | machine_id=\"machine-1\"",
                FROM_NANOS, TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
    }

    @Test
    void defaultsToTheLastSevenDaysWithoutLevelOrSearchFilters() {
        service.queryDeviceLogs(MACHINE_ID, DeviceLogFilterCriteria.builder().to(TO).build(), page(null, null));

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"} | machine_id=\"machine-1\"",
                TO_NANOS - Duration.ofDays(7).toNanos(), TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
    }

    @Test
    void clampsThePageSizeBetweenOneAndFiveHundredLines() {
        service.queryDeviceLogs(MACHINE_ID, window(), page(1000, null));
        service.queryDeviceLogs(MACHINE_ID, window(), page(0, null));

        verify(lokiClient).queryRange(anyString(), anyLong(), anyLong(), eq(501), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN));
        verify(lokiClient).queryRange(anyString(), anyLong(), anyLong(), eq(2), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN));
    }

    @Test
    void declaresTheTenantAsTheLokiActorOnEveryQueryIncludingTheTiedTimestampRefetch() {
        // Loki has no multi-tenancy here, so without an actor every tenant queues behind every other tenant's
        // sub-queries. The refetch path must declare it too, or a tied-timestamp page loses the fair queue.
        when(lokiClient.queryRange(anyString(), anyLong(), anyLong(), eq(3), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN)))
                .thenReturn(List.of(entry(200, "a"), entry(200, "b"), entry(200, "c")));
        when(lokiClient.queryRange(anyString(), eq(200L), eq(201L), eq(5000), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN)))
                .thenReturn(List.of(entry(200, "a"), entry(200, "b"), entry(200, "c"), entry(200, "d")));

        service.queryDeviceLogs(MACHINE_ID, window(), page(2, null));

        verify(lokiClient, times(2)).queryRange(anyString(), anyLong(), anyLong(), anyInt(),
                eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN));
        verify(lokiClient, never()).queryRange(anyString(), anyLong(), anyLong(), anyInt(), eq(LokiDirection.BACKWARD));
    }

    @Test
    @DisplayName("no cutover configured: the selector is unbucketed, so deploying this reader changes nothing")
    void doesNotBucketUntilACutoverIsConfigured() {
        service.queryLogs(List.of(MACHINE_ID), DeviceLogFilterCriteria.builder().from(FROM).to(TO).build(), page(null, null));

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"} | machine_id=\"machine-1\"",
                FROM_NANOS, TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
    }

    @Test
    void bucketsOneDeviceToItsOwnStreamSubset() {
        properties.setBucketCutover(FROM);

        service.queryLogs(List.of(MACHINE_ID), DeviceLogFilterCriteria.builder().from(FROM).to(TO).build(), page(null, null));

        // CRC32("machine-1") % 16 == 5; the algorithm itself is pinned in AgentLogBucketTest
        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\", bucket=~\"5\"} | machine_id=\"machine-1\"",
                FROM_NANOS, TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
    }

    @Test
    @DisplayName("a window starting before the cutover is queried unbucketed in full, never as two merged halves")
    void doesNotBucketAWindowThatPredatesTheCutover() {
        properties.setBucketCutover(TO);

        service.queryLogs(List.of(MACHINE_ID), DeviceLogFilterCriteria.builder().from(FROM).to(TO).build(), page(null, null));

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"} | machine_id=\"machine-1\"",
                FROM_NANOS, TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
    }

    @Test
    @DisplayName("a whole-tenant query wants every bucket, so it carries no bucket matcher")
    void doesNotBucketAWholeTenantQuery() {
        properties.setBucketCutover(FROM);

        service.queryLogs(null, DeviceLogFilterCriteria.builder().from(FROM).to(TO).build(), page(null, null));

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"}",
                FROM_NANOS, TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
    }

    @Test
    @DisplayName("devices spanning every bucket gain nothing, so the matcher is left off")
    void dropsTheBucketMatcherWhenTheDevicesSpanEveryBucket() {
        properties.setBucketCutover(FROM);
        List<String> everyBucket = java.util.stream.IntStream.range(0, 40).mapToObj(i -> "machine-" + i).toList();

        service.queryLogs(everyBucket, DeviceLogFilterCriteria.builder().from(FROM).to(TO).build(), page(null, null));

        verify(lokiClient).queryRange(startsWith("{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"} |"),
                anyLong(), anyLong(), anyInt(), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN));
    }

    @Test
    void rejectsDevicesNotVisibleToTheTenant() {
        when(deviceService.findByMachineIds(anyCollection())).thenReturn(List.of());

        assertThatThrownBy(() -> service.queryDeviceLogs("other-tenant-machine", null, page(null, null)))
                .isInstanceOf(DeviceNotFoundException.class);
        verifyNoInteractions(lokiClient);
    }

    @Test
    void rejectsTheWholeRequestWhenOneOfSeveralDevicesIsNotVisibleToTheTenant() {
        when(deviceService.findByMachineIds(anyCollection())).thenReturn(List.of(machine(MACHINE_ID)));

        assertThatThrownBy(() -> service.queryLogs(List.of(MACHINE_ID, "other-tenant-machine"), window(), page(null, null)))
                .isInstanceOf(DeviceNotFoundException.class)
                .hasMessageContaining("other-tenant-machine");
        verifyNoInteractions(lokiClient);
    }

    @Test
    void chainsSeveralDevicesWithOrAndKeepsASingleDeviceUnchanged() {
        service.queryLogs(List.of(MACHINE_ID, "machine-2", MACHINE_ID), window(), page(null, null));

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"}"
                        + " | machine_id=\"machine-1\" or machine_id=\"machine-2\"",
                FROM_NANOS, TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
    }

    @Test
    void queriesEveryDeviceOfTheTenantWithoutAMetadataFilterAndLooksBackOneDay() {
        service.queryLogs(null, DeviceLogFilterCriteria.builder().to(TO).build(), page(null, null));

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"}",
                TO_NANOS - Duration.ofDays(1).toNanos(), TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
        verifyNoInteractions(deviceService);
    }

    @Test
    void rejectsAnEmptyDeviceListSoAHalfLoadedClientCannotQueryTheWholeTenant() {
        assertThatThrownBy(() -> service.queryLogs(List.of(), window(), page(null, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("at least one device");
        assertThatThrownBy(() -> service.queryLogs(List.of(" "), window(), page(null, null)))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(lokiClient);
    }

    @Test
    void rejectsANullDeviceIdRatherThanWideningToTheWholeTenant() {
        // singletonList(null) is not the null list that means "every device": the id is filtered out, the list is
        // then empty, and an empty-but-present list is rejected
        assertThatThrownBy(() -> service.queryDeviceLogs(null, window(), page(null, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("at least one device");
        verifyNoInteractions(lokiClient);
    }

    @Test
    void rejectsMoreThanFiftyDevices() {
        List<String> tooMany = java.util.stream.IntStream.range(0, 51).mapToObj(i -> "machine-" + i).toList();

        assertThatThrownBy(() -> service.queryLogs(tooMany, window(), page(null, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("50 devices");
        verifyNoInteractions(lokiClient);
    }

    @Test
    void tenantWideLogsOfATechnicianLimitedToOneCustomer_readOnlyThatCustomersLines_namedDevicesStayWhole() {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").roles(List.of()).build();
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null,
                new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                        BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of("org-1")))));
        try {
            service.queryLogs(null, null, DeviceLogFilterCriteria.builder().to(TO).build(), page(null, null));
            service.queryLogs(List.of(MACHINE_ID), null, DeviceLogFilterCriteria.builder().to(TO).build(), page(null, null));
        } finally {
            SecurityContextHolder.clearContext();
        }

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"} | organization_id=\"org-1\"",
                TO_NANOS - Duration.ofDays(1).toNanos(), TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
        verify(lokiClient).queryRange(
                eq("{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"} | machine_id=\"machine-1\""),
                anyLong(), anyLong(), eq(101), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN));
    }

    @Test
    void filtersByOrganizationAcrossTheTenantAndLooksBackOneDay() {
        service.queryLogs(null, List.of("org-1", "org-2", "org-1"), DeviceLogFilterCriteria.builder().to(TO).build(),
                page(null, null));

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"}"
                        + " | organization_id=\"org-1\" or organization_id=\"org-2\"",
                TO_NANOS - Duration.ofDays(1).toNanos(), TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
        verify(organizationRepository).findByOrganizationIdIn(Set.of("org-1", "org-2"));
    }

    @Test
    void intersectsDevicesAndOrganizationsWithSeparateMetadataStages() {
        service.queryLogs(List.of(MACHINE_ID, "machine-2"), List.of("org-1"), window(), page(null, null));

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"}"
                        + " | machine_id=\"machine-1\" or machine_id=\"machine-2\" | organization_id=\"org-1\"",
                FROM_NANOS, TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
    }

    @Test
    void rejectsAnEmptyOrganizationListAndMoreThanFiftyOrganizations() {
        assertThatThrownBy(() -> service.queryLogs(null, List.of(), window(), page(null, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("at least one organization");
        assertThatThrownBy(() -> service.queryLogs(null, List.of(" "), window(), page(null, null)))
                .isInstanceOf(BadRequestException.class);
        List<String> tooMany = java.util.stream.IntStream.range(0, 51).mapToObj(i -> "org-" + i).toList();
        assertThatThrownBy(() -> service.queryLogs(null, tooMany, window(), page(null, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("50 organizations");
        verifyNoInteractions(lokiClient);
    }

    @Test
    void unknownOrganizationIsNotFoundWithoutQueryingLoki() {
        when(organizationRepository.findByOrganizationIdIn(anySet())).thenReturn(List.of(organization("org-1")));

        assertThatThrownBy(() -> service.queryLogs(null, List.of("org-1", "org-other-tenant"), window(), page(null, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("org-other-tenant");
        verifyNoInteractions(lokiClient);
    }

    @Test
    void firstPageReportsNextPageAndCursors() {
        when(lokiClient.queryRange(anyString(), anyLong(), anyLong(), eq(3), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN)))
                .thenReturn(List.of(entry(300, "c"), entry(200, "b"), entry(100, "a")));

        GenericQueryResult<DeviceLogEntry> result = service.queryDeviceLogs(MACHINE_ID, window(), page(2, null));

        assertThat(result.getItems()).extracting(DeviceLogEntry::getMessage).containsExactly("c", "b");
        assertThat(result.getPageInfo().isHasNextPage()).isTrue();
        assertThat(result.getPageInfo().isHasPreviousPage()).isFalse();
        assertThat(result.getPageInfo().getStartCursor()).isEqualTo(CursorCodec.encode("300"));
        assertThat(result.getPageInfo().getEndCursor()).isEqualTo(CursorCodec.encode("200"));
    }

    @Test
    void nextPageEndsJustBeforeTheCursorTimestamp() {
        long cursorNanos = TO_NANOS - 500;
        when(lokiClient.queryRange(anyString(), eq(FROM_NANOS), eq(cursorNanos), eq(3), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN)))
                .thenReturn(List.of(entry(cursorNanos - 1, "b"), entry(cursorNanos - 2, "a")));

        GenericQueryResult<DeviceLogEntry> result =
                service.queryDeviceLogs(MACHINE_ID, window(), page(2, String.valueOf(cursorNanos)));

        assertThat(result.getItems()).extracting(DeviceLogEntry::getMessage).containsExactly("b", "a");
        assertThat(result.getPageInfo().isHasNextPage()).isFalse();
        assertThat(result.getPageInfo().isHasPreviousPage()).isTrue();
    }

    @Test
    void endsAPageBeforeLinesThatShareTheCutTimestamp() {
        // Loki cut the lines at 200 ns at the limit, keeping whichever it chose
        when(lokiClient.queryRange(anyString(), anyLong(), anyLong(), eq(3), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN)))
                .thenReturn(List.of(entry(300, "c"), entry(200, "b1"), entry(200, "b2")));

        GenericQueryResult<DeviceLogEntry> result = service.queryDeviceLogs(MACHINE_ID, window(), page(2, null));

        assertThat(result.getItems()).extracting(DeviceLogEntry::getMessage).containsExactly("c");
        assertThat(result.getPageInfo().isHasNextPage()).isTrue();
        assertThat(result.getPageInfo().getEndCursor()).isEqualTo(CursorCodec.encode("300"));
    }

    @Test
    void returnsEveryLineOfATimestampThatFillsTheWholePage() {
        when(lokiClient.queryRange(anyString(), anyLong(), anyLong(), eq(3), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN)))
                .thenReturn(List.of(entry(200, "a"), entry(200, "b"), entry(200, "c")));
        when(lokiClient.queryRange(anyString(), eq(200L), eq(201L), eq(5000), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN)))
                .thenReturn(List.of(entry(200, "a"), entry(200, "b"), entry(200, "c"), entry(200, "d")));

        GenericQueryResult<DeviceLogEntry> result = service.queryDeviceLogs(MACHINE_ID, window(), page(2, null));

        assertThat(result.getItems()).extracting(DeviceLogEntry::getMessage).containsExactly("a", "b", "c", "d");
        assertThat(result.getPageInfo().isHasNextPage()).isTrue();
        assertThat(result.getPageInfo().getEndCursor()).isEqualTo(CursorCodec.encode("200"));
    }

    @Test
    void cursorBeforeTheWindowReturnsAnEmptyPageWithoutQuerying() {
        GenericQueryResult<DeviceLogEntry> result =
                service.queryDeviceLogs(MACHINE_ID, window(), page(2, String.valueOf(FROM_NANOS - 1)));

        assertThat(result.getItems()).isEmpty();
        assertThat(result.getPageInfo().isHasNextPage()).isFalse();
        verifyNoInteractions(lokiClient);
    }

    @Test
    void mapsStructuredMetadataOntoTheEntry() {
        when(lokiClient.queryRange(anyString(), anyLong(), anyLong(), anyInt(), eq(LokiDirection.BACKWARD), eq(TENANT_DOMAIN)))
                .thenReturn(List.of(new LokiLogEntry(TO_NANOS + 35, "Control channel disconnected", Map.of(
                        "level", "ERROR",
                        "machine_id", MACHINE_ID,
                        "organization_id", "org-1",
                        "hostname", "Mishas-MacBook-Pro.local",
                        "agent_ts", "2026-09-14T11:59:59.487Z",
                        "count", "2"))));

        DeviceLogEntry entry = service.queryDeviceLogs(MACHINE_ID, window(), page(null, null)).getItems().get(0);

        assertThat(entry.getTimestamp()).isEqualTo(TO.plusNanos(35));
        assertThat(entry.getAgentTimestamp()).isEqualTo(Instant.parse("2026-09-14T11:59:59.487Z"));
        assertThat(entry.getLevel()).isEqualTo("ERROR");
        assertThat(entry.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(entry.getOrganizationId()).isEqualTo("org-1");
        assertThat(entry.getHostname()).isEqualTo("Mishas-MacBook-Pro.local");
        assertThat(entry.getCount()).isEqualTo(2L);
    }

    @Test
    void rejectsMalformedCursorsRangesAndSearches() {
        assertThatThrownBy(() -> service.queryDeviceLogs(MACHINE_ID, window(), page(null, "garbage")))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.queryDeviceLogs(MACHINE_ID,
                DeviceLogFilterCriteria.builder().from(TO.minus(Duration.ofDays(31))).to(TO).build(), page(null, null)))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.queryDeviceLogs(MACHINE_ID,
                DeviceLogFilterCriteria.builder().from(FROM).to(TO).contains(List.of("x".repeat(257))).build(),
                page(null, null)))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(lokiClient);
    }

    @Test
    void buildsOneLineFilterPerTermBeforeTheMetadataFilter() {
        DeviceLogFilterCriteria filter = DeviceLogFilterCriteria.builder()
                .contains(List.of("connection", "failed"))
                .excludes(List.of("heartbeat"))
                .from(FROM)
                .to(TO)
                .build();

        service.queryDeviceLogs(MACHINE_ID, filter, page(null, null));

        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"}"
                        + " |~ \"(?i)connection\" |~ \"(?i)failed\" !~ \"(?i)heartbeat\""
                        + " | machine_id=\"machine-1\"",
                FROM_NANOS, TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
    }

    @Test
    void rejectsMoreThanFiveTerms() {
        assertThatThrownBy(() -> service.queryDeviceLogs(MACHINE_ID, DeviceLogFilterCriteria.builder().from(FROM).to(TO)
                .contains(List.of("a", "b", "c", "d", "e", "f")).build(), page(null, null)))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(lokiClient);
    }

    @Test
    void ignoresBlankTerms() {
        service.queryDeviceLogs(MACHINE_ID, DeviceLogFilterCriteria.builder().from(FROM).to(TO)
                .contains(List.of("a", "", "  ", "b", "c", "d", "e")).build(), page(null, null));

        // The two blank terms neither reach the query nor count towards the five-term limit
        verify(lokiClient).queryRange(
                "{job=\"agent-logs\", tenant_domain=\"acme.openframe.ai\"}"
                        + " |~ \"(?i)a\" |~ \"(?i)b\" |~ \"(?i)c\" |~ \"(?i)d\" |~ \"(?i)e\""
                        + " | machine_id=\"machine-1\"",
                FROM_NANOS, TO_NANOS + 1, 101, LokiDirection.BACKWARD, TENANT_DOMAIN);
    }

    private static DeviceLogFilterCriteria window() {
        return DeviceLogFilterCriteria.builder().from(FROM).to(TO).build();
    }

    private static Machine machine(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        return machine;
    }

    private static Organization organization(String organizationId) {
        Organization organization = new Organization();
        organization.setOrganizationId(organizationId);
        return organization;
    }

    private static CursorPaginationCriteria page(Integer limit, String rawCursor) {
        return CursorPaginationCriteria.builder().limit(limit).cursor(rawCursor).build();
    }

    private static LokiLogEntry entry(long timestampNanos, String line) {
        return new LokiLogEntry(timestampNanos, line, Map.of("level", "INFO"));
    }
}
